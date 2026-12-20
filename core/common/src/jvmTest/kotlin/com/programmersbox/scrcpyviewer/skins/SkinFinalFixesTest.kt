package com.programmersbox.scrcpyviewer.skins

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The final review's fixes to the skin repository: the image budget, the colour cache, import limits and cleanup. */
class SkinFinalFixesTest {
    private val dir: Path = Files.createTempDirectory("skinfinal")
    private val scope = CoroutineScope(Job())

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    /** A PNG that is only a signature and an IHDR: enough for a header check, which never decodes. */
    private fun headerPng(w: Int, h: Int): ByteArray =
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52) +
            ByteBuffer.allocate(8).putInt(w).putInt(h).array() + ByteArray(5)

    private fun image(folder: Path, name: String, w: Int, h: Int) {
        Files.createDirectories(folder.resolve("images"))
        Files.write(folder.resolve("images/$name"), headerPng(w, h))
    }

    private fun fillOf(slot: String, image: String) = """"$slot":{"fill":{"image":"images/$image"}}"""

    @Test
    fun skinOverPixelBudgetDropsTheExcessInSlotOrder() {
        val folder = dir.resolve("big")
        // Written panel first: the budget follows slot order (window, titleBar, rail, railItem, panel), not the file.
        val slots = listOf("panel" to "e.png", "railItem" to "d.png", "rail" to "c.png", "titleBar" to "b.png", "window" to "a.png")
        slots.forEach { (_, f) -> image(folder, f, 4096, 4096) }
        Files.writeString(folder.resolve("skin.json"), """{"format":2,"name":"Big","components":{${slots.joinToString(",") { fillOf(it.first, it.second) }}}}""")
        val r = SkinRepository(dir, scope) { setOf("Archivo") }.apply { rescan() }
        val e = r.entries.value.single { it.id == SkinId("big/") }
        assertEquals(
            listOf<SkinWarning>(SkinWarning.Note("Image images/e.png: skin images larger than 64 M pixels in all")),
            e.warnings,
        )
        assertEquals(4, r.lookup()("Big")!!.imageFills().size)
    }

    @Test
    fun rescanWithoutImageChangesDoesNotAverageAgain() {
        val folder = dir.resolve("oak")
        image(folder, "p.png", 8, 8)
        Files.writeString(folder.resolve("skin.json"), """{"format":2,"name":"Oak","components":{"panel":{"fill":{"image":"images/p.png"},"text":"#ffffff"}}}""")
        var calls = 0
        val r = SkinRepository(dir, scope, imageColor = { _, _ -> calls++; 0xFF000000L }) { setOf("Archivo") }
        r.rescan()
        val first = calls
        assertTrue(first > 0, "the averager ran for the first scan")
        r.rescan()
        r.rescan()
        assertEquals(first, calls, "unchanged images keep their cached average")
    }

    private fun repo() = SkinRepository(dir, scope) { setOf("Archivo") }

    private fun skinText(name: String, vararg images: String) =
        """{"format":2,"name":"$name","components":{${images.withIndex().joinToString(",") { (i, f) -> fillOf(listOf("window", "titleBar", "rail", "railItem", "panel")[i], f) }}}}"""

    private fun vwrskin(name: String, text: String, images: Map<String, ByteArray>): Path {
        val src = Files.createTempDirectory("pkgsrc")
        val files = images.mapKeys { "images/${it.key}" }.mapValues { (n, bytes) -> src.resolve(n.substringAfter('/')).also { Files.write(it, bytes) } }
        return Files.createTempDirectory("pkgout").resolve("$name.vwrskin").also { SkinPackage.pack(text, files, it).getOrThrow() }
    }

    private fun skinsFolderEntries(): List<String> = if (!Files.isDirectory(dir)) emptyList() else Files.list(dir).use { s -> s.map { it.fileName.toString() }.toList().sorted() }

    @Test
    fun packageWithAnOversizedImageIsRefusedAndNothingInstalled() {
        val pkg = vwrskin("Big", skinText("Big", "p.png"), mapOf("p.png" to headerPng(4097, 8)))
        val r = repo().import(pkg)
        val invalid = assertIs<ImportResult.Invalid>(r)
        assertEquals(SkinError.Parse("images/p.png: larger than 4096 × 4096 px", null), invalid.error)
        assertEquals(emptyList(), skinsFolderEntries(), "nothing left behind")
    }

    @Test
    fun packageOverThePixelBudgetIsRefused() {
        val names = listOf("a.png", "b.png", "c.png", "d.png", "e.png")
        val pkg = vwrskin("Huge", skinText("Huge", *names.toTypedArray()), names.associateWith { headerPng(4096, 4096) })
        val invalid = assertIs<ImportResult.Invalid>(repo().import(pkg))
        assertEquals(SkinError.Parse("images/e.png: skin images larger than 64 M pixels in all", null), invalid.error)
        assertEquals(emptyList(), skinsFolderEntries())
    }

    @Test
    fun packageImageNotUsedByTheSkinIsStillChecked() {
        val pkg = vwrskin("Extra", skinText("Extra", "p.png"), mapOf("p.png" to headerPng(4, 4), "stray.png" to ByteArray(30)))
        val invalid = assertIs<ImportResult.Invalid>(repo().import(pkg))
        assertEquals(SkinError.Parse("images/stray.png: not a PNG or JPEG image", null), invalid.error)
    }

    @Test
    fun cleanupFailureNeverMasksTheResult() {
        val good = vwrskin("Good", skinText("Good", "p.png"), mapOf("p.png" to headerPng(4, 4)))
        val bad = vwrskin("Bad", skinText("Bad", "p.png"), mapOf("p.png" to headerPng(4097, 8)))
        val r = repo().apply { cleanup = { throw java.io.IOException("busy") } }
        val res = r.import(bad)
        assertIs<ImportResult.Invalid>(res, res.toString())
        assertIs<ImportResult.Imported>(r.import(good))
    }

    @Test
    fun anyExceptionBecomesFailed() {
        val good = vwrskin("Good", skinText("Good", "p.png"), mapOf("p.png" to headerPng(4, 4)))
        val r = repo().apply { install = { _, _ -> throw IllegalStateException("boom") } }
        assertIs<ImportResult.Failed>(r.import(good))
    }

    @Test
    fun importedPackageCarriesItsSkippedNotes() {
        val src = Files.createTempDirectory("pkgnotes")
        val readme = src.resolve("readme.txt").also { Files.writeString(it, "hi") }
        val out = Files.createTempDirectory("pkgout").resolve("Notes.vwrskin")
        // pack() writes only skin.json and images, so add the stray entry by hand.
        java.util.zip.ZipOutputStream(Files.newOutputStream(out)).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("skin.json")); z.write(minimal("Notes").toByteArray()); z.closeEntry()
            z.putNextEntry(java.util.zip.ZipEntry("readme.txt")); z.write(Files.readAllBytes(readme)); z.closeEntry()
        }
        val imported = assertIs<ImportResult.Imported>(repo().import(out))
        assertEquals(listOf("Skipped readme.txt"), imported.notes)
    }

    @Test
    fun startRemovesStaleImportAndReplacedFolders() {
        Files.createDirectories(dir.resolve(".import-x"))
        Files.writeString(dir.resolve(".import-x/skin.json"), "{}")
        Files.createDirectories(dir.resolve(".replaced-y/images"))
        Files.writeString(dir.resolve("keep.json"), minimal("Keep"))
        Files.createDirectories(dir.resolve(".other"))
        repo().start()
        assertFalse(Files.exists(dir.resolve(".import-x")))
        assertFalse(Files.exists(dir.resolve(".replaced-y")))
        assertTrue(Files.exists(dir.resolve("keep.json")))
        assertTrue(Files.exists(dir.resolve(".other")), "only our own leftovers go")
    }
}
