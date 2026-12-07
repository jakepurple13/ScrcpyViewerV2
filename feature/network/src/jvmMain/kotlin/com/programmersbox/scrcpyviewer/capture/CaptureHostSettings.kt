package com.programmersbox.scrcpyviewer.capture

import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface

/** One network interface of this computer, reduced to what the IPv6 check reads. */
class HostInterface(val up: Boolean, val loopback: Boolean, val addresses: List<InetAddress>)

/**
 * Whether this computer has a global IPv6 route: any address on an up, non-loopback interface that is IPv6 and not
 * loopback, link-local, site-local or unique-local (fc00::/7). When it does the phone's IPv6 flows can reach origins
 * from here, so the companion keeps IPv6 in the tunnel.
 */
fun hasGlobalIpv6(interfaces: List<HostInterface>): Boolean = interfaces.any { i ->
    i.up && !i.loopback && i.addresses.any { a ->
        a is Inet6Address && !a.isLoopbackAddress && !a.isLinkLocalAddress && !a.isSiteLocalAddress && !a.isAnyLocalAddress &&
            !a.isMulticastAddress && (a.address[0].toInt() and 0xFE) != 0xFC
    }
}

/** Reads this computer's interfaces; an unreadable one counts as no IPv6. */
fun detectGlobalIpv6(): Boolean = runCatching {
    val all = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().mapNotNull { n ->
        runCatching { HostInterface(n.isUp, n.isLoopback, n.inetAddresses.toList()) }.getOrNull()
    }
    hasGlobalIpv6(all)
}.getOrDefault(false)

/** "Let emulator apps reach this computer" only ever applies to `emulator-*` serials. */
fun emulatorHostAccessFor(serial: String, setting: Boolean): Boolean = setting && serial.startsWith("emulator-")
