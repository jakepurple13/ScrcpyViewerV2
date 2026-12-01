package com.programmersbox.scrcpyviewer.capture.tunnel

import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode

/**
 * The tunnel's DNS server. It sits inside the tun subnet (198.18.0.0/15, benchmark space) but is not the tun's own
 * address, so the resolver's queries are routed into the tun like any other flow and reach the desktop as port 53.
 */
const val TUN_DNS_IPV4 = "198.18.0.2"

const val TUN_MTU = 1500

data class VpnRoute(val address: String, val prefix: Int)

/**
 * How to build the full-tunnel VPN: [addresses] and [routes] for the tun, [dnsServers], and which apps it covers.
 * Exactly one of [allowed] (Picked mode) and [disallowed] (All mode) is non-empty.
 */
data class VpnPlan(
    val addresses: List<VpnRoute>,
    val routes: List<VpnRoute>,
    val dnsServers: List<String>,
    val allowed: List<String>,
    val disallowed: List<String>,
    val mtu: Int,
)

/**
 * The VPN for [mode]. Picked: `addAllowedApplication` for each of [packages] except the companion ([self]); never an
 * empty list, since a VPN with no allowed app covers every app (throws IllegalArgumentException instead). All: only
 * [self] disallowed, so its relay sockets bypass the tun. IPv4 is always routed; IPv6 only with [ipv6Upstream]: with no
 * IPv6 address or route Android blocks the family, so apps fail fast and fall back to IPv4 instead of seeing a
 * connect that succeeds (lwIP accepts first) and then ends.
 */
fun vpnPlan(mode: CaptureMode, packages: List<String>, self: String, ipv6Upstream: Boolean): VpnPlan {
    val allowed = when (mode) {
        CaptureMode.Picked -> packages.filter { it != self }.distinct().also {
            require(it.isNotEmpty()) { "Picked mode needs at least one app besides the companion" }
        }
        CaptureMode.All -> emptyList()
    }
    val disallowed = if (mode == CaptureMode.All) listOf(self) else emptyList()
    val addresses = buildList {
        add(VpnRoute(HevTunnel.TUN_IPV4, 32))
        if (ipv6Upstream) add(VpnRoute(HevTunnel.TUN_IPV6, 128))
    }
    val routes = buildList {
        add(VpnRoute("0.0.0.0", 0))
        if (ipv6Upstream) add(VpnRoute("::", 0))
    }
    return VpnPlan(addresses, routes, listOf(TUN_DNS_IPV4), allowed, disallowed, TUN_MTU)
}

/**
 * [ControlMessage.Status.privateDns][com.programmersbox.scrcpyviewer.capture.protocol.ControlMessage.Status.privateDns]
 * from the underlying network's LinkProperties: "off", "automatic", or "strict:<host>".
 */
fun privateDnsLabel(active: Boolean, serverName: String?): String = when {
    !active -> "off"
    serverName.isNullOrEmpty() -> "automatic"
    else -> "strict:$serverName"
}
