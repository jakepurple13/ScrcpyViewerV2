package com.programmersbox.scrcpyviewer.capture

import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ExchangeRecorderTest {
    private val reports = CopyOnWriteArrayList<Exchange>()
    private val rec = ExchangeRecorder(1, 10_001, "GET", "wss://example.com/ws", "example.com", Kind.WebSocket) { reports += it }

    private fun text(n: Int, c: Char = 'x') = WsMessage(outgoing = false, opcode = 1, text = c.toString().repeat(n), size = n.toLong(), at = 0)

    @Test
    fun earlierSnapshotsKeepTheirMessages() {
        rec.addMessage(text(1, 'a'))
        val first = reports.last()
        rec.addMessage(text(1, 'b'))
        rec.addMessage(text(1, 'c'))
        assertEquals(listOf("a"), first.wsMessages.map { it.text })
        assertEquals(listOf("a", "b", "c"), reports.last().wsMessages.map { it.text })
    }

    @Test
    fun textBytesAreCountedAsHeld() {
        rec.addMessage(text(100))
        rec.addMessage(WsMessage(outgoing = true, opcode = 2, text = null, size = 5_000L, at = 0))
        rec.addMessage(text(50))
        // Strings hold two bytes a character; binary payloads aren't kept.
        assertEquals(300L, reports.last().wsTextBytes)
    }

    @Test
    fun oneWebsocketHoldsAtMostItsTextBudget() {
        val big = (MaxWsTextBytes / 2 / 4).toInt() // a quarter of the budget per message
        repeat(6) { rec.addMessage(text(big)) }
        val last = reports.last()
        assertEquals(4, last.wsMessages.size)
        assertTrue(last.wsTextBytes <= MaxWsTextBytes, "${last.wsTextBytes}")
    }

    private fun mqtt(n: Int, payload: Int = 0) = MqttPacket(
        type = MqttType.Publish, outgoing = false, at = n.toLong(), topic = "t",
        payload = BodyTap(payload).also { it.append(ByteArray(payload), 0, payload) },
    )

    @Test
    fun mqttKeepsTheLastPublishTopicAsPacketsArrive() {
        val mrec = ExchangeRecorder(3, 10_001, "MQTT", "mqtt://b:1883", "b", Kind.Mqtt) { reports += it }
        mrec.addMqtt(MqttPacket(type = MqttType.Connect, outgoing = true, at = 0))
        assertEquals(null, reports.last().mqttTopic)
        mrec.addMqtt(mqtt(1).copy(topic = "home/a"))
        mrec.addMqtt(MqttPacket(type = MqttType.Pingreq, outgoing = true, at = 2))
        mrec.addMqtt(mqtt(3).copy(topic = ""))
        assertEquals("home/a", reports.last().mqttTopic, "other packets and an empty topic keep the last one")
        mrec.addMqtt(mqtt(4).copy(topic = "home/b"))
        assertEquals("home/b", reports.last().mqttTopic)
    }

    @Test
    fun mqttKeepsTheLastPacketsAndCountsTheDropped() {
        val mrec = ExchangeRecorder(2, 10_001, "MQTT", "mqtt://b:1883", "b", Kind.Mqtt) { reports += it }
        mrec.addMqtt(mqtt(0))
        val first = reports.last()
        repeat(MaxMqttPackets + 10) { mrec.addMqtt(mqtt(it + 1)) }
        val last = reports.last()
        assertEquals(listOf(0L), first.mqtt.map { it.at }, "earlier snapshots keep their packets")
        assertEquals(MaxMqttPackets, last.mqtt.size)
        assertEquals(11L, last.mqttDropped)
        assertEquals(11L, last.mqtt.first().at)
        assertEquals((MaxMqttPackets + 10).toLong(), last.mqtt.last().at)
        assertEquals(last.mqtt.sumOf { it.heldBytes }, last.mqttBytes)
    }

    @Test
    fun mqttHoldsAtMostItsByteBudget() {
        val mrec = ExchangeRecorder(3, 10_001, "MQTT", "mqtt://b:1883", "b", Kind.Mqtt) { reports += it }
        val big = (MaxMqttBytes / 4).toInt()
        repeat(6) { mrec.addMqtt(mqtt(it, big)) }
        val last = reports.last()
        assertEquals(3, last.mqtt.size)
        assertEquals(listOf(3L, 4L, 5L), last.mqtt.map { it.at })
        assertEquals(3L, last.mqttDropped)
        assertTrue(last.mqttBytes <= MaxMqttBytes)
    }

    @Test
    fun droppedMqttPacketsDoNotStayReachable() {
        // Keep only the latest report, as the Network tab does.
        var latest: Exchange? = null
        val mrec = ExchangeRecorder(4, 10_001, "MQTT", "mqtt://b:1883", "b", Kind.Mqtt) { latest = it }
        repeat(200) {
            mrec.addMqtt(mqtt(it, 2 * 1024 * 1024))
            val reachable = mrec.mqttReachableBytes()
            assertTrue(reachable <= 2 * MaxMqttBytes, "after ${it + 1} packets the slots hold $reachable bytes")
        }
        assertEquals(193L, latest!!.mqttDropped)
    }
}
