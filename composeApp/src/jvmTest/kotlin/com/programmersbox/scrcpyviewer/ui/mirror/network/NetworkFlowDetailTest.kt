package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.capture.BodyTap
import com.programmersbox.scrcpyviewer.capture.DnsInfo
import com.programmersbox.scrcpyviewer.capture.DnsQuestion
import com.programmersbox.scrcpyviewer.capture.DnsRecord
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.capture.Kind
import com.programmersbox.scrcpyviewer.capture.MqttConnect
import com.programmersbox.scrcpyviewer.capture.MqttPacket
import com.programmersbox.scrcpyviewer.capture.MqttSubscription
import com.programmersbox.scrcpyviewer.capture.MqttType
import com.programmersbox.scrcpyviewer.capture.Timing
import com.programmersbox.scrcpyviewer.capture.UdpStats
import com.programmersbox.scrcpyviewer.capture.curlBash
import com.programmersbox.scrcpyviewer.capture.mosquittoPub
import com.programmersbox.scrcpyviewer.capture.protocol.UidReason
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.settings.click
import com.programmersbox.scrcpyviewer.ui.settings.helpScene
import com.programmersbox.scrcpyviewer.ui.settings.node
import com.programmersbox.scrcpyviewer.ui.settings.nodeContaining
import com.programmersbox.scrcpyviewer.ui.settings.nodes
import com.programmersbox.scrcpyviewer.ui.settings.type
import java.net.InetAddress
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The detail views of the full tunnel's kinds (task 12, mockup https://claude.ai/artifact/Nku3MfMmuKsjhFyeunWsQd): the
 * MQTT timeline, the DNS lookup, the raw hex and text view, and the reason a flow of no known app gives. Motion is
 * passed explicitly: CI runners report reduce motion on.
 */
class NetworkFlowDetailTest {
    private val renders = CopyOnWriteArrayList<Pair<Int, Thread>>()

    @BeforeTest
    fun hook() {
        BodyWork.observer = { size, thread -> renders += size to thread }
        MqttRowCache.clear()
    }

    @AfterTest
    fun unhook() {
        BodyWork.observer = null
    }

    private class Shown(val scene: SceneDriver, val exchange: MutableState<Exchange>, val copies: MutableList<Pair<String, String>>)

    /** [e]'s detail alone in a window [width] wide, on [tab] (else its first). */
    private fun detail(e: Exchange, width: Int = 700, tab: DetailTab? = null, motion: Boolean = false, app: AppSeen? = null, height: Int = 700): Shown {
        val state = mutableStateOf(e)
        val copies = CopyOnWriteArrayList<Pair<String, String>>()
        val d = helpScene(width, height) {
            CompositionLocalProvider(LocalReduceMotion provides !motion) {
                val ex by state
                var t by remember { mutableStateOf(tab ?: tabsFor(e).first()) }
                NetworkDetail(
                    ex, t, { t = it }, bodyDropped = false, motion = motion, onBack = null, onClose = {},
                    actions = DetailActions({ text, done -> copies += text to done }, {}), app = app,
                )
            }
        }
        d.frames(10)
        return Shown(d, state, copies)
    }

    /** [e]'s detail with [actions], its "More copy options" menu open when [e] is HTTP (else the flow's "Copy options"). */
    private fun menuOf(e: Exchange, actions: DetailActions): SceneDriver {
        val d = helpScene(700, 700) {
            CompositionLocalProvider(LocalReduceMotion provides true) {
                NetworkDetail(e, tabsFor(e).first(), {}, bodyDropped = false, motion = false, onBack = null, onClose = {}, actions = actions)
            }
        }
        d.frames(10)
        val button = d.nodes().first {
            it.config.getOrNull(SemanticsProperties.ContentDescription)?.any { c -> c == "More copy options" || c == "Copy options" } == true
        }
        d.click(button.boundsInRoot.center)
        d.frames(10)
        return d
    }

    private val secretGet = exchange(1, NOTES_UID).copy(requestHeaders = listOf("authorization" to "Bearer ••••••"))

