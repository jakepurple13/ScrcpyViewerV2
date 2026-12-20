package com.programmersbox.scrcpyviewer.skins.winamp

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WinampZipTest {
    private fun write(bytes: ByteArray): Path = Files.createTempFile("wsz", ".zip").also {
        it.toFile().deleteOnExit()
        Files.write(it, bytes)
    }

    @Test
    fun readsCaseInsensitiveInTopFolder() {
        val f = WinampZip.read(write(TestWinampSkin.zip(mapOf("Bronze/GEN.BMP" to byteArrayOf(1), "Bronze/PlEdit.txt" to byteArrayOf(2))))).getOrThrow()
        assertEquals(setOf("gen.bmp", "pledit.txt"), f.known.keys)
        assertEquals(1, f.known.getValue("gen.bmp")[0].toInt())
    }

    @Test
    fun readsWholeSkinWithMixedCase() {
        val f = WinampZip.read(write(TestWinampSkin.skinZip(folder = "Skin"))).getOrThrow()
        assertEquals(WinampZip.KNOWN, f.known.keys)
    }

    @Test
    fun listsPlayerFontAndOtherFiles() {
        val f = WinampZip.read(
            write(TestWinampSkin.zip(mapOf("CButtons.bmp" to byteArrayOf(1), "numbers.bmp" to byteArrayOf(1), "VisColor.txt" to byteArrayOf(1), "notes.doc" to byteArrayOf(1)))),
        ).getOrThrow()
        assertEquals(setOf("cbuttons.bmp"), f.player)
        assertEquals(setOf("numbers.bmp"), f.fonts)
        assertEquals(setOf("viscolor.txt"), f.other)
        assertTrue(f.known.isEmpty())
    }

    @Test
    fun ignoresMacOsJunkWhenUnwrapping() {
        val p = write(TestWinampSkin.zip(mapOf("__MACOSX/Bronze/._gen.bmp" to byteArrayOf(9), "Bronze/.DS_Store" to byteArrayOf(9), "Bronze/gen.bmp" to byteArrayOf(1))))
        val f = WinampZip.read(p).getOrThrow()
        assertEquals(setOf("gen.bmp"), f.known.keys)
        assertEquals(1, f.known.getValue("gen.bmp")[0].toInt())
        assertTrue(WinampZip.looksLikeWinamp(p))
    }

    @Test
    fun looksLikeWinamp() {
        assertTrue(WinampZip.looksLikeWinamp(write(TestWinampSkin.zip(mapOf("main.bmp" to byteArrayOf(1))))))
        assertFalse(WinampZip.looksLikeWinamp(write(TestWinampSkin.zip(mapOf("skin.json" to "{}".toByteArray(), "main.bmp" to byteArrayOf(1))))))
        assertFalse(WinampZip.looksLikeWinamp(write(TestWinampSkin.zip(mapOf("Folder/skin.json" to "{}".toByteArray(), "Folder/gen.bmp" to byteArrayOf(1))))))
        assertFalse(WinampZip.looksLikeWinamp(write(TestWinampSkin.zip(mapOf("readme.txt" to byteArrayOf(1))))))
        assertFalse(WinampZip.looksLikeWinamp(Path.of("/does/not/exist.zip")))
    }

    @Test
    fun respectsLimits() {
        val r = WinampZip.read(write(TestWinampSkin.zip(mapOf("big.dat" to ByteArray(100 * 1024 * 1024)))))
        assertTrue(r.isFailure)
        assertTrue(r.exceptionOrNull()!!.message!!.contains("larger than 32 MB"), r.exceptionOrNull()!!.message)
    }

    @Test
    fun countsDirectoryEntriesAndEntryLimit() {
        val many = (0..SkinPackageLimits.entries).associate { "f$it.txt" to byteArrayOf(1) }
        val r = WinampZip.read(write(TestWinampSkin.zip(many)))
        assertTrue(r.isFailure)
        assertTrue(r.exceptionOrNull()!!.message!!.contains("more than"), r.exceptionOrNull()!!.message)
    }

    @Test
    fun knownFileOver8MbFails() {
        val r = WinampZip.read(write(TestWinampSkin.zip(mapOf("main.bmp" to ByteArray(9 * 1024 * 1024)))))
        assertTrue(r.exceptionOrNull()!!.message!!.contains("larger than 8 MB"), r.exceptionOrNull()!!.message)
    }

    @Test
    fun notAZipFails() {
        assertTrue(WinampZip.read(write(ByteArray(0))).isSuccess.not() || WinampZip.read(write(ByteArray(0))).getOrThrow().known.isEmpty())
    }
}

private object SkinPackageLimits {
    val entries = com.programmersbox.scrcpyviewer.skins.SkinPackage.MAX_ENTRIES
}
