package com.programmersbox.scrcpyviewer.skins

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SkinFolderTest {
    private val dir: Path = Files.createTempDirectory("skinfolders")
    private val scope = CoroutineScope(Job())
    private fun repo() = SkinRepository(dir, scope) { setOf("Archivo") }

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    private fun png(path: Path, w: Int = 4, h: Int = 4) {
        Files.createDirectories(path.parent)
        ImageIO.write(BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB), "png", path.toFile())
    }

    private fun skinJson(name: String, image: String = "images/p.png", extra: String = "") =
        """{"format":2,"name":"$name","components":{"panel":{"fill":{"image":"$image"$extra}}}}"""

    private fun oak(withPng: Boolean = true, json: String = skinJson("Oak")): Path {
        val folder = dir.resolve("oak")
        Files.createDirectories(folder)
        Files.writeString(folder.resolve("skin.json"), json)
        if (withPng) png(folder.resolve("images/p.png"))
        return folder
    }

    private fun SkinRepository.entry(id: String) = entries.value.single { it.id == SkinId(id) }
    private fun SkinRepository.panelFill(id: String, dark: Boolean = false) =
        resolve(SkinId(id), dark)!!.recipes.getValue(SkinSlot.Panel).fill

    @Test
    fun listsFolderBesideLooseFile() {
        oak()
        Files.writeString(dir.resolve("plain.json"), minimal("Plain"))
        val r = repo().apply { rescan() }
        val users = r.entries.value.filter { !it.id.isBuiltin }
        assertEquals(listOf("oak/", "plain.json"), users.map { it.id.value })
        assertEquals("oak/", users.first().fileName)
        assertTrue(users.all { it.error == null && it.warnings.isEmpty() }, users.toString())
    }

    @Test
    fun imageFillsGetBaseAndStamp() {
        val folder = oak()
        val r = repo().apply { rescan() }
        val fill = r.lookup()("Oak")!!.imageFills().single()
        assertEquals(folder.toString(), fill.base)
        assertEquals(Files.getLastModifiedTime(folder.resolve("images/p.png")).toMillis(), fill.stamp)
    }

    @Test
    fun changedImageChangesStamp() {
        val folder = oak()
        val r = repo().apply { rescan() }
        val old = r.resolve(SkinId("oak/"), false)
        val p = folder.resolve("images/p.png")
        Files.setLastModifiedTime(p, FileTime.fromMillis(Files.getLastModifiedTime(p).toMillis() + 5_000))
        r.rescan()
        assertNotEquals(old, r.resolve(SkinId("oak/"), false))
    }

    @Test
    fun missingImageWarnsAndDropsFill() {
        oak(withPng = false)
        val r = repo().apply { rescan() }
        val e = r.entry("oak/")
        assertNull(e.error)
        assertEquals(listOf<SkinWarning>(SkinWarning.Note("Image images/p.png: missing")), e.warnings)
        assertNull(r.panelFill("oak/"))
    }

    @Test
    fun oversizedImageWarns() {
        val folder = oak(withPng = false)
        png(folder.resolve("images/p.png"), 4097, 1)
        val r = repo().apply { rescan() }
        val note = assertIs<SkinWarning.Note>(r.entry("oak/").warnings.single())
        assertTrue(note.text.endsWith("larger than 4096 × 4096 px"), note.text)

        val big = folder.resolve("images/p.png")
        val head = Files.readAllBytes(big).copyOf(8L.let { 8 * 1024 * 1024 + 1 })
        Files.write(big, head)
        r.rescan()
        val note2 = assertIs<SkinWarning.Note>(r.entry("oak/").warnings.single())
        assertTrue(note2.text.endsWith("larger than 8 MB"), note2.text)
    }

    @Test
    fun notAnImageWarns() {
        val folder = oak(withPng = false)
        Files.createDirectories(folder.resolve("images"))
        Files.writeString(folder.resolve("images/p.png"), "hello")
        val r = repo().apply { rescan() }
        val note = assertIs<SkinWarning.Note>(r.entry("oak/").warnings.single())
        assertTrue(note.text.endsWith("not a PNG or JPEG image"), note.text)
    }

    @Test
    fun darkImageChecked() {
        oak(json = skinJson("Oak", extra = ""","dark":"images/d.png""""))
        val r = repo().apply { rescan() }
        val note = assertIs<SkinWarning.Note>(r.entry("oak/").warnings.single())
        assertTrue("images/d.png" in note.text && note.text.endsWith("missing"), note.text)
        val fill = assertIs<SkinFill.Image>(r.panelFill("oak/"))
        assertNull(fill.dark)
    }

    @Test
    fun looseJsonWithImagesIsError() {
        Files.writeString(dir.resolve("bad.json"), skinJson("Bad"))
        val r = repo().apply { rescan() }
        assertEquals(SkinError.Parse("Images need a skin folder or a .vwrskin", null), r.entry("bad.json").error)
    }

    @Test
    fun folderWithoutSkinJsonIgnored() {
        Files.createDirectories(dir.resolve("junk"))
        Files.writeString(dir.resolve("junk/readme.txt"), "x")
        val hidden = dir.resolve(".import-1")
        Files.createDirectories(hidden)
        Files.writeString(hidden.resolve("skin.json"), minimal("Hidden"))
        val r = repo().apply { rescan() }
        assertTrue(r.entries.value.none { !it.id.isBuiltin })
    }

    @Test
    fun saveWritesSkinJsonInFolder() {
        val folder = oak()
        val r = repo().apply { rescan() }
        val text = skinJson("Oak2")
        assertTrue(r.save(SkinId("oak/"), text).isSuccess)
        assertEquals(text, Files.readString(folder.resolve("skin.json")))
        assertEquals(folder.resolve("skin.json"), r.pathOf(SkinId("oak/")))
        assertEquals(folder, r.folderOf(SkinId("oak/")))
        assertNull(r.folderOf(SkinId("a.json")))
        assertEquals(dir.resolve("a.json"), r.pathOf(SkinId("a.json")))
    }

    @Test
    fun duplicateCopiesFolder() {
        oak()
        val r = repo().apply { rescan() }
        val id = r.duplicate(SkinId("oak/")).getOrThrow()
        assertEquals(SkinId("oak-copy/"), id)
        assertTrue(Files.isRegularFile(dir.resolve("oak-copy/skin.json")))
        assertTrue(Files.isRegularFile(dir.resolve("oak-copy/images/p.png")))
        assertEquals("Oak copy", r.entry("oak-copy/").name)
    }

    @Test
    fun deleteRemovesFolder() {
        oak()
        val r = repo().apply { rescan() }
        assertTrue(r.delete(SkinId("oak/")).isSuccess)
        assertFalse(Files.exists(dir.resolve("oak")))
        assertTrue(r.entries.value.none { !it.id.isBuiltin })
    }

    @Test
    fun childInheritsParentImageFromParentFolder() {
        val folder = oak()
        Files.writeString(dir.resolve("kid.json"), """{"format":2,"name":"Kid","extends":"Oak"}""")
        val r = repo().apply { rescan() }
        assertNull(r.entry("kid.json").error)
        val fill = assertIs<SkinFill.Image>(r.panelFill("kid.json"))
        assertEquals(folder.toString(), fill.base)
        assertNotNull(fill.stamp)
    }

    @Test
    fun stampOfVanishedFilesDoesNotThrow() {
        val real = oak().resolve("images/p.png")
        val gone = dir.resolve("nope.png")
        assertEquals(0L, SkinImageFiles.stamp(listOf(gone)))
        assertEquals(Files.getLastModifiedTime(real).toMillis(), SkinImageFiles.stamp(listOf(gone, real)))
    }

    @Test
    fun oddIdsHaveNoFolder() {
        val r = repo()
        for (odd in listOf("/", "../", "./", "../oak/", "a/b/", ".hidden/", "//", "./oak/")) {
            assertNull(r.folderOf(SkinId(odd)), odd)
        }
        assertEquals(dir.resolve("oak"), r.folderOf(SkinId("oak/")))
    }

    @Test
    fun oddIdsNeverReachTheSkinsFolder() {
        oak()
        Files.writeString(dir.resolve("plain.json"), minimal("Plain"))
        val r = repo().apply { rescan() }
        for (odd in listOf("/", "../", ".hidden/", "a/b/")) {
            assertTrue(r.delete(SkinId(odd)).isFailure, odd)
        }
        assertTrue(Files.isRegularFile(dir.resolve("plain.json")))
        assertTrue(Files.isRegularFile(dir.resolve("oak/images/p.png")))
        assertEquals(listOf("oak/", "plain.json"), r.entries.value.filter { !it.id.isBuiltin }.map { it.id.value })
    }

    @Test
    fun idsOfLooseFilesAreChecked() {
        val r = repo()
        for (odd in listOf("a/b.json", "..\\x.json", ".hidden.json", "a.txt", "a", "a\\b.json", ".json", "builtin:../x")) {
            assertFailsWith<IllegalArgumentException>(odd) { r.pathOf(SkinId(odd)) }
        }
        assertNull(r.folderOf(SkinId("a\\b/")))
        assertEquals(dir.resolve("a.json"), r.pathOf(SkinId("a.json")))
    }

    @Test
    fun failedScanIsRetriedOnTheNextPoll() = runBlocking {
        Files.writeString(dir.resolve("a.json"), minimal("Alpha"))
        val r = repo().apply { rescan() }
        Files.writeString(dir.resolve("b.json"), minimal("Beta"))
        r.duringScan = { error("boom") }
        r.poll()
        assertTrue(r.entries.value.none { it.name == "Beta" })
        r.duringScan = {}
        r.poll()
        assertTrue(r.entries.value.any { it.name == "Beta" })
    }
}
