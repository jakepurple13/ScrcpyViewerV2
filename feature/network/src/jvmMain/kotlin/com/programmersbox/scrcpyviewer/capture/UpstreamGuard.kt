package com.programmersbox.scrcpyviewer.capture

import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.NetworkInterface

/** The error an exchange gets when its origin resolves to this computer. */
const val BLOCKED_THIS_COMPUTER = "Blocked: points at this computer"

/** Thrown by the proxy instead of connecting to an origin the [UpstreamPolicy] refuses. */
class UpstreamBlockedException : IOException(BLOCKED_THIS_COMPUTER)

/**
 * Which origin addresses the capture proxy refuses to connect to. The proxy resolves an origin's name once, refuses
 * it when any of its addresses is blocked, and connects to the address it checked, so a second lookup can't swap in
 * another one (DNS rebinding).
 */
fun interface UpstreamPolicy {
    fun blocks(address: InetAddress): Boolean

    companion object {
        /**
         * The default: nothing on this computer. Loopback, any-local, link-local and this computer's own interface
         * addresses are refused, so an app on the phone (or a page in a watched browser) can't reach the adb server,
         * dev servers, databases or anything else listening here. Other LAN addresses stay allowed: the phone reaches
         * the LAN directly anyway.
         */
        val ThisComputer: UpstreamPolicy = object : UpstreamPolicy {
            @Volatile
            private var own: Set<InetAddress> = emptySet()

            @Volatile
            private var readAt = 0L

            override fun blocks(address: InetAddress): Boolean = pointsAtThisComputer(address, ownAddresses())

            private fun ownAddresses(): Set<InetAddress> {
                val now = System.nanoTime()
                if (readAt == 0L || now - readAt > OWN_ADDRESSES_TTL_NANOS) {
                    own = try {
                        NetworkInterface.networkInterfaces().flatMap { it.inetAddresses() }.toList()
                            .mapTo(HashSet()) { plain(it) }
                    } catch (_: Exception) {
                        own
                    }
                    readAt = now
                }
                return own
            }
        }

        /** Allows everything; for tests whose origins listen on loopback. */
        val AllowAll: UpstreamPolicy = UpstreamPolicy { false }

        private const val OWN_ADDRESSES_TTL_NANOS = 30_000_000_000L
    }
}

/**
 * True when [address] reaches this computer: loopback (127/8, ::1), any-local or "this network" (0/8, ::),
 * link-local (169.254/16, fe80::/10), or one of [own]. IPv4 in IPv6 (mapped, compatible, and the NAT64 well-known
 * prefix 64:ff9b::/96) is judged by its IPv4 address.
 */
internal fun pointsAtThisComputer(address: InetAddress, own: Set<InetAddress>): Boolean {
    val a = plain(address)
    if (a.isLoopbackAddress || a.isAnyLocalAddress || a.isLinkLocalAddress) return true
    if (a is Inet4Address && a.address[0].toInt() == 0) return true
    return a in own
}

/** [address] without an IPv6 scope, and as IPv4 when it embeds an IPv4 address. */
private fun plain(address: InetAddress): InetAddress {
    if (address !is Inet6Address) return address
    val b = address.address
    val embedsV4 = (0 until 10).all { b[it].toInt() == 0 } && (
        (b[10].toInt() == -1 && b[11].toInt() == -1) || // ::ffff:a.b.c.d
            (b[10].toInt() == 0 && b[11].toInt() == 0 && !address.isLoopbackAddress && !address.isAnyLocalAddress) // ::a.b.c.d
        )
    val nat64 = b[0].toInt() == 0 && b[1].toInt() == 0x64 && b[2].toInt() == -1 && b[3].toInt() == -101 &&
        (4 until 12).all { b[it].toInt() == 0 }
    if (embedsV4 || nat64) return InetAddress.getByAddress(b.copyOfRange(12, 16))
    return InetAddress.getByAddress(b) // drops the scope id, so fe80::1%en0 equals fe80::1
}
