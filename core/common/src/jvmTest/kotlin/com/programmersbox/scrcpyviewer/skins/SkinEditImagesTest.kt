package com.programmersbox.scrcpyviewer.skins

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.io.path.name
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SkinEditImagesTest {
    private val dir: Path = Files.createTempDirectory("skinedit")
    private val src: Path = Files.createTempDirectory("skinsrc")
    private val scope = CoroutineScope(Job())
    private fun repo() = SkinRepository(dir, scope) { setOf("Archivo") }

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    private fun png(path: Path, w: Int = 4, h: Int = 4, rgb: Int = 0) {
        Files.createDirectories(path.parent)
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        img.setRGB(0, 0, rgb or (0xFF shl 24))
        ImageIO.write(img, "png", path.toFile())
    }

    private fun text(name: String, vararg images: String) = """{"format":2,"name":"$name","components":{"panel":{"fill":{"image":"${images[0]}"}}""" +
        (if (images.size > 1) ""","button":{"fill":{"image":"${images[1]}"}}""" else "") + "}}"

    private fun plainText(name: String) = """{"format":1,"name":"$name"}"""

    private fun folderSkin(name: String, vararg files: String): Path {
        val f = dir.resolve(name)
        Files.createDirectories(f)
        Files.writeString(f.resolve("skin.json"), text("Oak", "images/a.png"))
        files.forEach { png(f.resolve("images/$it")) }
        return f
    }

    @Test
    fun stageCopiesFolderImages() {
        folderSkin("oak", "a.png")
        val r = repo().apply { rescan() }
        val staging = r.stageImages(SkinId("oak/"))
        assertTrue(staging.name.startsWith(".edit-"))
        assertTrue(Files.isRegularFile(staging.resolve("images/a.png")))
        Files.writeString(dir.resolve("loose.json"), plainText("Loose"))
        val s2 = r.stageImages(SkinId("loose.json"))
        assertTrue(Files.isDirectory(s2.resolve("images")))
        assertEquals(0, Files.list(s2.resolve("images")).use { it.count() })
    }

    @Test
    fun addImageNeverOverwrites() {
        val r = repo().apply { rescan() }
        val st = r.stageImages(SkinId("x.json"))
        png(src.resolve("x/wood.png"), rgb = 1)
        png(src.resolve("y/WOOD.png"), rgb = 2)
        assertEquals("images/wood.png", r.addImage(st, src.resolve("x/wood.png")).getOrThrow())
        assertEquals("images/wood-2.png", r.addImage(st, src.resolve("y/WOOD.png")).getOrThrow())
        assertContentEquals(Files.readAllBytes(src.resolve("x/wood.png")), Files.readAllBytes(st.resolve("images/wood.png")))
        assertContentEquals(Files.readAllBytes(src.resolve("y/WOOD.png")), Files.readAllBytes(st.resolve("images/wood-2.png")))
    }

    @Test
    fun addImageCopiesHiDpiSibling() {
        val r = repo().apply { rescan() }
        val st = r.stageImages(SkinId("x.json"))
        png(src.resolve("a.png"))
        png(src.resolve("a@2x.png"), 8, 8)
        r.addImage(st, src.resolve("a.png")).getOrThrow()
        assertTrue(Files.isRegularFile(st.resolve("images/a.png")))
        assertTrue(Files.isRegularFile(st.resolve("images/a@2x.png")))
    }

    @Test
    fun addImageRefusesBadFiles() {
        val r = repo().apply { rescan() }
        val st = r.stageImages(SkinId("x.json"))
        Files.writeString(src.resolve("b.png"), "not a picture")
        png(src.resolve("wide.png"), 4097, 1)
        for (f in listOf("b.png", "wide.png")) {
            val res = r.addImage(st, src.resolve(f))
            assertEquals(SkinImageFiles.check(src.resolve(f)), res.exceptionOrNull()?.message)
        }
        assertEquals(0, Files.list(st.resolve("images")).use { it.count() })
    }

    @Test
    fun addImageSanitizesName() {
        val r = repo().apply { rescan() }
        val st = r.stageImages(SkinId("x.json"))
        png(src.resolve("my wood (1).PNG"))
        val path = r.addImage(st, src.resolve("my wood (1).PNG")).getOrThrow()
        assertEquals("images/my-wood--1-.png", path)
        val parsed = SkinParser.parse(text("T", path))
        assertTrue(parsed is SkinParse.Ok)
    }

    @Test
    fun saveConvertsLooseSkin() {
        Files.writeString(dir.resolve("oak.json"), plainText("Oak"))
        val r = repo().apply { rescan() }
        val st = r.stageImages(SkinId("oak.json"))
        png(src.resolve("a.png"))
        r.addImage(st, src.resolve("a.png")).getOrThrow()
        val t = text("Oak", "images/a.png")
        val id = r.saveWithImages(SkinId("oak.json"), t, st).getOrThrow()
        assertEquals(SkinId("oak/"), id)
        assertEquals(t, Files.readString(dir.resolve("oak/skin.json")))
        assertTrue(Files.isRegularFile(dir.resolve("oak/images/a.png")))
        assertFalse(Files.exists(dir.resolve("oak.json")))
        assertNull(r.entries.value.single { it.id == id }.error)
    }

    @Test
    fun saveConvertsToUniqueFolder() {
        Files.createDirectories(dir.resolve("oak"))
        Files.writeString(dir.resolve("oak.json"), plainText("Oak"))
        val r = repo().apply { rescan() }
        val st = r.stageImages(SkinId("oak.json"))
        png(src.resolve("a.png"))
        r.addImage(st, src.resolve("a.png")).getOrThrow()
        val id = r.saveWithImages(SkinId("oak.json"), text("Oak", "images/a.png"), st).getOrThrow()
        assertEquals(SkinId("oak-2/"), id)
    }

    @Test
    fun saveKeepsLooseWithoutImages() {
        Files.writeString(dir.resolve("oak.json"), plainText("Oak"))
        val r = repo().apply { rescan() }
        val st = r.stageImages(SkinId("oak.json"))
        val t = plainText("Oak") + " "
        val id = r.saveWithImages(SkinId("oak.json"), t, st).getOrThrow()
        assertEquals(SkinId("oak.json"), id)
        assertEquals(t, Files.readString(dir.resolve("oak.json")))
        assertFalse(Files.exists(dir.resolve("oak")))
    }

    @Test
    fun savePrunesUnusedImages() {
        val f = folderSkin("oak", "a.png", "b.png", "b@2x.png")
        val r = repo().apply { rescan() }
        val st = r.stageImages(SkinId("oak/"))
        r.saveWithImages(SkinId("oak/"), text("Oak", "images/b.png"), st).getOrThrow()
        assertTrue(Files.exists(f.resolve("images/b.png")))
        assertTrue(Files.exists(f.resolve("images/b@2x.png")))
        assertFalse(Files.exists(f.resolve("images/a.png")))
    }

    @Test
    fun saveWithMissingImageStillSaves() {
        val f = folderSkin("oak", "a.png")
        val r = repo().apply { rescan() }
        val st = r.stageImages(SkinId("oak/"))
        val t = text("Oak", "images/a.png", "images/gone.png")
        r.saveWithImages(SkinId("oak/"), t, st).getOrThrow()
        assertEquals(t, Files.readString(f.resolve("skin.json")))
        assertEquals(listOf("a.png"), Files.list(f.resolve("images")).use { s -> s.map { it.name }.toList() })
    }

    @Test
    fun saveKeepsDiskVersionOfImagesTheSessionDidNotAdd() {
        val f = folderSkin("oak", "a.png")
        val r = repo().apply { rescan() }
        val st = r.stageImages(SkinId("oak/"))
        png(f.resolve("images/a.png"), rgb = 0x123456)
        val changed = Files.readAllBytes(f.resolve("images/a.png"))
        r.saveWithImages(SkinId("oak/"), text("Oak", "images/a.png"), st).getOrThrow()
        assertContentEquals(changed, Files.readAllBytes(f.resolve("images/a.png")))
    }

    @Test
    fun saveTakesStagedVersionOfAddedImages() {
        val f = folderSkin("oak", "a.png")
        val r = repo().apply { rescan() }
        val st = r.stageImages(SkinId("oak/"))
        png(src.resolve("n.png"), rgb = 0x654321)
        val added = r.addImage(st, src.resolve("n.png")).getOrThrow()
        png(f.resolve("images/n.png"), rgb = 0x111111)
        r.saveWithImages(SkinId("oak/"), text("Oak", added), st, setOf("n.png")).getOrThrow()
        assertContentEquals(Files.readAllBytes(src.resolve("n.png")), Files.readAllBytes(f.resolve("images/n.png")))
    }

    @Test
    fun startMergesOldImagesIntoImages() {
        val f = folderSkin("oak", "b.png")
        png(f.resolve(".images-old-x/a.png"), rgb = 5)
        png(f.resolve(".images-old-x/b.png"), rgb = 9)
        png(f.resolve(".images-failed-y/c.png"))
        val b = Files.readAllBytes(f.resolve("images/b.png"))
        repo().start()
        assertEquals(setOf("a.png", "b.png"), Files.list(f.resolve("images")).use { s -> s.map { it.name }.toList().toSet() })
        assertContentEquals(b, Files.readAllBytes(f.resolve("images/b.png")))
        assertEquals(setOf("images", "skin.json"), Files.list(f).use { s -> s.map { it.name }.toList().toSet() })
    }

    @Test
    fun discardAndSweep() {
        folderSkin("oak", "a.png")
        val r = repo().apply { rescan() }
        val st = r.stageImages(SkinId("oak/"))
        r.discardStaging(dir)
        r.discardStaging(dir.resolve("oak"))
        assertTrue(Files.isDirectory(dir))
        assertTrue(Files.isDirectory(dir.resolve("oak")))
        r.discardStaging(st)
        assertFalse(Files.exists(st))
        Files.createDirectories(dir.resolve(".edit-x/images"))
        repo().start()
        assertFalse(Files.exists(dir.resolve(".edit-x")))
    }

    @Test
    fun addImageFixesExtension() {
        val r = repo().apply { rescan() }
        val st = r.stageImages(SkinId("x.json"))
        png(src.resolve("photo.gif"))
        val jpg = BufferedImage(4, 4, BufferedImage.TYPE_INT_RGB)
        ImageIO.write(jpg, "jpg", src.resolve("scan").toFile())
        val a = r.addImage(st, src.resolve("photo.gif")).getOrThrow()
        val b = r.addImage(st, src.resolve("scan")).getOrThrow()
        assertEquals("images/photo.png", a)
        assertEquals("images/scan.jpg", b)
        assertTrue(SkinParser.parse(text("T", a, b)) is SkinParse.Ok)
        assertTrue(Files.isRegularFile(st.resolve("images/scan.jpg")))
    }

    @Test
    fun startRecoversInterruptedSwap() {
        val only = dir.resolve("only")
        png(only.resolve(".images-old-x/a.png"))
        Files.writeString(only.resolve("skin.json"), text("Only", "images/a.png"))
        val both = folderSkin("both", "b.png")
        png(both.resolve(".images-old-z/c.png"))
        png(both.resolve(".images-new-y/d.png"))
        repo().start()
        assertTrue(Files.isRegularFile(only.resolve("images/a.png")))
        assertFalse(Files.exists(only.resolve(".images-old-x")))
        assertFalse(Files.exists(both.resolve(".images-old-z")))
        assertFalse(Files.exists(both.resolve(".images-new-y")))
        assertTrue(Files.isRegularFile(both.resolve("images/b.png")))
    }

    @Test
    fun duplicateSkipsSwapLeftovers() {
        val f = folderSkin("oak", "a.png")
        png(f.resolve(".images-old-q/z.png"))
        val r = repo().apply { rescan() }
        val copy = r.duplicate(SkinId("oak/")).getOrThrow()
        assertFalse(Files.exists(dir.resolve(copy.value).resolve(".images-old-q")))
        assertTrue(Files.isRegularFile(dir.resolve(copy.value).resolve("images/a.png")))
    }

    @Test
    fun swapFailureRestoresImages() {
        val f = folderSkin("oak", "a.png", "b.png")
        val r = repo().apply { rescan() }
        val st = r.stageImages(SkinId("oak/"))
        val before = Files.readAllBytes(f.resolve("skin.json"))
        val imgs = Files.list(f.resolve("images")).use { s -> s.toList().sorted().map { it.name to Files.readAllBytes(it) } }
        r.afterOldMoved = { throw java.io.IOException("boom") }
        val res = r.saveWithImages(SkinId("oak/"), text("Oak", "images/a.png"), st)
        assertTrue(res.isFailure)
        assertContentEquals(before, Files.readAllBytes(f.resolve("skin.json")))
        val after = Files.list(f.resolve("images")).use { s -> s.toList().sorted().map { it.name to Files.readAllBytes(it) } }
        assertEquals(imgs.map { it.first }, after.map { it.first })
        imgs.zip(after).forEach { (x, y) -> assertContentEquals(x.second, y.second) }
        assertEquals(setOf("images", "skin.json"), Files.list(f).use { s -> s.map { it.name }.toList().toSet() })
    }
}