    @Test
    fun `Share as cURL sends the same text as Copy as cURL, secrets still masked`() = onEdt {
        val shared = CopyOnWriteArrayList<Pair<String, String>>()
        val d = menuOf(secretGet, DetailActions({ _, _ -> }, {}, shareText = { title, text -> shared += title to text }, shareHar = {}))
        d.click("Share as cURL")
        d.frames(5)
        assertEquals(listOf("cURL" to curlBash(secretGet)), shared.toList())
        assertTrue("abc" !in shared.single().second && "••••••" in shared.single().second)
        d.scene.close()
    }

    @Test
    fun `Share HAR calls shareHar once, and a flow's menu offers mosquitto_pub only with a publish`() = onEdt {
        var har = 0
        val shared = CopyOnWriteArrayList<Pair<String, String>>()
        val actions = DetailActions({ _, _ -> }, {}, shareText = { t, s -> shared += t to s }, shareHar = { har++ })
        val http = menuOf(secretGet, actions)
        http.click("Share HAR")
        http.frames(5)
        assertEquals(1, har)
        http.scene.close()
        val flow = menuOf(mqtt(), actions)
        flow.click("Share as mosquitto_pub")
        flow.frames(5)
        val m = mqtt()
        assertEquals(listOf("mosquitto_pub" to mosquittoPub(m, m.mqtt.last { it.type == MqttType.Publish })), shared.toList())
        flow.scene.close()
        val noPublish = menuOf(dns(), actions)
        assertNull(noPublish.node("Share as mosquitto_pub"))
        assertNotNull(noPublish.node("Share HAR"))
        noPublish.scene.close()
    }

    @Test
    fun `no share items without support`() = onEdt {
        for (e in listOf(secretGet, mqtt(), dns())) {
            val d = menuOf(e, DetailActions({ _, _ -> }, {}))
            assertNotNull(d.node("Save all as HAR"), "the menu is open")
            assertNull(d.node("Share as cURL"))
            assertNull(d.node("Share as mosquitto_pub"))
            assertNull(d.node("Share HAR"))
            d.scene.close()
        }
    }

    /** Frames (letting off-thread work finish between them) until [done], or fails with [what]. */
    private fun SceneDriver.until(what: String, done: () -> Boolean) {
        repeat(300) {
            frames(2)
            if (done()) return
            Thread.sleep(5)
        }
        fail("never: $what")
    }

    /** The flows the tests show (the screenshot test shows them too). */
    internal companion object {
        private fun tap(bytes: ByteArray) = BodyTap().also { it.append(bytes, 0, bytes.size) }
        private fun tap(text: String) = tap(text.toByteArray())

        private fun flow(id: Long, kind: Kind, url: String, host: String, uid: Int = NOTES_UID) = Exchange(
            id = id, uid = uid, method = kind.name.uppercase(), url = url, host = host, status = null, kind = kind,
            requestHeaders = emptyList(), responseHeaders = emptyList(), requestBody = null, responseBody = null,
            wsMessages = emptyList(), startedAt = 1_780_000_000_000L, timing = Timing(12, null, 30, 2_400), bytesUp = 310, bytesDown = 1_204,
            error = null,
        )

        private val t0 = 1_780_000_001_000L

        private val publishOut = MqttPacket(
            MqttType.Publish, outgoing = true, at = t0 + 4_000, topic = "home/livingroom/temp", qos = 1, retain = false, packetId = 17,
            payload = tap("""{"c":21.5,"rh":41}"""), size = 40,
        )

        /** The mockup's Smart Home connection: CONNECT, CONNACK, SUBSCRIBE, SUBACK, two PUBLISHes, an ack and a ping. */
        internal fun mqtt(id: Long = 31, uid: Int = NOTES_UID) = flow(id, Kind.Mqtt, "mqtt://broker.example.com:1883", "broker.example.com", uid).copy(
            mqtt = listOf(
                MqttPacket(
                    MqttType.Connect, outgoing = true, at = t0,
                    connect = MqttConnect("MQTT", 5, "home-a15", "ha", "•••", keepAlive = 60, cleanStart = true),
                ),
                MqttPacket(MqttType.Connack, outgoing = false, at = t0 + 1_000, sessionPresent = false, reasonCode = 0),
                MqttPacket(MqttType.Subscribe, outgoing = true, at = t0 + 2_000, packetId = 1, subscriptions = listOf(MqttSubscription("home/+/state", 1, 1))),
                MqttPacket(MqttType.Suback, outgoing = false, at = t0 + 3_000, packetId = 1, reasonCodes = listOf(1)),
                publishOut,
                MqttPacket(MqttType.Puback, outgoing = false, at = t0 + 5_000, packetId = 17, reasonCode = 0),
                MqttPacket(
                    MqttType.Publish, outgoing = false, at = t0 + 6_000, topic = "home/door/front", qos = 0, retain = true,
                    payload = tap("""{"state":"closed"}"""), properties = mapOf("Content Type" to "application/json"),
                ),
                MqttPacket(MqttType.Pingreq, outgoing = true, at = t0 + 7_000),
            ),
            mqttTopic = "home/door/front",
        )

        internal fun dns(id: Long = 32, rcode: Int? = 0) = flow(id, Kind.Dns, "dns://10.0.2.3:53/www.example.com", "www.example.com").copy(
            dns = DnsInfo(
                DnsQuestion("www.example.com", 1),
                if (rcode == 0) listOf(
                    DnsRecord("www.example.com", 5, 300, null, "edge.example.net", null),
                    DnsRecord("edge.example.net", 1, 45, InetAddress.getByName("93.184.216.34"), null, null),
                ) else emptyList(),
                rcode, "10.0.2.3:53",
            ),
        )

        private val request = "GET /status HTTP/1.1\r\nHost: plc.local\r\n\r\n"

        internal fun tcp(id: Long = 33) = flow(id, Kind.Tcp, "tcp://plc.local:502", "plc.local").copy(
            requestBody = tap(request), responseBody = tap(ByteArray(40) { (it * 7).toByte() }),
        )

        internal fun unknownUdp(id: Long = 34) = flow(id, Kind.Udp, "udp://224.0.0.251:5353", "224.0.0.251", uid = -1).copy(
            uidReason = UidReason.UnconnectedUdp, udp = UdpStats(3, 0, 0), requestBody = tap(ByteArray(30) { it.toByte() }),
        )
    }

