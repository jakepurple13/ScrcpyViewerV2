package com.programmersbox.scrcpyviewer.skins

import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.theme.ThemePalette
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SkinInboxTest {
    private val root: Path = Files.createTempDirectory("skin-inbox")
    private val skinsDir = root.resolve("skins")
    private val inboxDir = root.resolve("skins-inbox")
    private val scope = CoroutineScope(Job())
    private val skins = SkinRepository(skinsDir, scope) { setOf("Arial") }.apply { start() }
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

    private fun drop(file: String, text: String, modified: Long = 0L): Path =
        inboxDir.resolve(file).also {
            Files.writeString(it, text)
            Files.setLastModifiedTime(it, FileTime.fromMillis(modified))
        }

    private fun idOf(name: String) = skins.entries.value.single { it.name == name }.id

    @Test
    fun cleanSkinIsAddedAndPicked() {
        drop("vaporwave.json", minimal("Vaporwave"))
        inbox.processOnce()
        assertFalse(Files.exists(inboxDir.resolve("vaporwave.json")))
        val s = settings.settings.value
        assertEquals(ThemeStyle.Custom.name, s.themeStyle)
        assertEquals(idOf("Vaporwave").value, s.customSkin)
        assertEquals(listOf("✦ AI made the skin Vaporwave"), messages)
    }

    @Test
    fun authorNamesTheMessage() {
        drop("v.json", minimal("Vaporwave", ""","author":"Claude""""))
        inbox.processOnce()
        assertEquals(listOf("✦ Claude made the skin Vaporwave"), messages)
    }

    @Test
    fun sameNameUpdates() {
        drop("a.json", minimal("Vaporwave"))
        inbox.processOnce()
        drop("b.json", minimal("Vaporwave", ""","shape":{"corner":3}"""))
        inbox.processOnce()
        assertEquals(1, skins.entries.value.count { it.name == "Vaporwave" })
        assertEquals("✦ AI updated the skin Vaporwave", messages.last())
        assertTrue(skins.entries.value.single { it.name == "Vaporwave" }.file?.corner == 3f)
    }

    @Test
    fun warningRejectsAndChangesNothing() {
        val before = settings.settings.value
        drop("bad.json", minimal("Bad", ""","colors":{"surface":"#202020","onSurface":"#202020"}"""))
        inbox.processOnce()
        assertFalse(Files.exists(inboxDir.resolve("bad.json")))
        assertTrue(Files.exists(inboxDir.resolve("rejected/bad.json")))
        val reason = Files.readString(inboxDir.resolve("rejected/bad.json.error.txt"))
        assertTrue(reason.contains("Body text on panes"), reason)
        assertEquals(before, settings.settings.value)
        assertTrue(skins.entries.value.none { it.name == "Bad" })
        assertEquals(emptyList(), messages)
    }

    @Test
    fun tmpFileIgnored() {
        drop("x.json.tmp", minimal("Half"))
        inbox.processOnce()
        assertTrue(Files.exists(inboxDir.resolve("x.json.tmp")))
        assertTrue(skins.entries.value.none { it.name == "Half" })
    }

    @Test
    fun badJsonWaitsThenRejects() {
        drop("broken.json", "{\"format\":1,", modified = 10_000)
        now = 11_000
        inbox.processOnce()
        assertTrue(Files.exists(inboxDir.resolve("broken.json")), "a file still being written waits")
        now = 13_000
        inbox.processOnce()
        assertTrue(Files.exists(inboxDir.resolve("rejected/broken.json")))
        assertTrue(Files.exists(inboxDir.resolve("rejected/broken.json.error.txt")))
    }

    @Test
    fun newestPickedWhenTwoArrive() {
        drop("z.json", minimal("Older"), modified = 1_000)
        drop("a.json", minimal("Newer"), modified = 2_000)
        now = 5_000
        inbox.processOnce()
        assertTrue(skins.entries.value.any { it.name == "Older" })
        assertEquals(idOf("Newer").value, settings.settings.value.customSkin)
    }

    @Test
    fun otherSettingsUntouched() {
        settings.update { it.copy(themeMode = ThemeMode.Dark, themePalette = ThemePalette.Indigo.name, retroPalette = true) }
        drop("v.json", minimal("Vaporwave"))
        inbox.processOnce()
        val s = settings.settings.value
        assertEquals(ThemeMode.Dark, s.themeMode)
        assertEquals(ThemePalette.Indigo.name, s.themePalette)
        assertTrue(s.retroPalette)
    }

    @Test
    fun sampleNameExtendingSampleIsAddedAsNumberedCopy() {
        drop("eq.json", minimal("Equalizer", ""","extends":"Equalizer","type":{"font":"Arial","display":"Arial"},"colors":{"primary":"#FF71CE"}"""))
        inbox.processOnce()
        val error = inboxDir.resolve("rejected/eq.json.error.txt")
        assertFalse(Files.exists(error), if (Files.exists(error)) Files.readString(error) else "")
        assertEquals(idOf("Equalizer 2").value, settings.settings.value.customSkin)
    }

    @Test
    fun fileThatKeepsThrowingIsRejectedAfterThreeTriesAndHalfAMinute() {
        // Bytes that aren't UTF-8 make reading the file throw.
        val bad = inboxDir.resolve("bad.json")
        Files.write(bad, byteArrayOf(0xC3.toByte(), 0x28))
        Files.setLastModifiedTime(bad, FileTime.fromMillis(0))
        now = 10_000
        repeat(5) { inbox.processOnce() }
        // Many quick throws alone aren't enough: a writer that paused (a lock on Windows) keeps the modified time.
        assertTrue(Files.exists(bad), "still waiting before half a minute passed")
        assertFalse(Files.exists(inboxDir.resolve("rejected/bad.json")))
        now = 40_000
        inbox.processOnce()
        assertFalse(Files.exists(bad))
        assertTrue(Files.exists(inboxDir.resolve("rejected/bad.json")))
        val err = Files.readString(inboxDir.resolve("rejected/bad.json.error.txt"))
        assertEquals("Couldn't read this skin: the file isn't UTF-8 text.\n", err)
    }

    @Test
    fun aFileThrowingOnlyTwiceIsNotRejectedHoweverLong() {
        val bad = inboxDir.resolve("bad.json")
        Files.write(bad, byteArrayOf(0xC3.toByte(), 0x28))
        Files.setLastModifiedTime(bad, FileTime.fromMillis(0))
        now = 10_000
        inbox.processOnce()
        now = 100_000
        inbox.processOnce()
        assertTrue(Files.exists(bad))
    }

    @Test
    fun extensionsMatchInAnyCaseAndTmpIsIgnored() {
        drop("a.JSON", minimal("Upper"))
        drop("b.Json", minimal("Mixed"))
        drop("c.json.TMP", minimal("Temp"))
        inbox.processOnce()
        assertFalse(Files.exists(inboxDir.resolve("a.JSON")))
        assertFalse(Files.exists(inboxDir.resolve("b.Json")))
        assertTrue(Files.exists(inboxDir.resolve("c.json.TMP")))
        assertEquals(setOf("Upper", "Mixed"), skins.entries.value.filter { !it.id.isBuiltin }.map { it.name }.toSet())
    }
}
