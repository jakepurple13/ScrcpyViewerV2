package com.programmersbox.scrcpyviewer.traces

import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.window.ObjC
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** Where a removed recorded trace goes. */
interface TraceTrash {
    /** Moves [path] away; true when the file is gone, false when it was kept (moving it failed). */
    fun trash(path: Path): Boolean

    /**
     * The system trash. No AWT (the app runs on Tao): macOS asks NSFileManager, Windows sends the file to the Recycle
     * Bin through PowerShell, Linux runs `gio trash`. A plain delete only where that mechanism is missing; a move that
     * fails keeps the file. Blocking: call it off the UI thread.
     */
    object System : TraceTrash by SystemTrash(OpenPlatform.current(), ::macTrash, ::runTrashCommand)
}

/** What one try at moving a file to the trash did. */
internal enum class TrashOutcome {
    Moved,
    /** The mechanism ran and failed (an error, a timeout, the user cancelled). */
    Failed,
    /** The platform has no way to move it to the trash here (no gio, no PowerShell, no NSFileManager). */
    Unavailable,
}

/** A trash command and the environment it needs. */
internal data class TrashCommand(val command: List<String>, val environment: Map<String, String> = emptyMap())

/** The environment variable that hands PowerShell the path, so the path is never parsed as script. */
internal const val TrashPathVariable = "SCRCPY_VWR_TRASH"

/** [TraceTrash.System]'s policy, with the platform and the ways it moves a file passed in (tests fake them). */
internal class SystemTrash(
    private val platform: OpenPlatform,
    private val mac: (Path) -> TrashOutcome,
    private val run: (TrashCommand) -> TrashOutcome,
) : TraceTrash {
    override fun trash(path: Path): Boolean {
        val outcome = runCatching {
            if (platform == OpenPlatform.Mac) mac(path) else run(trashCommand(path.toString(), platform))
        }.getOrDefault(TrashOutcome.Failed)
        return when (outcome) {
            TrashOutcome.Unavailable -> {
                Files.deleteIfExists(path)
                true
            }
            // Still there after a reported move: kept, and reported as not moved.
            TrashOutcome.Moved -> !Files.exists(path)
            TrashOutcome.Failed -> false
        }
    }
}

/** NSFileManager's trashItemAtURL:resultingItemURL:error:, inside its own autorelease pool (this is an IO thread). */
private fun macTrash(path: Path): TrashOutcome {
    val pool = try {
        ObjC.msgPtr(ObjC.msgPtr(ObjC.cls("NSAutoreleasePool"), "alloc") ?: return TrashOutcome.Unavailable, "init")
            ?: return TrashOutcome.Unavailable
    } catch (_: LinkageError) {
        return TrashOutcome.Unavailable // No libobjc to load.
    } catch (_: IllegalStateException) {
        return TrashOutcome.Unavailable // ObjC.cls: no such class.
    }
    try {
        val manager = runCatching { ObjC.msgPtr(ObjC.cls("NSFileManager"), "defaultManager") }.getOrNull()
            ?: return TrashOutcome.Unavailable
        val url = ObjC.msgPtr(ObjC.cls("NSURL"), "fileURLWithPath:", ObjC.nsString(path.toAbsolutePath().toString()))
            ?: return TrashOutcome.Failed
        val moved = ObjC.msgBool(manager, "trashItemAtURL:resultingItemURL:error:", url, null, null)
        return if (moved) TrashOutcome.Moved else TrashOutcome.Failed
    } finally {
        ObjC.msgVoid(pool, "drain")
    }
}

/** The command that moves [file] to the trash on [platform] (Windows and Linux; macOS uses NSFileManager). */
internal fun trashCommand(file: String, platform: OpenPlatform): TrashCommand = when (platform) {
    // The path goes in an environment variable: inlined in the script, a quote in a name (', ’, ‘…) would end it.
    OpenPlatform.Windows -> TrashCommand(
        listOf(
            "powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
            "Add-Type -AssemblyName Microsoft.VisualBasic; " +
                "[Microsoft.VisualBasic.FileIO.FileSystem]::DeleteFile(\$env:$TrashPathVariable, 'OnlyErrorDialogs', 'SendToRecycleBin')",
        ),
        mapOf(TrashPathVariable to file),
    )
    OpenPlatform.Linux, OpenPlatform.Mac -> TrashCommand(listOf("gio", "trash", file))
}

/** Runs [command] to its end (up to 30 s): Moved on exit 0, Unavailable when the program isn't there. */
private fun runTrashCommand(command: TrashCommand): TrashOutcome {
    val process = try {
        ProcessBuilder(command.command)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .apply { environment().putAll(command.environment) }
            .start()
    } catch (_: IOException) {
        return TrashOutcome.Unavailable
    }
    if (!process.waitFor(30, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        return TrashOutcome.Failed
    }
    return if (process.exitValue() == 0) TrashOutcome.Moved else TrashOutcome.Failed
}
