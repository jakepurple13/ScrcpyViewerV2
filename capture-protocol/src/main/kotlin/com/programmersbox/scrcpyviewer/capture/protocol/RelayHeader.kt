package com.programmersbox.scrcpyviewer.capture.protocol

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom

/** Device-side relay port the companion VPN redirects captured TCP connections to. */
const val RELAY_DEVICE_PORT = 8899

/** Desktop-side port the relay traffic is forwarded to (adb reverse). */
const val RELAY_UPSTREAM_PORT = 8898

/** localabstract socket name for the control channel. */
const val CONTROL_SOCKET = "scrcpyvwr_capture_control"

const val HEARTBEAT_MS = 1_000
const val HEARTBEAT_TIMEOUT_MS = 5_000

/** Longest control line [readControl] accepts, in bytes (the socket is reachable by any local app). */
const val MAX_CONTROL_LINE = 64 * 1024

/** Longest relay token [readRelayHeader] accepts, in bytes. */
const val MAX_RELAY_TOKEN = 64

private val MAGIC = byteArrayOf('S'.code.toByte(), 'V'.code.toByte(), 'R'.code.toByte(), '1'.code.toByte())
private const val RELAY_VERSION = 2

/**
 * Per-connection header: magic "SVR1", version byte (2), then big-endian uid, connId, localPort, then the run's
 * [token] (one length byte, then ASCII). [uid] is a watched app's: the companion never relays an unknown (-1) one, and
 * the desktop drops it. Version 1 had no token and is rejected: the
 * desktop's relay port is reachable by every app on the phone, and the token proves a connection came from the
 * companion, which got it in [ControlMessage.Start] over the adb-only control socket.
 */
data class RelayHeader(val uid: Int, val connId: Long, val localPort: Int, val token: String)

fun RelayHeader.write(out: OutputStream) {
    val t = token.toByteArray(Charsets.US_ASCII)
    require(t.size <= MAX_RELAY_TOKEN) { "relay token too long" }
    val d = DataOutputStream(out)
    d.write(MAGIC)
    d.writeByte(RELAY_VERSION)
    d.writeInt(uid)
    d.writeLong(connId)
    d.writeInt(localPort)
    d.writeByte(t.size)
    d.write(t)
    d.flush()
}

/** A relay header of another [version]: the companion and the desktop are of different releases. */
class UnsupportedRelayVersionException(val version: Int) : IOException("unsupported relay version $version")

/** Reads a [RelayHeader]; throws [UnsupportedRelayVersionException] for another version, IOException when malformed. */
fun readRelayHeader(input: InputStream): RelayHeader {
    val d = DataInputStream(input)
    val magic = ByteArray(4)
    d.readFully(magic)
    if (!magic.contentEquals(MAGIC)) throw IOException("bad relay magic")
    val version = d.readUnsignedByte()
    if (version != RELAY_VERSION) throw UnsupportedRelayVersionException(version)
    val uid = d.readInt()
    val connId = d.readLong()
    val localPort = d.readInt()
    val length = d.readUnsignedByte()
    if (length > MAX_RELAY_TOKEN) throw IOException("relay token too long")
    val token = ByteArray(length).also { d.readFully(it) }
    return RelayHeader(uid = uid, connId = connId, localPort = localPort, token = String(token, Charsets.US_ASCII))
}

/** A fresh relay token: 16 random bytes as 32 lowercase hex digits. */
fun newRelayToken(): String {
    val bytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
    return bytes.joinToString("") { "%02x".format(it) }
}

/** True when [got] equals [expected], compared in constant time. An empty [expected] matches nothing. */
fun relayTokenMatches(expected: String, got: String): Boolean =
    expected.isNotEmpty() &&
        MessageDigest.isEqual(expected.toByteArray(Charsets.US_ASCII), got.toByteArray(Charsets.US_ASCII))

private const val RELAY_VERSION_3 = 3

enum class Proto { TCP, UDP }

/** Why the companion attributed a stream to [RelayHeaderV3.uid] (or could not). */
enum class UidReason { Resolved, ShortLived, UnconnectedUdp, SystemDns, Unknown }

/** Where a stream is headed: an [ip], a [name] (domain the app asked for), or both. */
data class Destination(val ip: InetAddress?, val name: String?, val port: Int) {
    init {
        require(ip != null || name != null) { "destination needs an ip or a name" }
        require(port in 0..65535) { "bad port $port" }
    }
}

/**
 * Version 3 header: magic "SVR1", version byte (3), big-endian uid, connId, the run's token (length byte + ASCII),
 * [proto] byte, [reason] byte, [src] (length byte 4 or 16, address, u16 port), then [dst]: a presence byte (0 = none,
 * for UDP streams without a destination), a flags byte (1 = ip, 2 = name), the ip (length byte + 4 or 16 bytes) when
 * flagged, the name (length byte + UTF-8) when flagged, and a u16 port. After reading it the desktop answers with one
 * [RelayAck] byte.
 */
data class RelayHeaderV3(
    val uid: Int,
    val connId: Long,
    val token: String,
    val proto: Proto,
    val src: InetSocketAddress,
    val dst: Destination?,
    val reason: UidReason,
)

