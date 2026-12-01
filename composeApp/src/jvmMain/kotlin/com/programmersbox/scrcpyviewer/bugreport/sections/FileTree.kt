package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.WindowDump
import com.programmersbox.scrcpyviewer.bugreport.readVisibleWindows
import java.io.IOException
import java.util.zip.ZipFile

/** What Files shows for an entry opened as a tree. */
sealed interface FileTree {
    /** A protobuf dump decoded without its schema: its top-level fields. */
    data class Proto(val fields: List<ProtoNode>) : FileTree

    /** `visible_windows.zip`: one view tree per window. */
    data class Windows(val windows: List<WindowDump>) : FileTree

    /** A file with nothing in it (dumpstate writes empty `.proto` files under `proto/` for services that timed out). */
    data object Empty : FileTree

    /** The file could not be read: [reason] says why. */
    data class Failed(val reason: String) : FileTree
}

/** The largest file Files decodes as a tree. */
internal const val MaxTreeBytes = 32 * 1024 * 1024

private const val VISIBLE_WINDOWS = "visible_windows.zip"

/** True for an entry Files opens as a tree: a protobuf dump under `proto/` (`proto/activity.proto`) or `visible_windows.zip`. */
fun isTreeEntry(name: String): Boolean {
    val base = name.substringAfterLast('/')
    if (base == VISIBLE_WINDOWS) return true
    val dir = name.substringBeforeLast('/', "").substringAfterLast('/')
    return dir == "proto" && base.endsWith(".proto", ignoreCase = true)
}

/**
 * Reads zip entry [name] of [file] as a tree: `visible_windows.zip` through [readVisibleWindows], any other entry as a
 * schema-less protobuf ([decodeProtoTree]). Never throws for bad input: a missing, too large or corrupt file gives
 * [FileTree.Failed]. Reads the zip, so call it off the UI thread. [check] runs every few thousand fields of a protobuf
 * decode; a cancelled caller passes its job's `ensureActive` so a long decode stops.
 */
fun readFileTree(file: BugReportFile, name: String, check: () -> Unit = {}): FileTree {
    if (name.substringAfterLast('/') == VISIBLE_WINDOWS) return FileTree.Windows(readVisibleWindows(file))
    val bytes = try {
        ZipFile(file.zipPath.toFile()).use { zip ->
            val entry = zip.getEntry(name) ?: return FileTree.Failed("It isn't in the report")
            zip.getInputStream(entry).use { it.readNBytes(MaxTreeBytes + 1) }
        }
    } catch (e: IOException) {
        return FileTree.Failed(e.message ?: "The zip can't be read")
    }
    return protoTree(bytes, check)
}

/** [bytes] as a [FileTree]: empty, too large, decoded, or failed with the decoder's reason. */
fun protoTree(bytes: ByteArray, check: () -> Unit = {}): FileTree = when {
    bytes.isEmpty() -> FileTree.Empty
    bytes.size > MaxTreeBytes -> FileTree.Failed("It is larger than ${MaxTreeBytes / (1024 * 1024)} MB")
    else -> try {
        FileTree.Proto(decodeProtoTree(bytes, check))
    } catch (e: IllegalArgumentException) {
        FileTree.Failed(e.message ?: "It isn't a protobuf message")
    }
}
