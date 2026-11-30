package com.programmersbox.scrcpyviewer.capture.protocol

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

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

private val MAGIC = byteArrayOf('S'.code.toByte(), 'V'.code.toByte(), 'R'.code.toByte(), '1'.code.toByte())
private const val RELAY_VERSION = 1

/** Per-connection header: magic "SVR1", version byte (1), then big-endian uid, connId, localPort. [uid] may be -1 (unknown). */
data class RelayHeader(val uid: Int, val connId: Long, val localPort: Int)

fun RelayHeader.write(out: OutputStream) {
    val d = DataOutputStream(out)
    d.write(MAGIC)
    d.writeByte(RELAY_VERSION)
    d.writeInt(uid)
    d.writeLong(connId)
    d.writeInt(localPort)
    d.flush()
}

fun readRelayHeader(input: InputStream): RelayHeader {
    val d = DataInputStream(input)
    val magic = ByteArray(4)
    d.readFully(magic)
    if (!magic.contentEquals(MAGIC)) throw IOException("bad relay magic")
    val version = d.readUnsignedByte()
    if (version != RELAY_VERSION) throw IOException("unsupported relay version $version")
    return RelayHeader(uid = d.readInt(), connId = d.readLong(), localPort = d.readInt())
}
