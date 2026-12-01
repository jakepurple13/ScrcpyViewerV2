package com.programmersbox.scrcpyviewer.capture.tunnel

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class HevConfigTest {
    @Test
    fun `config points hev at the loopback SOCKS server with UDP in TCP`() {
        assertEquals(
            """
            |tunnel:
            |  mtu: 1500
            |  ipv4: 198.18.0.1
            |  ipv6: 'fd00:5c::1'
            |socks5:
            |  port: 1080
            |  address: 127.0.0.1
            |  udp: 'tcp'
            |  username: 'x'
            |  password: 'secret'
            |misc:
            |  log-level: warn
            |  max-session-count: 768
            |
            """.trimMargin(),
            hevConfig(socksPort = 1080, mtu = 1500, password = "secret"),
        )
    }

    @Test
    fun `out of range values are refused`() {
        assertFailsWith<IllegalArgumentException> { hevConfig(socksPort = 0, mtu = 1500) }
        assertFailsWith<IllegalArgumentException> { hevConfig(socksPort = 65536, mtu = 1500) }
        assertFailsWith<IllegalArgumentException> { hevConfig(socksPort = 1080, mtu = 575) }
        assertFailsWith<IllegalArgumentException> { hevConfig(socksPort = 1080, mtu = 65536) }
        assertFailsWith<IllegalArgumentException> { hevConfig(socksPort = 1080, mtu = 1500, password = "a'b") }
        assertFailsWith<IllegalArgumentException> { hevConfig(socksPort = 1080, mtu = 1500, password = "") }
    }
}
