package com.programmersbox.scrcpyviewer.traces

import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.window.ObjC
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/** Where a removed recorded trace goes. */
interface TraceTrash {
    fun trash(path: Path)

    /**
     * The system trash, or a plain delete where the platform has none (or moving fails). No AWT (the app runs on
     * Tao): macOS asks NSFileManager, Windows sends the file to the Recycle Bin through PowerShell, Linux runs
     * `gio trash`. Blocking: call it off the UI thread.
     */
    object System : TraceTrash {
        override fun trash(path: Path) {
            val platform = OpenPlatform.current()
            val moved = runCatching {
                if (platform == OpenPlatform.Mac) macTrash(path) else runTrashCommand(trashCommand(path.toString(), platform))
            }.getOrDefault(false)
            if (!moved || Files.exists(path)) Files.deleteIfExists(path)
        }
    }
}

/** NSFileManager's trashItemAtURL:resultingItemURL:error:; true when it moved the file. */
private fun macTrash(path: Path): Boolean {
    val manager = ObjC.msgPtr(ObjC.cls("NSFileManager"), "defaultManager") ?: return false
    val url = ObjC.msgPtr(ObjC.cls("NSURL"), "fileURLWithPath:", ObjC.nsString(path.toAbsolutePath().toString())) ?: return false
    return ObjC.msgBool(manager, "trashItemAtURL:resultingItemURL:error:", url, null, null)
}

/** The command that moves [file] to the trash on [platform] (Windows and Linux; macOS uses NSFileManager). */
internal fun trashCommand(file: String, platform: OpenPlatform): List<String> = when (platform) {
    // The path as a single-quoted PowerShell string: a quote inside it is doubled.
    OpenPlatform.Windows -> listOf(
        "powershell.exe", "-NoProfile", "-NonInteractive", "-Command",
        "Add-Type -AssemblyName Microsoft.VisualBasic; " +
            "[Microsoft.VisualBasic.FileIO.FileSystem]::DeleteFile('${file.replace("'", "''")}', 'OnlyErrorDialogs', 'SendToRecycleBin')",
    )
    OpenPlatform.Linux, OpenPlatform.Mac -> listOf("gio", "trash", file)
}

/** Runs [command] to its end (up to 30 s); true when it exits with 0. */
private fun runTrashCommand(command: List<String>): Boolean {
    val process = ProcessBuilder(command)
        .redirectOutput(ProcessBuilder.Redirect.DISCARD)
        .redirectError(ProcessBuilder.Redirect.DISCARD)
        .start()
    if (!process.waitFor(30, TimeUnit.SECONDS)) {
        process.destroyForcibly()
        return false
    }
    return process.exitValue() == 0
}
