package com.programmersbox.scrcpyviewer.capture

import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Fixtures are real queries and answers captured from 8.8.8.8 on 2026-11-30. */
internal object DnsFixtures {
    fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    val exampleAQuery = hex("1a2b01000001000000000000076578616d706c6503636f6d0000010001")
    val exampleA = hex(
        "1a2b81800001000200000000076578616d706c6503636f6d0000010001c00c000100010000012c0004ac4293f3c00c00010001" +
            "0000012c00046814179a",
    )
    val exampleAaaa = hex(
        "1a2c81800001000200000000076578616d706c6503636f6d00001c0001c00c001c00010000012c0010260647000010000000000000" +
            "ac4293f3c00c001c00010000012c00102606470000100000000000006814179a",
    )

    /** www.microsoft.com CNAME www.microsoft.com-c-3.edgekey.net CNAME e13678.dscb.akamaiedge.net A 184.30.238.99. */
    val microsoftChain = hex(
        "1a2d8180000100030000000003777777096d6963726f736f667403636f6d0000010001c00c0005000100000c15002303777777096d" +
            "6963726f736f667407636f6d2d632d3307656467656b6579036e657400c02f000500010000016000190665313336373804647363" +
            "620a616b616d616965646765c04dc05e00010001000000090004b81eee63",
    )
    val nxdomain = hex(
        "1a2e81830001000000010000126e6f2d737563682d686f73742d35632d7a7103636f6d0000010001c01f0006000100000384003d01" +
            "610c67746c642d73657276657273036e657400056e73746c640c766572697369676e2d677273c01f6b0e17220000070800000384" +
            "00093a8000000384",
    )
}

class DnsTest {
    private val f = DnsFixtures

    @Test
    fun decodesAQuery() {
        val m = decodeDns(f.exampleAQuery)!!
        assertFalse(m.response)
        assertEquals(0x1a2b, m.id)
        assertEquals(listOf(DnsQuestion("example.com", 1)), m.questions)
        assertTrue(m.answers.isEmpty())
    }

    @Test
    fun decodesAAnswers() {
        val m = decodeDns(f.exampleA)!!
        assertTrue(m.response)
        assertEquals(0, m.rcode)
        assertEquals(listOf(DnsQuestion("example.com", 1)), m.questions)
        assertEquals(listOf("172.66.147.243", "104.20.23.154"), m.answers.map { it.data })
        assertEquals(listOf(300L, 300L), m.answers.map { it.ttl })
        assertEquals(InetAddress.getByName("172.66.147.243"), m.answers[0].address)
        assertEquals("example.com", m.answers[0].name)
    }

    @Test
    fun decodesAaaaAnswers() {
        val m = decodeDns(f.exampleAaaa)!!
        assertEquals(listOf(28, 28), m.answers.map { it.type })
        assertEquals(InetAddress.getByName("2606:4700:10::ac42:93f3"), m.answers[0].address)
        assertEquals("2606:4700:10::ac42:93f3", m.answers[0].data)
        assertEquals("::1", addressText(InetAddress.getByName("::1")))
        assertEquals("2001:db8::1:0:0:1", addressText(InetAddress.getByName("2001:db8:0:0:1:0:0:1")))
    }

    @Test
    fun decodesACnameChainWithCompressedNames() {
        val m = decodeDns(f.microsoftChain)!!
        assertEquals(listOf(5, 5, 1), m.answers.map { it.type })
        assertEquals("www.microsoft.com", m.answers[0].name)
        assertEquals("www.microsoft.com-c-3.edgekey.net", m.answers[0].target)
        assertEquals("www.microsoft.com-c-3.edgekey.net", m.answers[1].name)
        assertEquals("e13678.dscb.akamaiedge.net", m.answers[1].target)
        assertEquals("e13678.dscb.akamaiedge.net", m.answers[2].name)
        assertEquals("184.30.238.99", m.answers[2].data)
    }

    @Test
    fun decodesNxdomain() {
        val m = decodeDns(f.nxdomain)!!
        assertEquals(3, m.rcode)
        assertEquals("NXDOMAIN", dnsRcodeName(m.rcode))
        assertTrue(m.answers.isEmpty())
        assertEquals("no-such-host-5c-zq.com", m.questions.single().name)
    }

    @Test
    fun otherRecordTypesAreShownRaw() {
        // One TXT answer "hi" for a.test.
        val wire = f.hex("000781800001000100000000016104746573740000100001c00c0010000100000e100003026869")
        val m = decodeDns(wire)!!
        assertEquals(16, m.answers.single().type)
        assertEquals("02 68 69", m.answers.single().data)
        assertEquals("TXT", dnsTypeName(16))
    }

    @Test
    fun truncatedMessagesAreRejected() {
        for (cut in listOf(5, 12, 20, f.exampleA.size - 1)) assertNull(decodeDns(f.exampleA.copyOf(cut)), "cut at $cut")
        assertNull(decodeDns(f.microsoftChain.copyOf(f.microsoftChain.size - 3)))
    }

    @Test
    fun pointerLoopsAreRejected() {
        // The question name is a pointer to itself (offset 12).
        val self = f.hex("000101000001000000000000c00c00010001")
        assertNull(decodeDns(self))
        // Two labels pointing at each other: "a" then a pointer to 12, which is "a" again.
        val pair = f.hex("00010100000100000000000001" + "61" + "c00c00010001")
        assertNull(decodeDns(pair))
        // A pointer forward, past the name.
        val forward = f.hex("000101000001000000000000c01000010001" + "0161" + "00")
        assertNull(decodeDns(forward))
    }

    @Test
    fun badLabelsAreRejected() {
        // Label length 0x40 (reserved bits).
        assertNull(decodeDns(f.hex("0001010000010000000000004061000001" + "0001")))
        // Counts claiming more records than the message holds.
        assertNull(decodeDns(f.hex("000181800001000500000000016100" + "00010001")))
    }

    @Test
    fun repliesToAQuery() {
        val reply = dnsReply(f.exampleAQuery, 0, listOf(InetAddress.getByName("192.0.2.7")), ttl = 60)!!
        val m = decodeDns(reply)!!
        assertTrue(m.response)
        assertEquals(0x1a2b, m.id)
        assertEquals(0, m.rcode)
        assertEquals(listOf(DnsQuestion("example.com", 1)), m.questions)
        assertEquals("192.0.2.7", m.answers.single().data)
        assertEquals(60L, m.answers.single().ttl)
    }

    @Test
    fun repliesWithAnErrorCode() {
        val m = decodeDns(dnsReply(f.exampleAQuery, 2, emptyList())!!)!!
        assertEquals(2, m.rcode)
        assertEquals("SERVFAIL", dnsRcodeName(2))
        assertTrue(m.answers.isEmpty())
        assertNotNull(m.questions.singleOrNull())
    }
}