    @Test
    fun `the new kinds get their own tabs, and a flow of no known app opens on Overview`() {
        assertEquals(listOf(DetailTab.Mqtt, DetailTab.Overview, DetailTab.Timing), tabsFor(mqtt()))
        assertEquals(listOf(DetailTab.Dns, DetailTab.Overview, DetailTab.Timing), tabsFor(dns()))
        assertEquals(listOf(DetailTab.Data, DetailTab.Overview, DetailTab.Timing), tabsFor(tcp()))
        assertEquals(listOf(DetailTab.Overview, DetailTab.Data, DetailTab.Timing), tabsFor(unknownUdp()))
        val wsMqtt = mqtt().copy(kind = Kind.WebSocket)
        assertEquals(listOf(DetailTab.Messages, DetailTab.Mqtt, DetailTab.Headers, DetailTab.Timing), tabsFor(wsMqtt))
        assertEquals("Messages 8", tabLabel(DetailTab.Mqtt, mqtt()))
        assertEquals("MQTT 8", tabLabel(DetailTab.Mqtt, wsMqtt))
        assertEquals("Lookup", tabLabel(DetailTab.Dns, dns()))
        assertEquals("NOERROR", statusHeadline(dns()))
        assertEquals("NXDOMAIN", statusHeadline(dns(rcode = 3)))
        assertEquals("Waiting", statusHeadline(dns(rcode = null).copy(dns = null)))
        assertEquals("Closed", statusHeadline(tcp()))
        assertEquals("Open", statusHeadline(tcp().copy(timing = Timing(1, null, null, null))))
        assertEquals("OK", statusCellText(dns()))
        assertEquals("NXDOMAIN", statusCellText(dns(rcode = 3)))
        assertEquals("—", statusCellText(tcp()))
        assertEquals("ERR", statusCellText(tcp().copy(error = "reset")))
    }

    @Test
    fun `list rows of the new kinds name their address, topic or query instead of a slash`() {
        assertEquals("broker.example.com:1883 · home/door/front", pathOf(mqtt()))
        assertEquals("broker.example.com:1883", pathOf(mqtt().copy(mqtt = emptyList(), mqttTopic = null)))
        assertEquals("plc.local:502", pathOf(tcp()))
        assertEquals("224.0.0.251:5353", pathOf(unknownUdp()))
        assertEquals("www.example.com", pathOf(dns()))
        assertEquals("/v1/items", pathOf(exchange(1, NOTES_UID)))
    }

