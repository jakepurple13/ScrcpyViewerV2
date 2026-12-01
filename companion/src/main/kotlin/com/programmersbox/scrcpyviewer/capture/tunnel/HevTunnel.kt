package com.programmersbox.scrcpyviewer.capture.tunnel

/**
 * The vendored hev-socks5-tunnel (`companion/src/main/cpp`, `libhevtunnel.so`). It reads the VPN's tun fd, turns
 * each TCP flow and each UDP source endpoint into a SOCKS5 connection to `127.0.0.1:<socksPort>` (UDP as UDP-in-TCP),
 * and sends the flow's tuple as the SOCKS5 username (see [parseFlowUsername]).
 *
 * One tunnel per process. [start] returns at once and hev runs on its own native thread; [stop] blocks until that
 * thread has ended. The tun fd stays the caller's: close it only after [stop].
 */
object HevTunnel : HevControl {
    /** The tun's own addresses, as the VPN must configure them (`VpnService.Builder.addAddress`). */
    const val TUN_IPV4 = "198.18.0.1"
    const val TUN_IPV6 = "fd00:5c::1"

    // The library is built for arm64-v8a and x86_64 only; a 32-bit device installs the companion without it.
    private val loadError: Throwable? = runCatching { System.loadLibrary("hevtunnel") }.exceptionOrNull()

    /** False where the library is missing (32-bit ABIs): the full tunnel cannot run on this device. */
    val available: Boolean get() = loadError == null

    /**
     * Starts hev on [tunFd], authenticating to the SOCKS server with [password]. Throws [IllegalStateException] when
     * it is unavailable, running, or fails to start.
     */
    override fun start(tunFd: Int, socksPort: Int, mtu: Int, password: String) {
        val config = hevConfig(socksPort, mtu, password)
        check(available) { "hev-socks5-tunnel is not available on this device: $loadError" }
        check(nativeStart(config, tunFd)) { "hev-socks5-tunnel is already running or failed to start" }
    }

    /** Stops hev and waits for it to end. Does nothing when it is not running. */
    override fun stop() {
        if (available) nativeStop()
    }

    /** True from [start] until [stop], or until hev ends on its own (a bad config or a tun error). */
    override val running: Boolean get() = available && nativeIsRunning()

    /** Packets and bytes hev has moved since it started: tx packets, tx bytes, rx packets, rx bytes. */
    fun stats(): LongArray = (if (available) nativeStats() else null) ?: LongArray(4)

    @JvmStatic private external fun nativeStart(config: String, tunFd: Int): Boolean
    @JvmStatic private external fun nativeStop()
    @JvmStatic private external fun nativeIsRunning(): Boolean
    @JvmStatic private external fun nativeStats(): LongArray?
}

/**
 * The most flows the tunnel carries at once: hev's `max-session-count` and the [SocksServer]'s bound (which also
 * counts connections still in the handshake). Each flow costs two threads in the companion.
 */
const val MAX_TUNNEL_FLOWS = 768

/**
 * hev's YAML config: the tun at [mtu] with [HevTunnel.TUN_IPV4]/[HevTunnel.TUN_IPV6], SOCKS5 on `127.0.0.1:[socksPort]`
 * with UDP carried in TCP (`adb reverse` forwards only TCP), at most [MAX_TUNNEL_FLOWS] sessions. mapdns is off: DNS
 * goes through as port 53 traffic, so the desktop records it. The username here is a placeholder; the patch replaces
 * it with each flow's tuple. The [password] is kept: the SOCKS server checks it, since any app on the phone can reach
 * its loopback port.
 */
internal fun hevConfig(socksPort: Int, mtu: Int, password: String = "x"): String {
    require(socksPort in 1..65535) { "socksPort $socksPort" }
    require(mtu in 576..65535) { "mtu $mtu" }
    require(password.isNotEmpty() && password.length <= 255 && password.all { it.isLetterOrDigit() && it.code < 128 }) {
        "password must be 1-255 ASCII letters or digits"
    }
    return """
        |tunnel:
        |  mtu: $mtu
        |  ipv4: ${HevTunnel.TUN_IPV4}
        |  ipv6: '${HevTunnel.TUN_IPV6}'
        |socks5:
        |  port: $socksPort
        |  address: 127.0.0.1
        |  udp: 'tcp'
        |  username: 'x'
        |  password: '$password'
        |misc:
        |  log-level: warn
        |  max-session-count: $MAX_TUNNEL_FLOWS
        |
    """.trimMargin()
}
