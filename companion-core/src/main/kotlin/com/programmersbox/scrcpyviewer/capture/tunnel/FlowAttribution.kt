package com.programmersbox.scrcpyviewer.capture.tunnel

import com.programmersbox.scrcpyviewer.capture.protocol.RelayAck
import com.programmersbox.scrcpyviewer.capture.protocol.UidReason
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress

/** `OsConstants.IPPROTO_TCP` / `IPPROTO_UDP` (fixed by the kernel ABI; repeated so this file runs in JVM tests). */
const val IPPROTO_TCP = 6
const val IPPROTO_UDP = 17

const val UID_RETRY_MS = 50L

private val V4_WILDCARD = InetSocketAddress(InetAddress.getByAddress(ByteArray(4)), 0)
private val V6_WILDCARD = InetSocketAddress(InetAddress.getByAddress(ByteArray(16)), 0)

/**
 * The uid that owns [t], with why. [lookup] is `ConnectivityManager.getConnectionOwnerUid(proto, local, remote)`; a
 * throw counts as -1. TCP looks up src + dst. UDP goes straight to src + wildcard: hev's UDP sessions carry no
 * destination, and the spike found the wildcard form resolves connected and unconnected sockets alike. A miss gets one
 * retry after [UID_RETRY_MS] ([sleep]). Still -1, the flow is kept (only the VPN's apps can enter the tun) and tagged:
 * [UidReason.SystemDns] for TCP to port 53, [UidReason.ShortLived] when [closed] says the app's end is already gone,
 * else [UidReason.Unknown].
 */
fun attribute(
    t: FlowTuple,
    lookup: (proto: Int, local: InetSocketAddress, remote: InetSocketAddress) -> Int,
    sleep: (Long) -> Unit,
    closed: () -> Boolean,
): Pair<Int, UidReason> {
    val proto = if (t.proto == FlowProto.Tcp) IPPROTO_TCP else IPPROTO_UDP
    val remote = when (t.proto) {
        FlowProto.Tcp -> t.dst ?: return -1 to UidReason.Unknown
        FlowProto.Udp -> if (t.src.address is Inet4Address) V4_WILDCARD else V6_WILDCARD
    }
    fun once(): Int = try {
        lookup(proto, t.src, remote)
    } catch (_: RuntimeException) {
        -1
    }
    var uid = once()
    if (uid < 0) {
        sleep(UID_RETRY_MS)
        uid = once()
    }
    return when {
        uid >= 0 -> uid to UidReason.Resolved
        t.proto == FlowProto.Tcp && t.dst?.port == 53 -> -1 to UidReason.SystemDns
        closed() -> -1 to UidReason.ShortLived
        else -> -1 to UidReason.Unknown
    }
}

private val TUN_DNS: InetAddress = InetAddress.getByAddress(byteArrayOf(198.toByte(), 18, 0, 2))

/**
 * TCP 853 to the tunnel's DNS address: netd's Private DNS (DoT) probe. Always refused (SOCKS "connection refused"):
 * if it got through, Android would validate DoT through the tunnel and every later lookup would be encrypted. Refused,
 * Android falls back to port 53, which the desktop records.
 */
fun refusesPrivateDnsProbe(t: FlowTuple): Boolean =
    t.proto == FlowProto.Tcp && t.dst?.port == 853 && t.dst.address == TUN_DNS

/** Block QUIC: a datagram to UDP 443 is dropped at the UDP forward, so apps fall back to TCP/TLS. */
fun dropsDatagram(blockQuic: Boolean, dstPort: Int): Boolean = blockQuic && dstPort == 443

const val SOCKS_SUCCEEDED = 0
const val SOCKS_GENERAL_FAILURE = 1
const val SOCKS_HOST_UNREACHABLE = 4
const val SOCKS_CONNECTION_REFUSED = 5
const val SOCKS_TTL_EXPIRED = 6

/** The SOCKS reply for the desktop's [RelayAck], so hev fails the flow the way the upstream connect failed. */
fun socksReplyFor(ack: RelayAck): Int = when (ack) {
    RelayAck.Ok -> SOCKS_SUCCEEDED
    RelayAck.Refused -> SOCKS_CONNECTION_REFUSED
    RelayAck.Unreachable -> SOCKS_HOST_UNREACHABLE
    RelayAck.Timeout -> SOCKS_TTL_EXPIRED
    RelayAck.Other -> SOCKS_GENERAL_FAILURE
}
