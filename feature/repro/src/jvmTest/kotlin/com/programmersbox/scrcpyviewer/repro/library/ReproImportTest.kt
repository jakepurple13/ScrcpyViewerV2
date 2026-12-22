package com.programmersbox.scrcpyviewer.repro.library

import java.nio.file.Files
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ReproImportTest {
    private val root = Files.createTempDirectory("import")
    private val dir = Files.createDirectories(root.resolve("Scrcpy Vwr"))
    private val elsewhere = Files.createDirectories(root.resolve("Desktop"))

    @Test
    fun fileInTheFolderIsNotCopied() {
        val f = dir.resolve("a.vwrrepro").also { it.writeText("a") }
        assertEquals(ImportedRepro(f, copied = false), importRepro(f, dir))
        assertEquals(1, Files.list(dir).use { it.count() })
    }

    @Test
    fun copyKeepsTheOriginal() {
        val f = elsewhere.resolve("a.vwrrepro").also { it.writeText("from desk") }
        val got = importRepro(f, dir)
        assertEquals(ImportedRepro(dir.resolve("a.vwrrepro"), copied = true), got)
        assertEquals("from desk", got.file.readText())
        assertTrue(Files.exists(f))
    }

    @Test
    fun takenNameGetsANumber() {
        dir.resolve("a.vwrrepro").writeText("mine")
        dir.resolve("a (2).vwrrepro").writeText("mine too")
        val f = elsewhere.resolve("a.vwrrepro").also { it.writeText("theirs") }
        val got = importRepro(f, dir)
        assertEquals(dir.resolve("a (3).vwrrepro"), got.file)
        assertEquals("mine", dir.resolve("a.vwrrepro").readText())
        assertEquals("theirs", got.file.readText())
    }

    @Test
    fun failedCopyLeavesNoTruncatedRepro() {
        val f = elsewhere.resolve("a.vwrrepro").also { it.writeText("whole") }
        val failing: (java.nio.file.Path, java.nio.file.Path) -> Unit = { _, to -> to.writeText("wh"); throw java.io.IOException("disk full") }
        assertFailsWith<java.io.IOException> { importRepro(f, dir, failing) }
        assertEquals(emptyList(), Files.list(dir).use { it.toList() }, "left files in the folder")
    }

    @Test
    fun theFolderReachedByASymlinkIsTheSameFolder() {
        val f = dir.resolve("a.vwrrepro").also { it.writeText("a") }
        val link = Files.createSymbolicLink(root.resolve("link"), dir)
        val got = importRepro(link.resolve("a.vwrrepro"), dir)
        assertEquals(false, got.copied)
        assertEquals(listOf(f.fileName), Files.list(dir).use { s -> s.map { it.fileName }.toList() })
    }
}