    @Test
    fun `MQTT summaries read like the mockup and never show a password`() {
        val p = mqtt().mqtt
        assertEquals("client=home-a15 · user=ha · password ••• · keepalive 60 · MQTT 5.0 · clean start", mqttSummary(p[0]))
        assertEquals("session present: no · accepted", mqttSummary(p[1]))
        assertEquals("home/+/state · qos 1", mqttSummary(p[2]))
        assertEquals("granted qos 1", mqttSummary(p[3]))
        assertEquals("qos 1 · retain no · packet 17", mqttSummary(p[4]))
        assertEquals("packet 17", mqttSummary(p[5]))
        assertEquals("", mqttSummary(p[7]))
        assertEquals("refused: not authorized", connackText(0x87))
        assertEquals("refused: bad user name or password", connackText(4))
        assertEquals("failed 0x80", mqttSummary(MqttPacket(MqttType.Suback, false, 0, reasonCodes = listOf(0x80))))
        assertEquals("Too big to decode · 80.0 KB", mqttSummary(MqttPacket(MqttType.Subscribe, true, 0, size = 80 * 1024, undecoded = true)))
        assertEquals("MQTT 3.1.1", mqttVersion(4))
    }

    @Test
    fun `payload previews compact JSON, keep text on one line and show binary as hex`() {
        val p = NetPalette(dark = false)
        val c = androidx.compose.ui.graphics.Color.Blue
        val json = renderPayload(tap("{\n  \"a\": 1,\n  \"b\": [1, 2]\n}"), p, c)
        assertEquals("""{"a":1,"b":[1,2]}""", json.preview)
        assertTrue(json.json && !json.binary && json.chunks!!.joinToString("\n") { it.text }.contains("\"a\": 1"))
        assertEquals("on\noff".replace('\n', ' '), renderPayload(tap("on\noff"), p, c).preview)
        val bin = renderPayload(tap(byteArrayOf(0, 1, -1)), p, c)
        assertTrue(bin.binary)
        assertEquals("0000 0001ff ...", bin.chunks!!.single().text.replace(Regex(" +"), " "), "binary opens as a hex dump")
        assertEquals("Binary · 3 B · 00 01 ff", bin.preview)
        val long = renderPayload(tap("x".repeat(1_000)), p, c)
        assertEquals(PAYLOAD_PREVIEW_CHARS + 1, long.preview.length)
        // The rows' cheap preview: the same text, read from the payload's head only.
        assertEquals("""{"a":1,"b":[1,2]}""", payloadPreview(tap("{\n  \"a\": 1,\n  \"b\": [1, 2]\n}")).text)
        assertEquals("on off", payloadPreview(tap("on\n  off")).text)
        assertEquals("Binary · 3 B · 00 01 ff", payloadPreview(tap(byteArrayOf(0, 1, -1))).text)
        val big = payloadPreview(tap("x" + "é".repeat(100_000)))
        assertTrue(!big.binary && big.text.length == PAYLOAD_PREVIEW_CHARS + 1, "a cut multibyte character still reads as text")
        assertTrue(renders.last().first <= PREVIEW_BYTES, "a big payload's preview reads only its head: ${renders.last()}")
    }

    @Test
    fun `the timeline shows rows while packets keep arriving`() = onEdt {
        // Each preview takes 10 ms, and a packet arrives about every 100 ms: the rows must still appear.
        BodyWork.observer = { size, thread ->
            renders += size to thread
            if (!javax.swing.SwingUtilities.isEventDispatchThread()) Thread.sleep(10)
        }
        fun publish(i: Int) = MqttPacket(
            MqttType.Publish, outgoing = false, at = t0 + i, topic = "sensors/$i", qos = 0, retain = false,
            payload = tap("""{"n":$i}"""),
        )
        val e = mqtt().copy(mqtt = List(60) { publish(it) })
        val s = detail(e)
        val d = s.scene
        var packets = e.mqtt
        var shownAt = -1
        for (i in 0 until 50) {
            packets = packets + publish(100 + i)
            s.exchange.value = e.copy(mqtt = packets)
            Snapshot.sendApplyNotifications()
            d.frames(2)
            Thread.sleep(100)
            if (shownAt < 0 && d.nodeContaining("sensors/") != null) shownAt = i
        }
        assertTrue(shownAt in 0 until 40, "rows appear while packets stream (at packet $shownAt)")
        assertNull(d.node("Formatting the messages…"))
        // Opening a row renders its whole payload. The newest packet is on top.
        d.until("the newest row shows") { d.nodeContaining("""{"n":149}""") != null }
        d.click(assertNotNull(d.nodeContaining("""{"n":149}""")).boundsInRoot.center)
        d.until("the opened payload shows") { d.nodeContaining("\"n\": 149") != null }
        d.scene.close()
    }

