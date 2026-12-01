package com.programmersbox.scrcpyviewer.bugreport.sections

enum class FrameKind { Own, Lock, Other }

/**
 * One part of a crash trace. [header] is the exception class (crash), the signal line (native) or empty (ANR, whose
 * [label] is already the thread line): the renderer skips an empty header. [message] is what follows the first ": "
 * of an exception line, the ANR subject for an ANR, else null.
 */
data class TraceBlock(val label: String, val header: String, val message: String?, val frames: List<String>)

sealed interface FramePiece {
    data class Line(val text: String, val kind: FrameKind) : FramePiece

    /** A run of three or more framework frames, collapsed. [id] counts up from 0 within one block. */
    data class Fold(val id: Int, val lines: List<String>) : FramePiece
}

private val signalLine = Regex("""^signal \d+ \(.*""")

/** Splits [e]'s trace into blocks. An ANR block has an empty header and the ANR subject as its message. Frames come back trimmed (logcat traces are tab-indented). */
fun traceBlocks(e: CrashEvent): List<TraceBlock> {
    val lines = e.trace.map { it.trim() }.filter { it.isNotEmpty() }
    return when (e.type) {
        CrashType.Crash -> crashBlocks(e, lines)
        CrashType.Anr -> {
            val thread = lines.firstOrNull()?.takeIf { it.startsWith("\"") }
            // The thread line's "| group=… sysTid=…" / "| state=…" details aren't frames.
            val frames = (if (thread != null) lines.drop(1) else lines).filterNot { it.startsWith("| ") }
            listOf(TraceBlock(thread ?: "Main thread", "", e.message, frames))
        }
        CrashType.Native -> {
            // Tombstone traces hold only the backtrace; the signal line then lives in the event message.
            val signal = lines.firstOrNull { signalLine.matches(it) } ?: e.message
            listOf(TraceBlock("Signal", signal, null, lines.filter { it != signal }))
        }
    }
}

private fun isFrameLine(line: String) =
    line.startsWith("at ") || line.startsWith("...") || line.startsWith("- ") || line.startsWith("Suppressed:")

private fun crashBlocks(e: CrashEvent, all: List<String>): List<TraceBlock> {
    val lines = all.filterNot { it.startsWith("Process:") }
    class Open(val label: String, val header: String, var message: String?, val frames: MutableList<String> = mutableListOf())

    val done = mutableListOf<Open>()
    var cur: Open? = null

    fun start(label: String, text: String) {
        cur?.let(done::add)
        val (header, message) = splitException(text)
        cur = Open(label, header, message)
    }
    for (line in lines) {
        val c = cur
        when {
            line.startsWith("Caused by:") -> start("Caused by", line.removePrefix("Caused by:").trim())
            isFrameLine(line) -> {
                if (c == null) start("Exception", e.message)
                cur!!.frames += line
            }
            c == null -> start("Exception", line)
            c.frames.isEmpty() -> c.message = if (c.message == null) line else c.message + "\n" + line
            else -> c.frames += line
        }
    }
    if (cur == null) start("Exception", e.message)
    cur?.let(done::add)
    return done.map { TraceBlock(it.label, it.header, it.message, it.frames) }
}

private fun splitException(text: String): Pair<String, String?> {
    val i = text.indexOf(": ")
    return if (i < 0) text to null else text.substring(0, i) to text.substring(i + 2)
}

fun frameKind(line: String, e: CrashEvent): FrameKind {
    val t = line.trim()
    return when {
        t.startsWith("- waiting to lock") || t.startsWith("- locked") -> FrameKind.Lock
        // Installed apps live under /data/app/.../<pkg>-<hash>/, so accept a dash after the package too.
        e.type == CrashType.Native && e.pkg.isNotEmpty() && ("/${e.pkg}/" in t || "/${e.pkg}-" in t) -> FrameKind.Own
        isOwnLine(line, e.pkg) -> FrameKind.Own
        else -> FrameKind.Other
    }
}

/** Collapses each run of three or more [FrameKind.Other] frames into one [FramePiece.Fold]. */
fun foldFrames(frames: List<String>, e: CrashEvent): List<FramePiece> {
    val out = mutableListOf<FramePiece>()
    var nextId = 0
    var i = 0
    while (i < frames.size) {
        if (frameKind(frames[i], e) != FrameKind.Other) {
            out += FramePiece.Line(frames[i], frameKind(frames[i], e))
            i++
            continue
        }
        var j = i
        while (j < frames.size && frameKind(frames[j], e) == FrameKind.Other) j++
        if (j - i >= 3) out += FramePiece.Fold(nextId++, frames.subList(i, j).toList())
        else for (k in i until j) out += FramePiece.Line(frames[k], FrameKind.Other)
        i = j
    }
    return out
}
