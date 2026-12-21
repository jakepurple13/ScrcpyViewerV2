package com.programmersbox.scrcpyviewer.skins

import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SkinInboxPackageTest {
    private val root: Path = Files.createTempDirectory("skin-inbox-pkg")
    private val skinsDir = root.resolve("skins")
    private val inboxDir = root.resolve("skins-inbox")
    private val scope = CoroutineScope(Job())
    private val skins = SkinRepository(skinsDir, scope, imageColor = ::firstPixel) { setOf("Arial") }.apply { start() }
    private val settings = AppSettings(root.resolve("settings.json"))
    private var now = 0L
    private val inbox = SkinInbox(inboxDir, skins, settings) { now }
    private val messages = mutableListOf<String>()

    init {
        Files.createDirectories(inboxDir)
        scope.launch(Dispatchers.Unconfined) { inbox.messages.collect { messages += it } }
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    private fun firstPixel(file: Path, slice: List<Int>): Long? =
        ImageIO.read(file.toFile())?.getRGB(0, 0)?.toLong()?.and(0xFFFFFFFFL)

    private fun png(w: Int = 4, h: Int = 4): ByteArray {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.color = Color.WHITE
        g.fillRect(0, 0, w, h)
        g.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(img, "png", it) }.toByteArray()
    }

    private fun skin(name: String, text: String = "#000000") =
        """{"format":2,"name":"$name","author":"Claude","colors":{"onSurface":"#000000"},"dark":{"colors":{"onSurface":"#000000"}},"components":{"panel":{"fill":{"image":"images/p.png"},"text":"$text"}}}"""

    private fun drop(file: String, json: String = skin("Wood"), image: ByteArray = png(), modified: Long = 0L): Path =
        inboxDir.resolve(file).also { p ->
            ZipOutputStream(Files.newOutputStream(p)).use { z ->
                z.putNextEntry(ZipEntry("skin.json")); z.write(json.toByteArray()); z.closeEntry()
                z.putNextEntry(ZipEntry("images/p.png")); z.write(image); z.closeEntry()
            }
            Files.setLastModifiedTime(p, FileTime.fromMillis(modified))
        }

    private fun idOf(name: String) = skins.entries.value.single { it.name == name }.id

    @Test
    fun addsAndPicksPackage() {
        drop("wood.vwrskin")
        inbox.processOnce()
        assertFalse(Files.exists(inboxDir.resolve("wood.vwrskin")))
        val s = settings.settings.value
        assertEquals(ThemeStyle.Custom.name, s.themeStyle)
        assertEquals(idOf("Wood").value, s.customSkin)
        assertEquals(listOf("✦ Claude made the skin Wood"), messages)
    }

    @Test
    fun replacesSameNamePackage() {
        drop("a.vwrskin")
        inbox.processOnce()
        drop("b.vwrskin", image = png(6, 6))
        inbox.processOnce()
        assertEquals(1, skins.entries.value.count { it.name == "Wood" })
        assertEquals("✦ Claude updated the skin Wood", messages.last())
    }

    @Test
    fun rejectsBadPackage() {
        now = 10_000 // an unreadable package is held while under RETRY_WINDOW_MS old
        drop("wood.vwrskin", image = png(4097, 1))
        inbox.processOnce()
        assertFalse(Files.exists(inboxDir.resolve("wood.vwrskin")))
        assertTrue(Files.exists(inboxDir.resolve("rejected/wood.vwrskin")))
        val err = Files.readString(inboxDir.resolve("rejected/wood.vwrskin.error.txt"))
        assertTrue(err.lines().first().startsWith("images/p.png: "), err)
        assertTrue(messages.isEmpty())
    }

    @Test
    fun rejectsContrastWarning() {
        drop("pale.vwrskin", skin("Pale", text = "#fefefe"))
        inbox.processOnce()
        assertTrue(Files.exists(inboxDir.resolve("rejected/pale.vwrskin")))
        val err = Files.readString(inboxDir.resolve("rejected/pale.vwrskin.error.txt"))
        assertTrue(err.contains("(panel)") && err.contains("contrast"), err)
        assertTrue(skins.entries.value.none { it.name == "Pale" })
    }

    @Test
    fun waitsForHalfWrittenPackage() {
        val p = inboxDir.resolve("half.vwrskin")
        val full = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z -> z.putNextEntry(ZipEntry("skin.json")); z.write(skin("Half").toByteArray()); z.closeEntry() }
        }.toByteArray()
        Files.write(p, full.copyOf(full.size / 2))
        Files.setLastModifiedTime(p, FileTime.fromMillis(1000))
        now = 1500
        inbox.processOnce()
        assertTrue(Files.exists(p))
        assertFalse(Files.exists(inboxDir.resolve("rejected/half.vwrskin")))
        now = 1000 + 2000 + 1
        inbox.processOnce()
        assertFalse(Files.exists(p))
        assertTrue(Files.exists(inboxDir.resolve("rejected/half.vwrskin")))
    }

    @Test
    fun ignoresTmp() {
        val p = drop("wood.vwrskin.tmp")
        inbox.processOnce()
        assertTrue(Files.exists(p))
        assertFalse(Files.exists(inboxDir.resolve("rejected/wood.vwrskin.tmp")))
        assertTrue(messages.isEmpty())
    }

    @Test
    fun oldestFirstAcrossKinds() {
        Files.writeString(inboxDir.resolve("a.json"), """{"format":2,"name":"Alpha","colors":{"onSurface":"#000000"},"dark":{"colors":{"onSurface":"#000000"}}}""")
        Files.setLastModifiedTime(inboxDir.resolve("a.json"), FileTime.fromMillis(100))
        drop("b.vwrskin", skin("Beta"), modified = 200)
        inbox.processOnce()
        assertTrue(skins.entries.value.any { it.name == "Alpha" })
        assertEquals(idOf("Beta").value, settings.settings.value.customSkin)
        assertEquals(2, messages.size)
        assertTrue(messages.last().contains("Beta"))
    }

    private fun jsonSkin(name: String, image: String = "images/p.png", text: String = "#000000") =
        """{"format":2,"name":"$name","author":"Claude","colors":{"onSurface":"#000000"},"dark":{"colors":{"onSurface":"#000000"}},"components":{"panel":{"fill":{"image":"$image"},"text":"$text"}}}"""

    private fun dropJson(file: String, text: String): Path = inboxDir.resolve(file).also {
        Files.writeString(it, text)
        Files.setLastModifiedTime(it, FileTime.fromMillis(0))
    }

    @Test
    fun jsonWithImagesAndNoFolderSkinIsRejected() {
        now = 10_000
        dropJson("wood.json", jsonSkin("Wood"))
        inbox.processOnce()
        assertTrue(Files.exists(inboxDir.resolve("rejected/wood.json")))
        val err = Files.readString(inboxDir.resolve("rejected/wood.json.error.txt"))
        assertEquals("Images need a .vwrskin package (see Image skins).", err.trim())
        assertTrue(messages.isEmpty())
        assertTrue(skins.entries.value.none { it.name == "Wood" })
    }

    @Test
    fun jsonNamingMissingImageForFolderSkinIsRejected() {
        drop("wood.vwrskin")
        inbox.processOnce()
        now = 10_000
        dropJson("wood.json", jsonSkin("Wood", image = "images/nope.png"))
        inbox.processOnce()
        assertTrue(Files.exists(inboxDir.resolve("rejected/wood.json")))
        val err = Files.readString(inboxDir.resolve("rejected/wood.json.error.txt"))
        assertEquals("images/nope.png: missing", err.trim())
    }

    @Test
    fun jsonWithColorChangesOnlyKeepsFolderSkinImages() {
        drop("wood.vwrskin")
        inbox.processOnce()
        messages.clear()
        val colors = """{"format":2,"name":"Wood","author":"Claude","colors":{"onSurface":"#000000","primary":"#112233"},"dark":{"colors":{"onSurface":"#000000"}},"components":{"panel":{"fill":{"image":"images/p.png"},"text":"#000000"}}}"""
        dropJson("wood.json", colors)
        inbox.processOnce()
        assertFalse(Files.exists(inboxDir.resolve("wood.json")))
        assertEquals(listOf("✦ Claude updated the skin Wood"), messages)
        val folder = skins.folderOf(idOf("Wood"))!!
        assertTrue(Files.isRegularFile(folder.resolve("images/p.png")))
        assertTrue(Files.readString(folder.resolve("skin.json")).contains("#112233"))
    }

    @Test
    fun cleanPackageIsUnpackedOnce() {
        drop("wood.vwrskin")
        val before = skins.unpacks.get()
        inbox.processOnce()
        assertFalse(Files.exists(inboxDir.resolve("wood.vwrskin")))
        assertEquals(1, skins.unpacks.get() - before)
        assertEquals(listOf("✦ Claude made the skin Wood"), messages)
    }

    @Test
    fun uppercasePackageExtensionIsTaken() {
        drop("wood.VWRSKIN")
        inbox.processOnce()
        assertFalse(Files.exists(inboxDir.resolve("wood.VWRSKIN")))
        idOf("Wood")
    }
}
