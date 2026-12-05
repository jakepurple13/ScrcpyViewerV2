package com.programmersbox.scrcpyviewer.capture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.net.InetAddress
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HarKindsTest {
    private fun tap(bytes: ByteArray) = BodyTap(RawCaptureBytes).also { it.append(bytes, 0, bytes.size) }

    private fun ex(id: Long, kind: Kind, method: String, url: String, host: String) = Exchange(
        id = id, uid = 10, method = method, url = url, host = host, status = null, kind = kind,
        requestHeaders = emptyList(), responseHeaders = emptyList(), requestBody = null, responseBody = null,
        wsMessages = emptyList(), startedAt = 1_700_000_000_000, timing = Timing(5, null, 12, 90), bytesUp = 10,
        bytesDown = 20, error = null,
    )

    private val mqtt = ex(1, Kind.Mqtt, "MQTT", "mqtt://broker:1883", "broker").copy(
        mqtt = listOf(
            MqttPacket(MqttType.Publish, outgoing = true, at = 1_700_000_001_500, topic = "a/b", qos = 1, retain = true,
                packetId = 7, payload = tap("hi".toByteArray())),
            MqttPacket(MqttType.Publish, outgoing = false, at = 1_700_000_002_000, topic = "bin", qos = 0,
                payload = tap(byteArrayOf(0, -1))),
            MqttPacket(MqttType.Puback, outgoing = false, at = 1_700_000_002_100, packetId = 7, reasonCode = 0),
        ),
    )
    private val dns = ex(2, Kind.Dns, "DNS", "dns://10.0.2.3/example.com", "example.com").copy(
        dns = DnsInfo(
            DnsQuestion("example.com", 1),
            listOf(DnsRecord("example.com", 1, 300, InetAddress.getByName("93.184.216.34"), null, null)),
            rcode = 0, server = "10.0.2.3:53",
        ),
    )
    private val tcp = ex(3, Kind.Tcp, "TCP", "tcp://db.example.com:5432", "db.example.com")
        .copy(requestBody = tap("SELECT 1".toByteArray()), responseBody = tap(byteArrayOf(0x52, 0, 0)))
    private val udp = ex(4, Kind.Udp, "UDP", "udp://time.example.com:123", "time.example.com")
        .copy(udp = UdpStats(3, 2, 1), note = "QUIC", requestBody = tap(byteArrayOf(1, 2)))

    private fun entries(): List<JsonObject> {
        val root = Json.parseToJsonElement(harJson(listOf(mqtt, dns, tcp, udp), "1.0")).jsonObject
        return root["log"]!!.jsonObject["entries"]!!.jsonArray.map { it.jsonObject }
    }

    /** The fields HAR 1.2 requires on an entry, its request, response and timings, with their JSON types. */
    private fun assertHar12(e: JsonObject) {
        listOf("startedDateTime", "time", "request", "response", "cache", "timings").forEach { assertTrue(it in e, "entry.$it") }
        val req = e["request"]!!.jsonObject
        listOf("method", "url", "httpVersion", "cookies", "headers", "queryString", "headersSize", "bodySize")
            .forEach { assertTrue(it in req, "request.$it") }
        assertTrue(req["method"]!!.jsonPrimitive.isString)
        assertTrue(req["url"]!!.jsonPrimitive.isString)
        req["headers"]!!.jsonArray
        req["cookies"]!!.jsonArray
        req["queryString"]!!.jsonArray
        val res = e["response"]!!.jsonObject
        listOf("status", "statusText", "httpVersion", "cookies", "headers", "content", "redirectURL", "headersSize", "bodySize")
            .forEach { assertTrue(it in res, "response.$it") }
        res["status"]!!.jsonPrimitive.long
        val content = res["content"]!!.jsonObject
        assertTrue("size" in content && "mimeType" in content)
        val t = e["timings"]!!.jsonObject
        listOf("send", "wait", "receive").forEach { assertTrue(t[it]!!.jsonPrimitive.long >= -1) }
    }

    @Test
    fun everyKindIsAValidEntryWithItsExtensions() {
        val es = entries()
        assertEquals(4, es.size)
        es.forEach(::assertHar12)
        assertEquals(listOf("mqtt", "dns", "tcp", "udp"), es.map { it["_kind"]!!.jsonPrimitive.content })
        assertEquals(listOf("MQTT", "DNS", "CONNECT", "UDP"), es.map { it["request"]!!.jsonObject["method"]!!.jsonPrimitive.content })
        assertEquals(
            listOf("mqtt://broker:1883", "dns://10.0.2.3/example.com", "tcp://db.example.com:5432", "udp://time.example.com:123"),
            es.map { it["request"]!!.jsonObject["url"]!!.jsonPrimitive.content },
        )
        es.forEach { assertTrue(it["comment"]!!.jsonPrimitive.content.isNotEmpty()) }
    }

    @Test
    fun mqttMessages() {
        val m = entries()[0]["_mqttMessages"]!!.jsonArray.map { it.jsonObject }
        assertEquals(3, m.size)
        assertEquals("PUBLISH", m[0]["type"]!!.jsonPrimitive.content)
        assertEquals("send", m[0]["direction"]!!.jsonPrimitive.content)
        assertEquals(1_700_000_001.5, m[0]["time"]!!.jsonPrimitive.content.toDouble())
        assertEquals("a/b", m[0]["topic"]!!.jsonPrimitive.content)
        assertEquals(1, m[0]["qos"]!!.jsonPrimitive.content.toInt())
        assertEquals(true, m[0]["retain"]!!.jsonPrimitive.content.toBoolean())
        assertEquals("hi", m[0]["payload"]!!.jsonPrimitive.content)
        assertNull(m[0]["payloadEncoding"])
        assertEquals("receive", m[1]["direction"]!!.jsonPrimitive.content)
        assertEquals(Base64.getEncoder().encodeToString(byteArrayOf(0, -1)), m[1]["payload"]!!.jsonPrimitive.content)
        assertEquals("base64", m[1]["payloadEncoding"]!!.jsonPrimitive.content)
        assertEquals("PUBACK", m[2]["type"]!!.jsonPrimitive.content)
        assertNull(m[2]["payload"])
        assertNull(m[2]["topic"])
    }

    @Test
    fun dnsQuestionAnswersAndRcode() {
        val d = entries()[1]["_dns"]!!.jsonObject
        assertEquals("example.com", d["question"]!!.jsonObject["name"]!!.jsonPrimitive.content)
        assertEquals("A", d["question"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        val a = d["answers"]!!.jsonArray.single().jsonObject
        assertEquals("93.184.216.34", a["data"]!!.jsonPrimitive.content)
        assertEquals(300L, a["ttl"]!!.jsonPrimitive.long)
        assertEquals(JsonPrimitive(0), d["rcode"])
        assertEquals("10.0.2.3:53", d["server"]!!.jsonPrimitive.content)
    }

    @Test
    fun rawFlowsKeepTheirTapsAndUdpCounts() {
        val es = entries()
        val tcpReq = es[2]["request"]!!.jsonObject
        assertEquals("SELECT 1", tcpReq["postData"]!!.jsonObject["text"]!!.jsonPrimitive.content)
        val tcpRes = es[2]["response"]!!.jsonObject["content"]!!.jsonObject
        assertEquals("base64", tcpRes["encoding"]!!.jsonPrimitive.content)
        val u = es[3]["_udp"]!!.jsonObject
        assertEquals(3L, u["packetsUp"]!!.jsonPrimitive.long)
        assertEquals(2L, u["packetsDown"]!!.jsonPrimitive.long)
        assertEquals(1L, u["dropped"]!!.jsonPrimitive.long)
        assertEquals("QUIC", es[3]["_note"]!!.jsonPrimitive.content)
    }

    @Test
    fun entriesWithNoResponseStayValid() {
        val timedOut = ex(5, Kind.Dns, "DNS", "dns://10.0.2.3/slow.example.com", "slow.example.com").copy(
            dns = DnsInfo(DnsQuestion("slow.example.com", 28), emptyList(), rcode = null, server = "10.0.2.3:53"),
            timing = Timing(null, null, null, 5_000), error = "No answer",
        )
        val refused = ex(6, Kind.Tcp, "TCP", "tcp://db.example.com:5432", "db.example.com").copy(
            timing = Timing(null, null, null, null), bytesUp = 0, bytesDown = 0, error = "Connection refused",
        )
        val es = Json.parseToJsonElement(harJson(listOf(timedOut, refused), "1.0")).jsonObject["log"]!!
            .jsonObject["entries"]!!.jsonArray.map { it.jsonObject }
        es.forEach(::assertHar12)
        val d = es[0]["_dns"]!!.jsonObject
        assertEquals(JsonNull, d["rcode"])
        assertTrue(d["answers"]!!.jsonArray.isEmpty())
        assertEquals("AAAA", d["question"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertTrue(es[0]["comment"]!!.jsonPrimitive.content.startsWith("No answer"))
        assertEquals(-1L, es[1]["time"]!!.jsonPrimitive.long)
        assertEquals(0L, es[1]["request"]!!.jsonObject["bodySize"]!!.jsonPrimitive.long)
        assertEquals(0L, es[1]["response"]!!.jsonObject["status"]!!.jsonPrimitive.long)
        assertNull(es[1]["request"]!!.jsonObject["postData"])
        assertTrue(es[1]["comment"]!!.jsonPrimitive.content.startsWith("Connection refused"))
        assertEquals("tcp", es[1]["_kind"]!!.jsonPrimitive.content)
    }

    @Test
    fun responseTextIsNullForNonHttpKinds() {
        listOf(mqtt, dns, tcp, udp).forEach { assertNull(responseText(it), it.kind.name) }
    }
}
