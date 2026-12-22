package com.programmersbox.scrcpyviewer.capture.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** localabstract socket name of the companion's live layout service. The desktop reaches it with `adb forward`. */
const val LAYOUT_SOCKET = "scrcpyvwr_layout"

/** Longest layout line [readLayout] accepts, in bytes: a dump is tens of KB, a busy screen a few hundred. */
const val MAX_LAYOUT_LINE = 2 * 1024 * 1024

/** The shortest gap between two [LayoutMessage.Changed] notices. */
const val LAYOUT_CHANGE_GAP_MS = 100L

/** How long the service waits for a client after a disconnect (or a reboot) before it turns itself off, when asked. */
const val LAYOUT_OFF_DELAY_MS = 10_000L

/**
 * The live layout channel, one JSON object per line like the control channel. The desktop sends [Hello] then [Dump]s;
 * the companion answers each [Dump] with a [DumpResult] or [DumpFailed] of the same id, and sends [Changed] when the
 * screen changes.
 */
@Serializable
sealed interface LayoutMessage {
    /**
     * Both ways. From the desktop, [computer] names it on the phone's Live layout card, and [offOnDisconnect] asks the
     * service to turn itself off [LAYOUT_OFF_DELAY_MS] after this client goes. From the companion, only [appVersion].
     */
    @Serializable @SerialName("Hello")
    data class Hello(val appVersion: String, val computer: String = "", val offOnDisconnect: Boolean = false) : LayoutMessage

    @Serializable @SerialName("Dump")
    data class Dump(val id: Long) : LayoutMessage

    /** [xml] is the document `uiautomator dump` would write (see [uiAutomatorXml]). */
    @Serializable @SerialName("DumpResult")
    data class DumpResult(val id: Long, val xml: String) : LayoutMessage

    @Serializable @SerialName("DumpFailed")
    data class DumpFailed(val id: Long, val reason: String) : LayoutMessage

    /** The screen changed at [at] (the phone's clock, ms). At most one per [LAYOUT_CHANGE_GAP_MS]. */
    @Serializable @SerialName("Changed")
    data class Changed(val at: Long) : LayoutMessage
}

private val json = Json { ignoreUnknownKeys = true }

/** The line [writeLayout] would send for [m], without its newline. */
fun layoutLine(m: LayoutMessage): String = json.encodeToString(LayoutMessage.serializer(), m)

/** Writes one JSON object per line and flushes. */
fun writeLayout(out: OutputStream, m: LayoutMessage) {
    out.write((layoutLine(m) + "\n").toByteArray(Charsets.UTF_8))
    out.flush()
}

/** Reads one line (no read-ahead, so the stream can be shared); null at EOF. Throws past [MAX_LAYOUT_LINE] bytes. */
fun readLayout(input: InputStream): LayoutMessage? {
    val buf = ByteArrayOutputStream()
    while (true) {
        val b = input.read()
        if (b < 0) {
            if (buf.size() == 0) return null
            break
        }
        if (b == '\n'.code) break
        if (buf.size() >= MAX_LAYOUT_LINE) throw IOException("layout line too long")
        buf.write(b)
    }
    return json.decodeFromString(LayoutMessage.serializer(), buf.toString("UTF-8"))
}
