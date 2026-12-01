package com.programmersbox.scrcpyviewer.capture.protocol

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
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
