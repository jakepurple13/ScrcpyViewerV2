package com.programmersbox.scrcpyviewer.bugreport.sections

import com.android.server.os.Architecture
import com.android.server.os.BacktraceFrame
import com.android.server.os.Tombstone
import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import java.time.LocalDateTime

private val log = System.getLogger("scrcpyviewer.ProtoTombstone")

/** The largest protobuf tombstone read; a bigger one is skipped (real ones are tens of KB). */
internal const val MaxTombstoneBytes = 8 * 1024 * 1024

/**
 * Zip entry [name] of [file] read through [decodeTombstone]. Null, with a logged warning, when it is over
 * [MaxTombstoneBytes]: only that much (plus one byte) is ever read.
 */
internal fun readProtoTombstone(file: BugReportFile, name: String, fallback: LocalDateTime): CrashEvent? {
    val bytes = file.entryBytes(name, MaxTombstoneBytes) ?: return null
    if (bytes.size > MaxTombstoneBytes) {
        log.log(System.Logger.Level.WARNING, "Skipping protobuf tombstone $name: larger than ${MaxTombstoneBytes / (1024 * 1024)} MB")
        return null
    }
    return decodeTombstone(name, bytes, fallback)
}

/**
 * A protobuf tombstone (`FS/data/tombstones/tombstone_NN.pb`) as a native [CrashEvent], worded like its text twin:
 * the signal line and the crashing thread's frames as current debuggerd prints them (`tombstone_proto_to_text.cpp`;
 * Android 12's text left the fault address unpadded). Null, with a logged warning, when the bytes are not a tombstone
 * or name no signal (an empty `.pb` decodes to an empty message).
 */
internal fun decodeTombstone(name: String, bytes: ByteArray, fallback: LocalDateTime): CrashEvent? {
    val t = try {
        Tombstone.ADAPTER.decode(bytes)
    } catch (e: Exception) {
        log.log(System.Logger.Level.WARNING, "Skipping unreadable protobuf tombstone $name: $e")
        return null
    }
    val signal = t.signal_info ?: run {
        log.log(System.Logger.Level.WARNING, "Skipping protobuf tombstone $name: no signal")
        return null
    }
    val width = pointerBytes(t.arch)
    val sender = if (signal.has_sender) " from pid ${signal.sender_pid}, uid ${signal.sender_uid}" else ""
    val fault = if (signal.has_fault_address) "0x" + hex(signal.fault_address, width) else "--------"
    val message = "signal ${signal.number} (${signal.name}), code ${signal.code} (${signal.code_name}$sender), fault addr $fault"
    val thread = t.threads[t.tid] ?: t.threads.values.firstOrNull()
    val trace = thread?.current_backtrace.orEmpty().mapIndexed { i, f -> frameLine(i, f, width) }
    val pkg = t.command_line.firstOrNull()?.takeIf { it.isNotBlank() } ?: "unknown"
    val at = parseStamp(t.timestamp)
    return CrashEvent(CrashType.Native, at ?: fallback, pkg, message, trace, CrashSource.ZipEntry(name), timed = at != null)
}

private fun pointerBytes(arch: Architecture): Int = when (arch) {
    Architecture.ARM32, Architecture.X86 -> 4
    else -> 8
}

private fun hex(value: Long, bytes: Int): String = java.lang.Long.toHexString(value).padStart(bytes * 2, '0')

/** As debuggerd's text: `      #00 pc 00000000000b0c7c  /path/lib.so (offset 0x1000) (fn+12) (BuildId: …)`. */
private fun frameLine(index: Int, f: BacktraceFrame, width: Int): String = buildString {
    append("      #").append(index.toString().padStart(2, '0')).append(" pc ").append(hex(f.rel_pc, width))
    append("  ").append(f.file_name)
    if (f.file_map_offset != 0L) append(" (offset 0x").append(java.lang.Long.toHexString(f.file_map_offset)).append(')')
    if (f.function_name.isNotEmpty()) append(" (").append(f.function_name).append('+').append(f.function_offset).append(')')
    if (f.build_id.isNotEmpty()) append(" (BuildId: ").append(f.build_id).append(')')
}
