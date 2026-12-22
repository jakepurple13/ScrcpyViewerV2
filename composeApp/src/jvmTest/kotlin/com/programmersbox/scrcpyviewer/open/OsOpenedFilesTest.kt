package com.programmersbox.scrcpyviewer.open

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.net.URI
import java.nio.file.Files
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals

class OsOpenedFilesTest {
    @Test
    fun aFileLinkToAReproIsOpenedAndOtherLinksAreNot() = runBlocking {
        val dir = Files.createTempDirectory("os-open")
        val repro = dir.resolve("from finder.vwrrepro").also { it.writeText("zip") }
        OsOpenedFiles.offerUri(URI("scrcpyvwr://pair?code=1"))
        OsOpenedFiles.offerUri(dir.resolve("note.txt").also { it.writeText("x") }.toUri())
        OsOpenedFiles.offerUri(repro.toUri())
        assertEquals(repro.toAbsolutePath().normalize(), withTimeout(2_000) { OsOpenedFiles.files.first() })
    }
}
