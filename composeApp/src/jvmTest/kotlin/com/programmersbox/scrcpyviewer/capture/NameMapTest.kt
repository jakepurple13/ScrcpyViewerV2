package com.programmersbox.scrcpyviewer.capture

import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class NameMapTest {
    private var nowNanos = 0L
    private fun advance(seconds: Long) {
        nowNanos += seconds * 1_000_000_000L
    }

    private fun map(ttlCap: kotlin.time.Duration = 1.hours, max: Int = 10_000) =
        NameMap(ttlCap = ttlCap, maxEntries = max, now = { nowNanos })

    private fun ip(s: String) = InetAddress.getByName(s)
    private fun a(name: String, address: String, ttl: Long = 300) = DnsRecord(name, 1, ttl, ip(address), null, null)

    @Test
    fun labelsAddressesFromRealAnswers() {
        val names = map()
        names.record(decodeDns(DnsFixtures.exampleA)!!.answers)
        names.record(decodeDns(DnsFixtures.exampleAaaa)!!.answers)
        assertEquals("example.com", names.nameFor(ip("172.66.147.243")))
        assertEquals("example.com", names.nameFor(ip("2606:4700:10::6814:179a")))
        assertNull(names.nameFor(ip("192.0.2.1")))
    }

    @Test
    fun aCnameChainLabelsWithTheNameTheAppAskedFor() {
        val names = map()
        names.record(decodeDns(DnsFixtures.microsoftChain)!!.answers)
        assertEquals("www.microsoft.com", names.nameFor(ip("184.30.238.99")))
    }

    @Test
    fun entriesExpireWithTheirTtl() {
        val names = map()
        names.record(listOf(a("api.test", "192.0.2.1", ttl = 120)))
        advance(119)
        assertEquals("api.test", names.nameFor(ip("192.0.2.1")))
        advance(2)
        assertNull(names.nameFor(ip("192.0.2.1")))
    }

    @Test
    fun theCapShortensLongTtls() {
        val names = map(ttlCap = 1.minutes)
        names.record(listOf(a("api.test", "192.0.2.1", ttl = 86_400)))
        advance(61)
        assertNull(names.nameFor(ip("192.0.2.1")))
    }

    @Test
    fun aZeroTtlStillLabelsTheConnectThatFollows() {
        val names = map()
        names.record(listOf(a("api.test", "192.0.2.1", ttl = 0)))
        advance(NameMap.MinTtl.inWholeSeconds - 1)
        assertEquals("api.test", names.nameFor(ip("192.0.2.1")))
        advance(2)
        assertNull(names.nameFor(ip("192.0.2.1")))
    }

    @Test
    fun theLastNameWins() {
        val names = map()
        names.record(listOf(a("one.test", "192.0.2.1")))
        names.record(listOf(a("two.test", "192.0.2.1")))
        assertEquals("two.test", names.nameFor(ip("192.0.2.1")))
    }

    @Test
    fun theOldestEntriesGoPastTheCap() {
        val names = map(max = 3)
        names.record(listOf(a("a.test", "192.0.2.1"), a("b.test", "192.0.2.2"), a("c.test", "192.0.2.3")))
        // Refreshing a.test makes b.test the oldest.
        names.record(listOf(a("a.test", "192.0.2.1")))
        names.record(listOf(a("d.test", "192.0.2.4")))
        assertEquals(3, names.size)
        assertNull(names.nameFor(ip("192.0.2.2")))
        assertEquals("a.test", names.nameFor(ip("192.0.2.1")))
        assertEquals("d.test", names.nameFor(ip("192.0.2.4")))
    }

    @Test
    fun aCnameLoopDoesNotHang() {
        val names = map()
        names.record(
            listOf(
                DnsRecord("x.test", 5, 60, null, "y.test", null),
                DnsRecord("y.test", 5, 60, null, "x.test", null),
                a("y.test", "192.0.2.9"),
            ),
        )
        assertEquals(true, names.nameFor(ip("192.0.2.9")) in setOf("x.test", "y.test"))
        assertEquals(10.seconds, NameMap.MinTtl)
    }
}
