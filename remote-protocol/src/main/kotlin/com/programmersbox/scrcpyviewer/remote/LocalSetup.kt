package com.programmersbox.scrcpyviewer.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** The companion's setup socket, reached with `adb forward tcp:0 localabstract:scrcpyvwr_remote_setup`. */
const val REMOTE_SETUP_SOCKET = "scrcpyvwr_remote_setup"

/**
 * Setup over the cable (spec 5.3): one request line, one answer line per connection. Only adb (shell) or root may
 * connect, so a request here is as trusted as the USB cable. Both ends ship together, so an unknown type is an error.
 */
@Serializable
sealed interface LocalSetup {
    /** Desktop to device: link this computer and turn remote access on. */
    @Serializable @SerialName("UsbLink")
    data class UsbLink(val desktop: RemoteControl.Hello, val desktopId: PeerId) : LocalSetup

    /** Device to desktop: linked; [deviceId] is the id to dial from now on. */
    @Serializable @SerialName("UsbLinked")
    data class UsbLinked(val device: RemoteControl.Hello, val deviceId: PeerId) : LocalSetup

    @Serializable @SerialName("Status")
    data object Status : LocalSetup

    @Serializable @SerialName("StatusReply")
    data class StatusReply(val enabled: Boolean, val deviceId: PeerId, val linked: List<PeerId>) : LocalSetup

    /** Turn remote access off; linked computers stay. */
    @Serializable @SerialName("Disable")
    data object Disable : LocalSetup

    /** Drop [desktopId] from the linked computers. */
    @Serializable @SerialName("Forget")
    data class Forget(val desktopId: PeerId) : LocalSetup

    @Serializable @SerialName("Done")
    data class Done(val ok: Boolean, val message: String = "") : LocalSetup
}

private val setupJson = Json { ignoreUnknownKeys = true }

fun writeLocalSetup(out: OutputStream, m: LocalSetup) =
    writeJsonLine(out, setupJson.encodeToString(LocalSetup.serializer(), m))

/** Null at EOF; [IOException] for an overlong line or a message that doesn't parse. */
fun readLocalSetup(input: InputStream): LocalSetup? {
    val line = readJsonLine(input) ?: return null
    return try {
        setupJson.decodeFromString(LocalSetup.serializer(), line)
    } catch (e: SerializationException) {
        throw IOException("bad setup message: ${e.message}", e)
    } catch (e: IllegalArgumentException) {
        throw IOException("bad setup message: ${e.message}", e)
    }
}