/** What [readRelayHandshake] found: the phase-1 proxy header or the full-tunnel one. */
sealed interface RelayHandshake {
    data class V2(val header: RelayHeader) : RelayHandshake
    data class V3(val header: RelayHeaderV3) : RelayHandshake
}

private fun DataOutputStream.writeAddr(a: InetAddress) {
    val b = a.address
    writeByte(b.size)
    write(b)
}

fun RelayHeaderV3.write(out: OutputStream) {
    val t = token.toByteArray(Charsets.US_ASCII)
    require(t.size <= MAX_RELAY_TOKEN) { "relay token too long" }
    val name = dst?.name?.toByteArray(Charsets.UTF_8)
    require(name == null || name.size <= 255) { "destination name too long" }
    val d = DataOutputStream(out)
    d.write(MAGIC)
    d.writeByte(RELAY_VERSION_3)
    d.writeInt(uid)
    d.writeLong(connId)
    d.writeByte(t.size)
    d.write(t)
    d.writeByte(proto.ordinal)
    d.writeByte(reason.ordinal)
    d.writeAddr(src.address)
    d.writeShort(src.port)
    if (dst == null) {
        d.writeByte(0)
    } else {
        d.writeByte(1)
        d.writeByte((if (dst.ip != null) 1 else 0) or (if (name != null) 2 else 0))
        dst.ip?.let { d.writeAddr(it) }
        if (name != null) {
            d.writeByte(name.size)
            d.write(name)
        }
        d.writeShort(dst.port)
    }
    d.flush()
}

private fun DataInputStream.readAddr(): InetAddress {
    val n = readUnsignedByte()
    if (n != 4 && n != 16) throw IOException("bad address length $n")
    return InetAddress.getByAddress(ByteArray(n).also { readFully(it) })
}

private fun readV3Body(d: DataInputStream): RelayHeaderV3 {
    val uid = d.readInt()
    val connId = d.readLong()
    val length = d.readUnsignedByte()
    if (length > MAX_RELAY_TOKEN) throw IOException("relay token too long")
    val token = String(ByteArray(length).also { d.readFully(it) }, Charsets.US_ASCII)
    val proto = Proto.entries.getOrNull(d.readUnsignedByte()) ?: throw IOException("bad relay proto")
    val reason = UidReason.entries.getOrNull(d.readUnsignedByte()) ?: throw IOException("bad relay reason")
    val srcAddr = d.readAddr()
    val src = InetSocketAddress(srcAddr, d.readUnsignedShort())
    val dst = when (d.readUnsignedByte()) {
        0 -> null
        1 -> {
            val flags = d.readUnsignedByte()
            if (flags == 0 || flags and 3.inv() != 0) throw IOException("bad destination flags")
            val ip = if (flags and 1 != 0) d.readAddr() else null
            val name = if (flags and 2 != 0) {
                String(ByteArray(d.readUnsignedByte()).also { d.readFully(it) }, Charsets.UTF_8)
            } else null
            Destination(ip, name, d.readUnsignedShort())
        }
        else -> throw IOException("bad destination marker")
    }
    return RelayHeaderV3(uid, connId, token, proto, src, dst, reason)
}

/**
 * Reads a v2 or v3 header. Version 1 and anything else throws [UnsupportedRelayVersionException]; a malformed or
 * truncated header throws IOException.
 */
fun readRelayHandshake(input: InputStream): RelayHandshake {
    val d = DataInputStream(input)
    val magic = ByteArray(4)
    d.readFully(magic)
    if (!magic.contentEquals(MAGIC)) throw IOException("bad relay magic")
    return when (val version = d.readUnsignedByte()) {
        RELAY_VERSION -> {
            val uid = d.readInt()
            val connId = d.readLong()
            val localPort = d.readInt()
            val length = d.readUnsignedByte()
            if (length > MAX_RELAY_TOKEN) throw IOException("relay token too long")
            val token = String(ByteArray(length).also { d.readFully(it) }, Charsets.US_ASCII)
            RelayHandshake.V2(RelayHeader(uid, connId, localPort, token))
        }
        RELAY_VERSION_3 -> RelayHandshake.V3(readV3Body(d))
        else -> throw UnsupportedRelayVersionException(version)
    }
}

/** The desktop's one-byte answer to a v3 header. [Ok] means the upstream connection is up; the rest are failures. */
enum class RelayAck(val code: Int) {
    Ok(0), Refused(1), Unreachable(2), Timeout(3), Other(4);

    companion object {
        fun fromCode(code: Int): RelayAck = entries.firstOrNull { it.code == code } ?: Other
    }
}

fun writeRelayAck(out: OutputStream, ack: RelayAck) {
    out.write(ack.code)
    out.flush()
}

/** Reads one ack byte; an unknown non-zero code is [RelayAck.Other]. Throws [EOFException] at end of stream. */
fun readRelayAck(input: InputStream): RelayAck {
    val b = input.read()
    if (b < 0) throw EOFException("relay ack missing")
    return RelayAck.fromCode(b)
}
