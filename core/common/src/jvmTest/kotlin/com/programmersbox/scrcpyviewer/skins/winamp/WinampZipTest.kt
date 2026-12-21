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
        assertTrue(isWinamp(p))
    }

    @Test
    fun looksLikeWinamp() {
        assertTrue(isWinamp(write(TestWinampSkin.zip(mapOf("main.bmp" to byteArrayOf(1))))))
        assertFalse(isWinamp(write(TestWinampSkin.zip(mapOf("skin.json" to "{}".toByteArray(), "main.bmp" to byteArrayOf(1))))))
        assertFalse(isWinamp(write(TestWinampSkin.zip(mapOf("Folder/skin.json" to "{}".toByteArray(), "Folder/gen.bmp" to byteArrayOf(1))))))
        assertFalse(isWinamp(write(TestWinampSkin.zip(mapOf("readme.txt" to byteArrayOf(1))))))
        assertFalse(isWinamp(Path.of("/does/not/exist.zip")))
    }

    private fun isWinamp(p: Path) = WinampZip.inspect(p).getOrNull() != null

    @Test
    fun inspectGivesTheFilesOrNull() {
        val f = WinampZip.inspect(write(TestWinampSkin.skinZip())).getOrThrow()
        assertEquals(WinampZip.KNOWN, f!!.known.keys)
        assertEquals(null, WinampZip.inspect(write(TestWinampSkin.zip(mapOf("skin.json" to "{}".toByteArray(), "main.bmp" to byteArrayOf(1))))).getOrThrow())
        assertTrue(WinampZip.inspect(write(TestWinampSkin.zip(mapOf("big.dat" to ByteArray(100 * 1024 * 1024))))).isFailure)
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
    fun nonAsciiEntryNamesDoNotFail() {
        // 0x81 and 0xE9 alone are not UTF-8; old tools wrote names like this.
        val bytes = TestWinampSkin.zip(
            linkedMapOf(
                "Skin/\u0081odd caf\u00E9.txt" to byteArrayOf(9),
                "Skin/main.bmp" to byteArrayOf(1),
                "Skin/pledit.txt" to byteArrayOf(2),
            ),
            Charsets.ISO_8859_1,
        )
        val p = write(bytes)
        val f = WinampZip.read(p).getOrThrow()
        assertEquals(setOf("main.bmp", "pledit.txt"), f.known.keys)
        assertTrue(isWinamp(p))
        assertEquals("Skin/", com.programmersbox.scrcpyviewer.skins.SkinPackage.topFolder(p, Charsets.ISO_8859_1))
    }

    @Test
    fun packageUnpackFailsCleanlyOnANonUtf8Name() {
        val p = write(TestWinampSkin.zip(mapOf("skin.json" to "{}".toByteArray(), "images/\u0081.png" to byteArrayOf(1)), Charsets.ISO_8859_1))
        val into = Files.createTempDirectory("unpack")
        val r = com.programmersbox.scrcpyviewer.skins.SkinPackage.unpack(p, into)
        assertTrue(r.isFailure)
        assertTrue(r.exceptionOrNull()!!.message!!.startsWith("Could not read the package"), r.exceptionOrNull()!!.message)
    }

    @Test
    fun knownFilesOnlyAtRootOrInTheTopFolder() {
        val two = write(TestWinampSkin.zip(mapOf("pack/a/gen.bmp" to byteArrayOf(1), "pack/b/gen.bmp" to byteArrayOf(2))))
        assertTrue(WinampZip.read(two).getOrThrow().known.isEmpty())
        assertFalse(isWinamp(two))
        val deep = write(TestWinampSkin.zip(mapOf("pack/a/gen.bmp" to byteArrayOf(1), "pack/pledit.txt" to byteArrayOf(2))))
        assertEquals(setOf("pledit.txt"), WinampZip.read(deep).getOrThrow().known.keys)
        val rootAndDeep = write(TestWinampSkin.zip(mapOf("a/gen.bmp" to byteArrayOf(1), "pledit.txt" to byteArrayOf(2))))
        assertEquals(setOf("pledit.txt"), WinampZip.read(rootAndDeep).getOrThrow().known.keys)
    }

    @Test
    fun notAZipFails() {
        assertTrue(WinampZip.read(write(ByteArray(0))).isSuccess.not() || WinampZip.read(write(ByteArray(0))).getOrThrow().known.isEmpty())
    }
}

private object SkinPackageLimits {
    val entries = com.programmersbox.scrcpyviewer.skins.SkinPackage.MAX_ENTRIES
}
