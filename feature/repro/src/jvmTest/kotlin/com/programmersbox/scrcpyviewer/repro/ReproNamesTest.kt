package com.programmersbox.scrcpyviewer.repro

import java.nio.file.Files
import java.time.LocalDateTime
import kotlin.io.path.createFile
import kotlin.test.Test
import kotlin.test.assertEquals

class ReproNamesTest {
    @Test
    fun sameMinuteGetsANumber() {
        val dir = Files.createTempDirectory("repro-names")
        val at = LocalDateTime.of(2026, 12, 21, 12, 30)
        val first = reproFile(dir, "Pixel 8", at)
        assertEquals("repro-Pixel_8-1221-1230.vwrrepro", first.fileName.toString())
        first.createFile()
        val second = reproFile(dir, "Pixel 8", at)
        assertEquals("repro-Pixel_8-1221-1230-2.vwrrepro", second.fileName.toString())
        second.createFile()
        assertEquals("repro-Pixel_8-1221-1230-3.vwrrepro", reproFile(dir, "Pixel 8", at).fileName.toString())
        assertEquals("repro-a_b_c-1221-1230.vwrrepro", reproFile(dir, "a/b:c", at).fileName.toString())
    }

    @Test
    fun aClaimedNameIsNotGivenTwice() {
        val dir = Files.createTempDirectory("repro-claims")
        val at = LocalDateTime.of(2026, 12, 21, 12, 30)
        val first = claimReproFile(dir, "Pixel 8", at)
        val second = claimReproFile(dir, "Pixel 8", at)
        assertEquals("repro-Pixel_8-1221-1230.vwrrepro", first.fileName.toString())
        assertEquals("repro-Pixel_8-1221-1230-2.vwrrepro", second.fileName.toString())
        releaseReproFile(first)
        assertEquals("repro-Pixel_8-1221-1230.vwrrepro", claimReproFile(dir, "Pixel 8", at).fileName.toString())
    }
}
