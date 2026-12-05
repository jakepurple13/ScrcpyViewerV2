package com.programmersbox.scrcpyviewer.remote

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Bumped only for changes an older peer can't cope with; new message types don't need it (they are skipped). */
const val REMOTE_PROTOCOL_VERSION = 1

/** Longest control line accepted, in bytes. */
const val MAX_REMOTE_CONTROL_LINE = 64 * 1024

/** [Unknown] stands for a kind a newer peer sent that this version doesn't know. */
@Serializable(with = DeviceKindSerializer::class)
enum class DeviceKind { Phone, Tablet, Watch, Computer, Unknown }

/** [Unknown] stands for an edition a newer peer sent that this version doesn't know. */
@Serializable(with = EditionSerializer::class)
enum class Edition { Phone, Wear, Desktop, Unknown }

/** Decodes a name this version doesn't know as [fallback], so a newer peer's enum value can't break the link. */
internal open class LenientEnumSerializer<E : Enum<E>>(
    name: String,
    private val values: () -> List<E>,
    private val fallback: E,
) : KSerializer<E> {
    override val descriptor = PrimitiveSerialDescriptor(name, PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: E) = encoder.encodeString(value.name)
    override fun deserialize(decoder: Decoder): E {
        val name = decoder.decodeString()
        return values().firstOrNull { it.name == name } ?: fallback
    }
}

internal object DeviceKindSerializer :
    LenientEnumSerializer<DeviceKind>("com.programmersbox.scrcpyviewer.remote.DeviceKind", { DeviceKind.entries }, DeviceKind.Unknown)

internal object EditionSerializer :
    LenientEnumSerializer<Edition>("com.programmersbox.scrcpyviewer.remote.Edition", { Edition.entries }, Edition.Unknown)

/** Control messages on stream 0 of a link: one JSON object per line, discriminated by `type`. */
@Serializable
sealed interface RemoteControl {
    /** First message from each side. [serial] is the device's hardware serial; null from a computer. */
    @Serializable @SerialName("Hello")
    data class Hello(
        val version: Int,
        val kind: DeviceKind,
        val edition: Edition,
        val name: String,
        val serial: String? = null,
        /**
         * Whether adbd listens on 5555 (legacy network mode). A device linked by code may not be in it yet; a companion
         * from before this field reads as true.
         */
        val adbReady: Boolean = true,
    ) : RemoteControl

    /** Heartbeat; [at] is the sender's clock in ms. */
    @Serializable @SerialName("Ping")
    data class Ping(val at: Long) : RemoteControl

    /** The device owner (or the computer) ended the session. */
    @Serializable @SerialName("EndSession")
    data class EndSession(val reason: String) : RemoteControl

    /** Device to computer: which network it's on, and since when (ms). */
    @Serializable @SerialName("SessionInfo")
    data class SessionInfo(val network: String, val since: Long) : RemoteControl

    /** Device to computer: another linked computer has the session. */
    @Serializable @SerialName("Busy")
    data class Busy(val computerName: String) : RemoteControl

    /** Device to computer: remote access was turned off on the device. */
    @Serializable @SerialName("Disable")
    data object Disable : RemoteControl

    /** Either side: this link is removed; forget the other side. */
    @Serializable @SerialName("Forget")
    data object Forget : RemoteControl

    /** Computer to device: dial through these relays from now on. Empty [urls] means the public relay. */
    @Serializable @SerialName("SetRelay")
    data class SetRelay(val urls: List<String>) : RemoteControl

    /** What [readRemoteControl] returns for a type this version doesn't know. Never sent. */
    @Serializable @SerialName("Unknown")
    data class Unknown(val type: String) : RemoteControl
}

private val json = Json { ignoreUnknownKeys = true }

private val knownTypes: Set<String> by lazy {
    val sealed = RemoteControl.serializer().descriptor
    // A sealed descriptor's second element lists every subclass by serial name.
    val subclasses = sealed.getElementDescriptor(1)
    (0 until subclasses.elementsCount).map(subclasses::getElementName).toSet() - "Unknown"
}

fun writeRemoteControl(out: OutputStream, m: RemoteControl) {
    require(m !is RemoteControl.Unknown) { "Unknown is never sent" }
    writeJsonLine(out, json.encodeToString(RemoteControl.serializer(), m))
}

/** Reads one message; null at EOF. Throws [IOException] for a line over [MAX_REMOTE_CONTROL_LINE] or bad JSON. */
fun readRemoteControl(input: InputStream): RemoteControl? = readRemoteControl(input, knownTypes)

/** [known] lets tests play an older peer that lacks newer types. */
internal fun readRemoteControl(input: InputStream, known: Set<String>): RemoteControl? {
    val line = readJsonLine(input) ?: return null
    return try {
        val obj: JsonObject = json.parseToJsonElement(line).jsonObject
        val type = (obj["type"] as? JsonPrimitive)?.content ?: throw IOException("control message without type")
        if (type !in known) RemoteControl.Unknown(type)
        else json.decodeFromJsonElement(RemoteControl.serializer(), obj)
    } catch (e: SerializationException) {
        throw IOException("bad control message: ${e.message}", e)
    } catch (e: IllegalArgumentException) {
        throw IOException("bad control message: ${e.message}", e)
    }
}

/** Writes [line] plus `\n` and flushes. */
internal fun writeJsonLine(out: OutputStream, line: String) {
    out.write((line + "\n").toByteArray(Charsets.UTF_8))
    out.flush()
}

/** Reads one line byte by byte (no read-ahead, so the stream can be shared); null at EOF. */
internal fun readJsonLine(input: InputStream): String? {
    val buf = ByteArrayOutputStream()
    while (true) {
        val b = input.read()
        if (b < 0) {
            if (buf.size() == 0) return null
            break
        }
        if (b == '\n'.code) break
        if (buf.size() >= MAX_REMOTE_CONTROL_LINE) throw IOException("control line too long")
        buf.write(b)
    }
    // Not buf.toString(Charset): that is Java 10 API, missing on Android before API 33 (the companion runs this).
    return String(buf.toByteArray(), Charsets.UTF_8)
}
