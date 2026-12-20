package com.programmersbox.scrcpyviewer.skins

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.io.path.name
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SkinPackageTest {
    private val dir: Path = Files.createTempDirectory("skinpkg")
    private val work: Path = Files.createTempDirectory("skinpkgwork")
    private val scope = CoroutineScope(Job())
    private fun repo() = SkinRepository(dir, scope) { setOf("Archivo") }

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    private fun pngBytes(w: Int = 4, h: Int = 4): ByteArray =
        ByteArrayOutputStream().also { ImageIO.write(BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB), "png", it) }.toByteArray()

    private fun skinJson(name: String, image: String = "images/p.png", extends: String? = null) =
        """{"format":2,"name":"$name"${extends?.let { ""","extends":"$it"""" } ?: ""},"components":{"panel":{"fill":{"image":"$image"}}}}"""

    private fun oak(): Path {
        val folder = dir.resolve("oak")
        Files.createDirectories(folder.resolve("images"))
        Files.writeString(folder.resolve("skin.json"), skinJson("Oak"))
        Files.write(folder.resolve("images/p.png"), pngBytes())
        return folder
    }

    private fun zip(name: String, entries: List<Pair<String, ByteArray>>): Path {
        val p = work.resolve(name)
        ZipOutputStream(Files.newOutputStream(p)).use { z ->
            for ((n, b) in entries) {
                z.putNextEntry(ZipEntry(n))
                z.write(b)
                z.closeEntry()
            }
        }
        return p
    }

    private fun into(): Path = Files.createTempDirectory(work, "into")

    private fun tree(root: Path): List<String> = Files.walk(root).use { w -> w.map { root.relativize(it).joinToString("/") }.toList().sorted() }

    @Test
    fun roundTrip() {
        val folder = oak()
        val r = repo().apply { rescan() }
        val pkg = work.resolve("oak.vwrskin")
        assertTrue(r.export(SkinId("oak/"), pkg).isSuccess)
        val text = Files.readString(folder.resolve("skin.json"))
        val bytes = Files.readAllBytes(folder.resolve("images/p.png"))
        assertTrue(r.delete(SkinId("oak/")).isSuccess)
        assertEquals(ImportResult.Imported(SkinId("oak/")), r.import(pkg))
        assertEquals(text, Files.readString(dir.resolve("oak/skin.json")))
        assertContentEquals(bytes, Files.readAllBytes(dir.resolve("oak/images/p.png")))
        assertEquals(null, r.entries.value.single { it.id == SkinId("oak/") }.error)
    }

    @Test
    fun refusesTraversal() {
        for (bad in listOf("../evil.png", "/abs.png", "C:/x.png", "images/../../x.png", "..\\evil.png")) {
            val target = into()
            val result = SkinPackage.unpack(zip("t.vwrskin", listOf("skin.json" to "{}".toByteArray(), bad to pngBytes())), target)
            assertTrue(result.isFailure, bad)
            assertTrue("outside the skin" in result.exceptionOrNull()!!.message!!, bad)
            assertFalse(Files.exists(work.resolve("evil.png")), bad)
            assertFalse(Files.exists(target.parent.resolve("evil.png")), bad)
        }
    }

    @Test
    fun skipsOtherFiles() {
        val target = into()
        val notes = SkinPackage.unpack(
            zip("o.vwrskin", listOf("skin.json" to "{}".toByteArray(), "readme.txt" to byteArrayOf(1), "__MACOSX/x" to byteArrayOf(1), "images/a.png" to pngBytes())),
            target,
        ).getOrThrow()
        assertEquals(2, notes.size, notes.toString())
        assertTrue(notes.any { "readme.txt" in it } && notes.any { "__MACOSX/x" in it })
        assertEquals(listOf("images", "images/a.png", "skin.json"), tree(target).filter { it.isNotEmpty() })
    }

    private fun failure(entries: List<Pair<String, ByteArray>>): String =
        SkinPackage.unpack(zip("l.vwrskin", entries), into()).exceptionOrNull()!!.message!!

    @Test
    fun limits() {
        val tiny = byteArrayOf(1)
        assertTrue("more than 128 images" in failure((0..128).map { "images/i$it.png" to tiny }))
        val seven = ByteArray(7 * 1024 * 1024)
        assertTrue("larger than 32 MB" in failure((0..4).map { "images/i$it.png" to seven }))
        assertTrue("larger than 8 MB" in failure(listOf("images/big.png" to ByteArray(8 * 1024 * 1024 + 1))))
        assertTrue("larger than 1 MB" in failure(listOf("skin.json" to ByteArray(1024 * 1024 + 1))))
    }

    @Test
    fun hugeEntryInSmallZipStopsWhileStreaming() {
        // 9 MB inside a deflated entry (a few KB in the zip): only counting the bytes read can catch it.
        val p = zip("lie.vwrskin", listOf("images/lie.png" to ByteArray(9 * 1024 * 1024)))
        val r = repo().apply { rescan() }
        val result = r.import(p)
        assertIs<ImportResult.Invalid>(result)
        assertTrue("larger than 8 MB" in result.error.label(), result.error.label())
        assertTrue(Files.list(dir).use { s -> s.toList().none { it.name.startsWith(".import-") } })
    }

    @Test
    fun missingSkinJson() {
        val r = repo()
        val result = r.import(zip("n.vwrskin", listOf("images/a.png" to pngBytes())))
        assertEquals(ImportResult.Invalid(SkinError.Parse("The package has no skin.json.", null)), result)
    }

    private fun oakPackage(name: String = "Oak"): Path =
        zip("pkg.vwrskin", listOf("skin.json" to skinJson(name).toByteArray(), "images/p.png" to pngBytes()))

    @Test
    fun replaceLooseWithPackage() {
        Files.writeString(dir.resolve("oak.json"), minimal("Oak"))
        val r = repo().apply { rescan() }
        assertEquals(ImportResult.Clash("Oak"), r.import(oakPackage()))
        assertEquals(ImportResult.Imported(SkinId("oak/")), r.import(oakPackage(), ClashChoice.Replace))
        assertFalse(Files.exists(dir.resolve("oak.json")))
        assertEquals(listOf("oak/"), r.entries.value.filter { !it.id.isBuiltin }.map { it.id.value })
    }

    @Test
    fun replaceFolderWithLooseJson() {
        oak()
        val r = repo().apply { rescan() }
        val src = work.resolve("oak.json").also { Files.writeString(it, minimal("Oak")) }
        assertEquals(ImportResult.Imported(SkinId("oak.json")), r.import(src, ClashChoice.Replace))
        assertFalse(Files.exists(dir.resolve("oak")))
    }

    @Test
    fun keepBothRenames() {
        Files.writeString(dir.resolve("oak.json"), minimal("Oak"))
        val r = repo().apply { rescan() }
        assertEquals(ImportResult.Imported(SkinId("oak-2/")), r.import(oakPackage(), ClashChoice.KeepBoth))
        assertEquals("Oak 2", r.entries.value.single { it.id == SkinId("oak-2/") }.name)
        assertTrue(Files.exists(dir.resolve("oak.json")))
    }

    @Test
    fun exportFlattensInheritedImages() {
        oak()
        val kid = dir.resolve("kid.json")
        // A loose skin can't hold images itself: it only inherits Oak's.
        Files.writeString(kid, minimal("Kid", ""","extends":"Oak""""))
        val r = repo().apply { rescan() }
        assertEquals("vwrskin", r.exportExtension(SkinId("kid.json")))
        val pkg = work.resolve("kid.vwrskin")
        assertTrue(r.export(SkinId("kid.json"), pkg).isSuccess)
        val out = into()
        SkinPackage.unpack(pkg, out).getOrThrow()
        val parsed = (SkinParser.parse(Files.readString(out.resolve("skin.json"))) as SkinParse.Ok).file
        assertEquals(null, parsed.extends)
        assertEquals("Kid", parsed.name)
        assertEquals("images/p.png", parsed.imageFills().single().path)
        assertTrue(Files.isRegularFile(out.resolve("images/p.png")))
        // Imports and loads.
        assertTrue(r.delete(SkinId("kid.json")).isSuccess)
        assertTrue(r.delete(SkinId("oak/")).isSuccess)
        assertEquals(ImportResult.Imported(SkinId("kid/")), r.import(pkg))
        assertEquals(null, r.entries.value.single { it.id == SkinId("kid/") }.error)
    }

    @Test
    fun exportRenamesClashingImages() {
        oak()
        val mid = dir.resolve("mid")
        Files.createDirectories(mid.resolve("images"))
        Files.writeString(mid.resolve("skin.json"), """{"format":2,"name":"Mid","extends":"Oak","components":{"button":{"fill":{"image":"images/p.png"}}}}""")
        Files.write(mid.resolve("images/p.png"), pngBytes(8, 8))
        Files.write(mid.resolve("images/p@2x.png"), pngBytes(16, 16))
        val r = repo().apply { rescan() }
        val pkg = work.resolve("mid.vwrskin")
        assertTrue(r.export(SkinId("mid/"), pkg).isSuccess)
        val out = into()
        SkinPackage.unpack(pkg, out).getOrThrow()
        val fills = (SkinParser.parse(Files.readString(out.resolve("skin.json"))) as SkinParse.Ok).file.imageFills()
        assertEquals(setOf("images/p.png", "images/p-2.png"), fills.map { it.path }.toSet())
        // Mid's @2x travels with mid's picture, under whichever name it got.
        val hi = Files.list(out.resolve("images")).use { st -> st.map { it.name }.toList().filter { "@2x" in it } }
        assertEquals(1, hi.size, hi.toString())
    }

    @Test
    fun plainSkinExportsJson() {
        Files.writeString(dir.resolve("plain.json"), minimal("Plain"))
        val r = repo().apply { rescan() }
        assertEquals("json", r.exportExtension(SkinId("plain.json")))
        val out = work.resolve("plain.json")
        assertTrue(r.export(SkinId("plain.json"), out).isSuccess)
        assertEquals(minimal("Plain"), Files.readString(out))
    }

    @Test
    fun tempFolderRemovedOnFailure() {
        val r = repo()
        r.import(zip("a.vwrskin", listOf("images/a.png" to pngBytes())))
        r.import(zip("b.vwrskin", listOf("skin.json" to "nope".toByteArray())))
        r.import(zip("c.vwrskin", listOf("../x" to byteArrayOf(1))))
        assertTrue(Files.list(dir).use { s -> s.toList().none { it.name.startsWith(".import-") } })
    }

    @Test
    fun skippedEntriesCountAgainstTheBudget() {
        assertTrue("larger than 32 MB" in failure(listOf("readme.txt" to ByteArray(33 * 1024 * 1024))))
        assertTrue("more than 512 files" in failure((0..512).map { "f$it.txt" to byteArrayOf(1) }))
    }

    @Test
    fun failedMoveKeepsTheReplacedSkin() {
        oak()
        val r = repo().apply { rescan() }
        r.install = { _, _ -> throw java.io.IOException("disk full") }
        val result = r.import(oakPackage(), ClashChoice.Replace)
        assertIs<ImportResult.Failed>(result)
        assertEquals(listOf("oak/"), r.entries.value.filter { !it.id.isBuiltin }.map { it.id.value })
        assertTrue(Files.isRegularFile(dir.resolve("oak/images/p.png")))
        assertTrue(Files.list(dir).use { st -> st.toList().none { it.name.startsWith(".import-") || it.name.startsWith(".replaced-") } })
    }

    @Test
    fun exportNamesExactlyTheFilesInsideEvenWhenNotFlattened() {
        // Two pictures whose names differ only by case collide in the package (and on a case-insensitive disk).
        val folder = dir.resolve("two")
        Files.createDirectories(folder.resolve("images"))
        Files.write(folder.resolve("images/a.png"), pngBytes(4, 4))
        Files.write(folder.resolve("images/A.png"), pngBytes(8, 8))
        if (Files.list(folder.resolve("images")).use { it.count() } < 2) return // case-insensitive disk: can't hold both
        Files.writeString(folder.resolve("skin.json"),
            """{"format":2,"name":"Two","components":{"panel":{"fill":{"image":"images/a.png"}},"button":{"fill":{"image":"images/A.png"}}}}""")
        val r = repo().apply { rescan() }
        val pkg = work.resolve("two.vwrskin")
        assertTrue(r.export(SkinId("two/"), pkg).isSuccess)
        val out = into()
        SkinPackage.unpack(pkg, out).getOrThrow()
        val paths = (SkinParser.parse(Files.readString(out.resolve("skin.json"))) as SkinParse.Ok).file.imageFills().map { it.path }
        assertEquals(2, paths.toSet().size)
        assertTrue(paths.all { Files.isRegularFile(out.resolve(it)) }, paths.toString())
        assertTrue(r.delete(SkinId("two/")).isSuccess)
        assertEquals(ImportResult.Imported(SkinId("two/")), r.import(pkg))
        assertEquals(null, r.entries.value.single { it.id == SkinId("two/") }.error)
    }
}