    @Test
    fun `the timeline puts the newest packet on top, follows it at the top, and holds its place when scrolled`() = onEdt {
        fun publish(i: Int) = MqttPacket(
            MqttType.Publish, outgoing = false, at = t0 + i, topic = "sensors/$i", qos = 0, retain = false,
            payload = tap("""{"n":$i}"""),
        )
        val e = mqtt().copy(mqtt = List(60) { publish(it) })
        val s = detail(e)
        val d = s.scene
        fun top(topic: String) = assertNotNull(d.nodeContaining("$topic ·"), "no $topic").boundsInRoot.top
        d.until("the newest row shows") { d.nodeContaining("sensors/59 ·") != null }
        assertNull(d.nodeContaining("sensors/0 ·"), "the oldest packet is at the bottom, out of view")

        // At the top: a new packet pushes in above, and the list stays at the top.
        var packets = e.mqtt + publish(60)
        s.exchange.value = e.copy(mqtt = packets)
        Snapshot.sendApplyNotifications()
        d.until("the new packet shows") { d.nodeContaining("sensors/60 ·") != null }
        assertTrue(top("sensors/60") < top("sensors/59"), "the new packet is above the one before it")
        assertNull(d.nodeContaining(" new"), "no pill at the top")

        // Scrolled down: new packets land above, the rows in view hold still, and the pill counts them.
        // A semantics scroll, not the wheel: the wheel's smooth scroll runs on the real clock and can land after the pill's.
        val row = assertNotNull(d.nodeContaining("sensors/59 ·")).boundsInRoot.center
        val list = assertNotNull(
            d.nodes().lastOrNull { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null && it.boundsInRoot.contains(row) },
            "the list",
        )
        assertNotNull(list.config.getOrNull(SemanticsActions.ScrollBy)?.action, "the list scrolls")(0f, 300f)
        d.until("the list scrolls") { d.nodeContaining("sensors/60 ·") == null }
        d.frames(60) // the scroll animates; let it settle
        val reading = assertNotNull(d.nodes().firstOrNull { n -> n.texts().any { it.startsWith("sensors/5") } }, "a row in view")
        val readingText = reading.texts().first { it.startsWith("sensors/5") }
        val readingTop = reading.boundsInRoot.top
        packets = packets + publish(61) + publish(62)
        s.exchange.value = e.copy(mqtt = packets)
        Snapshot.sendApplyNotifications()
        d.until("the pill counts the new packets") { d.node("2 new") != null }
        assertEquals(readingTop, assertNotNull(d.nodeContaining(readingText)).boundsInRoot.top, 0.5f, "the row being read holds still")
        assertNull(d.nodeContaining("sensors/62 ·"), "the new packets are above, out of view")

        // The pill goes back to the top, where the list follows the newest again.
        d.click("2 new")
        d.until("the list is back at the top") { d.nodeContaining("sensors/62 ·") != null }
        d.until("the pill goes") { d.node("2 new") == null }
        packets = packets + publish(63)
        s.exchange.value = e.copy(mqtt = packets)
        Snapshot.sendApplyNotifications()
        d.until("the next packet shows on top") { d.nodeContaining("sensors/63 ·") != null }
        assertNull(d.nodeContaining(" new"))
        d.scene.close()
    }

