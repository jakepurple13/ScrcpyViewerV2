package com.programmersbox.scrcpyviewer.traces

import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteExisting
import kotlin.io.path.exists
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The trash commands, built without AWT, and what happens to the file when moving it works, fails or can't run. */
class TraceTrashTest {
    private val root: Path = createTempDirectory("trace-trash")

    @AfterTest
    fun tearDown() {
        root.toFile().deleteRecursively()
    }

    @Test
    fun linuxUsesGioTrash() {
        val cmd = trashCommand("/home/me/a b.pftrace", OpenPlatform.Linux)
        assertEquals(listOf("gio", "trash", "/home/me/a b.pftrace"), cmd.command)
        assertEquals(emptyMap(), cmd.environment)
    }

    @Test
    fun windowsPassesThePathOutsideTheScript() {
        // U+2019 is a PowerShell single quote too: inlined, it would end the string.
        val file = "C:\\Users\\me\\Jacob\u2019s Pixel 'x'.pftrace"
        val cmd = trashCommand(file, OpenPlatform.Windows)
        assertEquals("powershell.exe", cmd.command.first())
        val script = cmd.command.last()
        assertFalse("Jacob" in script, script)
        assertTrue(cmd.command.none { "\u2019" in it }, cmd.command.toString())
        assertTrue("\$env:$TrashPathVariable" in script, script)
        assertTrue("SendToRecycleBin" in script, script)
        assertEquals(mapOf(TrashPathVariable to file), cmd.environment)
    }

    private fun file(): Path = root.resolve("a.pftrace").also { it.writeText("x") }

    @Test
    fun movedFileIsGone() {
        val f = file()
        val trash = SystemTrash(OpenPlatform.Linux, mac = { TrashOutcome.Failed }) { _ -> f.deleteExisting(); TrashOutcome.Moved }
        assertTrue(trash.trash(f))
        assertFalse(f.exists())
    }

    @Test
    fun failedMoveKeepsTheFile() {
        val f = file()
        val trash = SystemTrash(OpenPlatform.Windows, mac = { TrashOutcome.Failed }) { _ -> TrashOutcome.Failed }
        assertFalse(trash.trash(f))
        assertTrue(f.exists(), "a failed move never falls back to a permanent delete")
    }

    @Test
    fun runnerThatThrowsKeepsTheFile() {
        val f = file()
        val trash = SystemTrash(OpenPlatform.Linux, mac = { TrashOutcome.Failed }) { _ -> error("boom") }
        assertFalse(trash.trash(f))
        assertTrue(f.exists())
    }

    @Test
    fun missingMechanismDeletesPlainly() {
        val f = file()
        val trash = SystemTrash(OpenPlatform.Linux, mac = { TrashOutcome.Failed }) { _ -> TrashOutcome.Unavailable }
        assertTrue(trash.trash(f))
        assertFalse(f.exists())
    }

    @Test
    fun macMechanismMissingDeletesPlainly() {
        val f = file()
        val trash = SystemTrash(OpenPlatform.Mac, mac = { TrashOutcome.Unavailable }) { _ -> TrashOutcome.Failed }
        assertTrue(trash.trash(f))
        assertFalse(f.exists())
    }

    @Test
    fun macFailureKeepsTheFile() {
        val f = file()
        val trash = SystemTrash(OpenPlatform.Mac, mac = { TrashOutcome.Failed }) { _ -> TrashOutcome.Moved }
        assertFalse(trash.trash(f))
        assertTrue(f.exists())
    }

    @Test
    fun fileStillThereAfterSuccessIsAFailure() {
        val f = file()
        val trash = SystemTrash(OpenPlatform.Linux, mac = { TrashOutcome.Failed }) { _ -> TrashOutcome.Moved }
        assertFalse(trash.trash(f))
        assertTrue(f.exists(), "kept: the user is told it wasn't moved")
    }
}
