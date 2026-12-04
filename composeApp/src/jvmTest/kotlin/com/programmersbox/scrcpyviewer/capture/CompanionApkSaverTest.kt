package com.programmersbox.scrcpyviewer.capture

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CompanionApkSaverTest {
    private val root = Files.createTempDirectory("apk-saver")
    private val phone = root.resolve("p.apk").also { Files.writeString(it, "phone") }
    private val wear = root.resolve("w.apk").also { Files.writeString(it, "wear") }
    private fun saver(dir: java.nio.file.Path = root.resolve("out")) = CompanionApkSaver(
        { if (it == CompanionEdition.PhoneTablet) phone else wear }, dir, "1.2.3",
    )

    @Test
    fun savesWithVersionedName(): Unit = runBlocking {
        val s = saver()
        assertEquals("scrcpy-vwr-companion-1.2.3.apk", s.save(CompanionEdition.PhoneTablet).fileName.toString())
        assertEquals("scrcpy-vwr-companion-wear-1.2.3.apk", s.save(CompanionEdition.Wear).fileName.toString())
        assertEquals("wear", Files.readString(root.resolve("out/scrcpy-vwr-companion-wear-1.2.3.apk")))
    }

    @Test
    fun createsFolders(): Unit = runBlocking {
        val deep = root.resolve("a/b/c")
        assertTrue(Files.isRegularFile(saver(deep).save(CompanionEdition.PhoneTablet)))
    }

    @Test
    fun secondSaveReplaces(): Unit = runBlocking {
        val s = saver()
        s.save(CompanionEdition.PhoneTablet)
        Files.writeString(phone, "newer")
        val path = s.save(CompanionEdition.PhoneTablet)
        assertEquals("newer", Files.readString(path))
        assertEquals(1, Files.list(root.resolve("out")).use { it.count() }, "no temp file left")
    }

    @Test
    fun missingApkIsUnavailable(): Unit = runBlocking {
        val s = CompanionApkSaver({ null }, root.resolve("out"), "1.2.3")
        assertFalse(s.available(CompanionEdition.Wear))
        assertTrue(runCatching { s.save(CompanionEdition.Wear) }.exceptionOrNull() is java.io.IOException)
    }
}

/** A saver for tests that don't save: no APK is bundled. */
fun noCompanionSaver() = CompanionApkSaver({ null }, java.nio.file.Path.of("."), "0")
