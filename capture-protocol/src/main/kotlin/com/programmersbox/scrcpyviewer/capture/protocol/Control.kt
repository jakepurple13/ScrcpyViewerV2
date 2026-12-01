package com.programmersbox.scrcpyviewer.capture.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

@Serializable
sealed interface ControlMessage {
    @Serializable @SerialName("Hello")
    data class Hello(val appVersion: String) : ControlMessage

    /**
     * Starts watching [packages]. [token] is the run's relay secret: the companion puts it in every [RelayHeader], and
     * the desktop drops relayed connections without it, so other apps on the phone can't use the desktop's relay port.
     */
    @Serializable @SerialName("Start")
    data class Start(
        val packages: List<String>,
        val computerName: String,
        val token: String = "",
        val mode: CaptureMode = CaptureMode.Picked,
        val blockQuic: Boolean = true,
        val ipv6Upstream: Boolean = false,
        /**
         * Increases with every Start, and across runs (the desktop seeds it from the clock); the companion echoes the
         * last applied one in [Status.seq] and forgets it when a new run's [Hello] arrives.
         */
        val seq: Long? = null,
    ) : ControlMessage

    @Serializable @SerialName("Update")
    data class Update(val packages: List<String>) : ControlMessage

    @Serializable @SerialName("Stop")
    data object Stop : ControlMessage

    @Serializable @SerialName("Heartbeat")
    data class Heartbeat(val at: Long) : ControlMessage

    @Serializable @SerialName("Status")
    data class Status(
        val state: String,
        val packages: List<String>,
        val counts: Map<String, Int>,
        /** "off" | "automatic" | "strict:<host>"; null when unknown. */
        val privateDns: String? = null,
        /** False on devices without a supported ABI for the tunnel. */
        val tunnelAvailable: Boolean = true,
        /**
         * The mode the phone's VPN is set up for while Watching (sent once a Start's VPN is up); null when not watching
         * or from an older companion.
         */
        val mode: CaptureMode? = null,
        /** Why an Error happened, when the companion knows: one of [StatusReason]; null otherwise or from an older one. */
        val reason: String? = null,
        /**
         * The [Start.seq] of the last Start the companion applied: [mode] is that Start's. Null from an older
         * companion, or when the Start had none.
         */
        val seq: Long? = null,
    ) : ControlMessage

    @Serializable @SerialName("StoppedOnPhone")
    data object StoppedOnPhone : ControlMessage
}

/** Known values of [ControlMessage.Status.reason]. A desktop treats any other value as no reason. */
object StatusReason {
    /** hev-socks5-tunnel did not start within its bound; the companion closed its VPN. */
    const val TUNNEL_START_TIMEOUT = "TunnelStartTimeout"

    /**
     * hev-socks5-tunnel did not stop within its bound; the companion closed its VPN and, while hev stays stuck, ends
     * its own process so the phone gets its network back.
     */
    const val TUNNEL_STOP_TIMEOUT = "TunnelStopTimeout"
}

/** Which apps the companion captures: only the picked packages, or every app. */
@Serializable
enum class CaptureMode { Picked, All }

// Default discriminator key is "type"; encodeToString emits it first.
private val json = Json { ignoreUnknownKeys = true }

/** Writes one JSON object per line and flushes. */
fun writeControl(out: OutputStream, m: ControlMessage) {
    out.write((json.encodeToString(ControlMessage.serializer(), m) + "\n").toByteArray(Charsets.UTF_8))
    out.flush()
}

/** Reads one line (byte-wise, no read-ahead so streams can be shared); null at EOF. */
fun readControl(input: InputStream): ControlMessage? {
    val buf = java.io.ByteArrayOutputStream()
    while (true) {
        val b = input.read()
        if (b < 0) {
            if (buf.size() == 0) return null
            break
        }
        if (b == '\n'.code) break
        if (buf.size() >= MAX_CONTROL_LINE) throw IOException("control line too long")
        buf.write(b)
    }
    return json.decodeFromString(ControlMessage.serializer(), buf.toString("UTF-8"))
}