    @Test
    fun `an MQTT connection opens on its packets, and a PUBLISH copies as mosquitto_pub`() = onEdt {
        val ui = Thread.currentThread()
        val e = mqtt()
        val s = detail(e)
        val d = s.scene
        d.until("the payloads show") { d.nodeContaining("""{"c":21.5,"rh":41}""") != null }
        assertNotNull(d.node("Messages 8"))
        assertNotNull(d.nodeContaining("client=home-a15 · user=ha · password •••"))
        assertNotNull(d.nodeContaining("home/livingroom/temp · qos 1 · retain no · packet 17"))
        assertNotNull(d.nodeContaining("home/door/front · qos 0 · retain yes"))
        assertNotNull(d.nodeContaining("granted qos 1"))
        assertNotNull(d.node("PINGREQ"))
        assertNotNull(d.node("Closed"))
        assertNull(d.node("Copy as cURL"), "cURL is for HTTP only")
        val copy = d.nodes().filter { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Copy as mosquitto_pub") == true }
        assertEquals(2, copy.size, "each PUBLISH has the copy")
        d.click(copy.last().boundsInRoot.center)
        assertEquals(listOf(mosquittoPub(e, publishOut) to "Copied as mosquitto_pub"), s.copies.toList())
        val payloads = renders.filter { it.first in 1..64 }
        assertTrue(payloads.isNotEmpty() && payloads.none { it.second === ui }, "payloads are worked out off the UI thread: $payloads")
        // A new packet arrives: it shows, and the packets before it are not worked out again.
        val before = renders.size
        s.exchange.value = e.copy(mqtt = e.mqtt + MqttPacket(MqttType.Pingresp, outgoing = false, at = t0 + 7_100))
        Snapshot.sendApplyNotifications()
        d.until("the new packet shows") { d.node("PINGRESP") != null }
        assertEquals(before, renders.size, "earlier payloads are reused")
        assertNotNull(d.node("Messages 9"))
        d.scene.close()
    }

    @Test
    fun `a big payload that starts as text but turns binary opens as a hex dump`() = onEdt {
        val bytes = ByteArray(5_000) { 'a'.code.toByte() } + ByteArray(64) { it.toByte() }
        val packet = MqttPacket(
            MqttType.Publish, outgoing = false, at = t0, topic = "blob", qos = 0, retain = false, payload = tap(bytes),
        )
        val s = detail(mqtt().copy(mqtt = listOf(packet)))
        val d = s.scene
        d.until("the text preview shows") { d.nodeContaining("aaaaaaaa") != null }
        d.click(assertNotNull(d.nodeContaining("aaaaaaaa")).boundsInRoot.center)
        d.until("the opened payload shows as hex") { d.nodeContaining("0000 61616161") != null }
        d.scene.close()
    }

    @Test
    fun `the timeline filters by topic or payload`() = onEdt {
        val s = detail(mqtt())
        val d = s.scene
        d.until("the payloads show") { d.nodeContaining("""{"state":"closed"}""") != null }
        d.click(assertNotNull(d.node("Filter by topic or payload")).boundsInRoot.center)
        d.type("door")
        d.until("the filter applies") { d.nodeContaining("home/livingroom/temp") == null }
        assertNotNull(d.nodeContaining("home/door/front"))
        d.scene.close()
    }

    @Test
    fun `an MQTT row unfolds its payload with motion and snaps without`() = onEdt {
        for (motion in listOf(true, false)) {
            val s = detail(mqtt(), motion = motion)
            val d = s.scene
            d.until("the payloads show") { d.nodeContaining("""{"c":21.5,"rh":41}""") != null }
            d.frames(40)
            val before = assertNotNull(d.node("SUBACK")).positionInRoot.y
            d.click(assertNotNull(d.nodeContaining("""{"c":21.5,"rh":41}""")).boundsInRoot.center)
            // The payload is rendered off the UI thread, then the row opens: sample until it has settled.
            val ys = ArrayList<Float>()
            repeat(120) {
                d.frame()
                ys += assertNotNull(d.node("SUBACK")).positionInRoot.y
                if (it % 10 == 0) Thread.sleep(5)
            }
            val settled = ys.last()
            assertTrue(settled > before, "motion $motion: the next row moves down, $before then $settled")
            assertNotNull(d.nodeContaining("\"rh\": 41"), "the payload shows pretty")
            val between = ys.filter { it > before + 0.5f && it < settled - 0.5f }
            if (motion) assertTrue(between.isNotEmpty(), "strictly between $before and $settled: $ys")
            else assertTrue(between.isEmpty(), "without motion the row snaps open: $ys")
            d.scene.close()
        }
    }

    @Test
    fun `a DNS lookup shows its question, answer code and answers, and a failed one says why`() = onEdt {
        val s = detail(dns())
        val d = s.scene
        assertNotNull(d.node("Lookup"))
        assertNotNull(d.node("www.example.com"))
        assertNotNull(d.node("10.0.2.3:53"))
        assertNotNull(d.node("NOERROR"))
        assertNotNull(d.node("CNAME"))
        assertNotNull(d.node("edge.example.net"))
        assertNotNull(d.node("93.184.216.34"))
        assertNotNull(d.node("45 s"))
        assertNotNull(d.node("5 min"))
        assertNull(d.node("Copy as cURL"))
        d.scene.close()
        val pending = detail(dns(rcode = null))
        assertNotNull(pending.scene.node("Waiting for the answer…"))
        pending.exchange.value = dns()
        Snapshot.sendApplyNotifications()
        pending.scene.frames(40)
        assertNotNull(pending.scene.node("93.184.216.34"), "the answers come in")
        pending.scene.scene.close()
        val gone = detail(dns(rcode = 3))
        assertNotNull(gone.scene.nodeContaining("NXDOMAIN (the name doesn't exist)"))
        gone.scene.scene.close()
        assertEquals("45 s", ttlText(45))
        assertEquals("5 min", ttlText(300))
        assertEquals("2 h", ttlText(7_200))
    }

    @Test
    fun `hex lines hold 16 bytes with their text beside them`() {
        val bytes = (request + "tail").toByteArray()
        assertEquals("0000  47 45 54 20 2f 73 74 61  74 75 73 20 48 54 54 50  GET /status HTTP", hexLine(bytes, 0, HexLayout.Wide))
        assertEquals("0010 2f312e31 0d0a486f 73743a20 706c632e /1.1..Host: plc.", hexLine(bytes, 1, HexLayout.Compact))
        assertEquals("2f312e31 0d0a486f 73743a20 706c632e /1.1..Host: plc.", hexLine(bytes, 1, HexLayout.Narrow))
        assertEquals(HexLayout.Narrow.chars, hexLine(bytes, 0, HexLayout.Narrow).length)
        val last = hexLine(bytes, 2, HexLayout.Wide)
        assertEquals(HexLayout.Wide.textAt, last.indexOf("local"), "a short line's text lines up: $last")
        assertEquals(HexLayout.Wide.chars, hexLine(bytes, 0, HexLayout.Wide).length)
        assertEquals(HexLayout.Compact.chars, hexLine(bytes, 0, HexLayout.Compact).length)
        assertEquals(3, hexLines(33))
        assertEquals(0, hexLines(0))
    }

    @Test
    fun `raw TCP shows sent and received bytes as hex and text`() = onEdt {
        val ui = Thread.currentThread()
        for (w in listOf(360, 1000)) {
            val s = detail(tcp(), width = w)
            val d = s.scene
            val layout = if (w == 360) HexLayout.Narrow else HexLayout.Wide
            d.until("the hex shows at $w") { d.nodeContaining(hexLine(request.toByteArray(), 0, layout)) != null }
            assertNotNull(d.nodeContaining("Sent · 310 B"))
            assertNull(d.node("Copy as cURL"))
            d.click(assertNotNull(d.nodeContaining("Received · 1.2 KB")).boundsInRoot.center)
            d.until("the received bytes show at $w") { d.nodeContaining(hexLine(ByteArray(40) { (it * 7).toByte() }, 0, layout)) != null }
            d.scene.close()
        }
        assertTrue(renders.none { it.second === ui }, "the bytes are read off the UI thread")
        val big = BodyTap(cap = 64 * 1024).also { val b = ByteArray(100_000); it.append(b, 0, b.size) }
        val s = detail(tcp().copy(requestBody = big))
        s.scene.until("the truncation note shows") { s.scene.node("First 64.0 KB of 97.7 KB") != null }
        s.scene.scene.close()
    }

    @Test
    fun `a flow of no known app explains why on Overview`() = onEdt {
        val watched = detail(unknownUdp(), app = AppSeen(UNKNOWN_APP, UNKNOWN_APP_LABEL, 1, system = false))
        assertNotNull(watched.scene.node(unknownAppText(watched = true)))
        assertTrue(unknownAppText(true).startsWith("This connection came from one of the watched apps, but Android didn't say which one."))
        assertNotNull(watched.scene.node("Reason: " + uidReasonText(UidReason.UnconnectedUdp)))
        assertNotNull(watched.scene.node(UNKNOWN_APP_LABEL), "the header names the bucket")
        assertNotNull(watched.scene.node("3 sent · 0 received"))
        watched.scene.scene.close()
        val any = detail(unknownUdp(), app = AppSeen(UNKNOWN_ANY, UNKNOWN_ANY_LABEL, 1, system = false))
        assertNotNull(any.scene.node(unknownAppText(watched = false)))
        any.scene.scene.close()
        // No bucket at hand: the exchange's own stamp decides (accepted while every app was tunneled).
        val stamped = detail(unknownUdp().copy(anyApp = true), app = null)
        assertNotNull(stamped.scene.node(unknownAppText(watched = false)))
        stamped.scene.scene.close()
        assertEquals("The connection closed before Android said which app opened it.", uidReasonText(UidReason.ShortLived))
        assertEquals("A lookup the system made for an app.", uidReasonText(UidReason.SystemDns))
    }

    @Test
    fun `cURL stays on HTTP, and the other kinds copy their address`() = onEdt {
        for (e in listOf(mqtt(), dns(), tcp(), unknownUdp())) {
            val s = detail(e)
            assertNull(s.scene.node("Copy as cURL"), "${e.kind} has no cURL")
            val menu = assertNotNull(s.scene.nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Copy options") == true })
            s.scene.click(menu.boundsInRoot.center)
            s.scene.frames(20)
            assertNotNull(s.scene.node("Copy address"))
            if (e.kind == Kind.Mqtt) {
                s.scene.click("Copy last publish as mosquitto_pub")
                assertTrue(s.copies.last().first.contains("home/door/front"), "${s.copies}")
            } else {
                assertNull(s.scene.node("Copy last publish as mosquitto_pub"))
            }
            s.scene.scene.close()
        }
        val http = detail(exchange(1, NOTES_UID))
        assertNotNull(http.scene.node("Copy as cURL"))
        http.scene.scene.close()
    }

    // Narrow widths, through the Network tab: each kind's detail keeps its content inside the window.

    private fun SceneDriver.placed(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            if (!node.config.isClearingSemantics) node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    private fun SemanticsNode.displayed(width: Int): Boolean {
        val laid = Rect(positionInRoot, size.toSize())
        return laid.width > 0f && laid.height > 0f && boundsInRoot.width > 0f && boundsInRoot.height > 0f &&
            laid.left >= -0.5f && laid.right <= width + 0.5f
    }

    private fun SceneDriver.shownContaining(text: String, width: Int) = placed().any { n -> n.texts().any { text in it } && n.displayed(width) }

    private fun SceneDriver.assertNoShortTexts(where: String) {
        val squeezed = placed().filter { node ->
            if (node.size.width !in 1..39 || node.size.height <= 0 || node.texts().none { it.length > 3 }) return@filter false
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            layouts.isEmpty() || layouts.any { l -> l.lineCount > 1 || (0 until l.lineCount).any(l::isLineEllipsized) }
        }
        assertTrue(squeezed.isEmpty(), "$where: texts squeezed under 40 px: ${squeezed.map { it.texts() to it.size.width }}")
    }

    @Test
    fun `MQTT, DNS, raw and unknown-app details stay inside the window at every width`() {
        val cases = listOf(
            Triple(mqtt(), "broker.example.com", listOf("Messages 8", "home/livingroom/temp")),
            Triple(dns(), "www.example.com", listOf("Lookup", "93.184.216.34")),
            Triple(tcp(), "plc.local", listOf("Sent · 310 B", "GET /status")),
            Triple(unknownUdp(), "224.0.0.251", listOf("Unknown app", "Reason: ")),
        )
        for (w in listOf(360, 520, 700, 1000)) for ((e, host, wanted) in cases) onEdt {
            val r = NetRig().watching(listOf(e))
            try {
                val d = netScene(r, w)
                repeat(4) { r.advance(); d.frames(30) }
                d.click(assertNotNull(d.node(host), "row $host at $w").boundsInRoot.center)
                d.until("${e.kind} detail content at $w") { repeat(1) { r.advance() }; wanted.all { d.shownContaining(it, w) } }
                d.frames(30)
                d.assertNoShortTexts("${e.kind} detail at $w")
                d.scene.close()
            } finally {
                r.close()
            }
        }
    }
}
