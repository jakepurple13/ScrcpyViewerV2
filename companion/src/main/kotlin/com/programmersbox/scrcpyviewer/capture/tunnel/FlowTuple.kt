package com.programmersbox.scrcpyviewer.capture.tunnel

import java.net.InetAddress
import java.net.InetSocketAddress

enum class FlowProto { Tcp, Udp }

/**
 * One flow as the patched hev-socks5-tunnel saw it in the tun: the app's end ([src]) and where it was going ([dst]).
 * [dst] is null for UDP: hev opens one session per app source endpoint, which may send to many destinations, so the
 * per-datagram destinations only appear in the UDP-in-TCP frames.
 */
data class FlowTuple(val proto: FlowProto, val src: InetSocketAddress, val dst: InetSocketAddress?)

/**
 * Parses the SOCKS5 username the hev patch sends (`patches/0001-src-dst-username.patch`):
 * `"<proto>|<srcIp>|<srcPort>|<dstIp>|<dstPort>"`, proto `tcp` or `udp`, addresses as lwIP prints them (IPv6 upper
 * case without brackets; brackets are accepted too). A wildcard UDP destination (`0.0.0.0:0` or `:::0`) becomes a
 * null [FlowTuple.dst]. Returns null for anything else, including host names: nothing here is ever looked up.
 */
fun parseFlowUsername(s: String): FlowTuple? {
    val parts = s.split('|')
    if (parts.size != 5) return null
    val proto = when (parts[0]) {
        "tcp" -> FlowProto.Tcp
        "udp" -> FlowProto.Udp
        else -> return null
    }
    val src = endpoint(parts[1], parts[2]) ?: return null
    val dst = endpoint(parts[3], parts[4]) ?: return null
    val wildcard = dst.port == 0 && dst.address.isAnyLocalAddress
    return when {
        !wildcard -> FlowTuple(proto, src, dst)
        proto == FlowProto.Udp -> FlowTuple(proto, src, null)
        else -> null
    }
}

private fun endpoint(ip: String, port: String): InetSocketAddress? {
    val p = port.takeIf { it.isNotEmpty() && it.length <= 5 && it.all(Char::isDigit) }?.toInt() ?: return null
    if (p > 65535) return null
    val address = ipLiteral(ip) ?: return null
    return InetSocketAddress(address, p)
}

private val IPV4 = Regex("""(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)(\.(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)){3}""")
private val IPV6_CHARS = Regex("""[0-9A-Fa-f:.]+""")

/** [s] as an address when it is an IPv4 or IPv6 literal (IPv6 optionally in brackets), else null. Never resolves. */
private fun ipLiteral(s: String): InetAddress? {
    val v6 = if (s.startsWith('[') || s.endsWith(']')) {
        if (!(s.startsWith('[') && s.endsWith(']'))) return null
        s.substring(1, s.length - 1)
    } else {
        s
    }
    val literal = when {
        ':' in v6 && v6.matches(IPV6_CHARS) -> v6
        v6 == s && IPV4.matches(s) -> s
        else -> return null
    }
    // A literal checked above is parsed, not looked up; a bad IPv6 shape throws instead of resolving.
    return runCatching { InetAddress.getByName(literal) }.getOrNull()
}
