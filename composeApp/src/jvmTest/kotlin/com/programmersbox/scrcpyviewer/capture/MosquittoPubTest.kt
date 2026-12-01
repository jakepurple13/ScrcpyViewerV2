package com.programmersbox.scrcpyviewer.capture

import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MosquittoPubTest {
    private fun tap(bytes: ByteArray, cap: Int = 2 * 1024 * 1024) = BodyTap(cap).also { it.append(bytes, 0, bytes.size) }

    private fun conn(
        url: String = "mqtt://broker.example.com:1883",
        level: Int? = 4,
        username: String? = null,
        kind: Kind = Kind.Mqtt,
    ): Exchange {
        val connect = level?.let {
            MqttPacket(
                type = MqttType.Connect, outgoing = true, at = 1_700_000_000_000,
                connect = MqttConnect(
                    protocolName = if (it == 3) "MQIsdp" else "MQTT", level = it, clientId = "c1",
                    username = username, password = if (username != null) "•••" else null, keepAlive = 60, cleanStart = true,
                ),
            )
        }
        return Exchange(
            id = 1, uid = 10, method = "MQTT", url = url, host = "broker.example.com", status = null, kind = kind,
            requestHeaders = emptyList(), responseHeaders = emptyList(), requestBody = null, responseBody = null,
            wsMessages = emptyList(), startedAt = 1_700_000_000_000, timing = Timing(5, null, 40, 90), bytesUp = 10,
            bytesDown = 20, error = null, mqtt = listOfNotNull(connect),
        )
    }

    private fun publish(topic: String, payload: ByteArray?, qos: Int = 0, retain: Boolean = false, cap: Int = 2 * 1024 * 1024) =
        MqttPacket(
            type = MqttType.Publish, outgoing = true, at = 1_700_000_001_000, topic = topic, qos = qos, retain = retain,
            payload = payload?.let { tap(it, cap) },
        )

    @Test
    fun textPayload() {
        assertEquals(
            "mosquitto_pub -h 'broker.example.com' -p 1883 -t 'home/temp' -q 1 -r -V mqttv311 \\\n  -m '21.5'",
            mosquittoPub(conn(), publish("home/temp", "21.5".toByteArray(), qos = 1, retain = true)),
        )
    }

    @Test
    fun anUnresolvedTopicAliasSaysSoInsteadOfAnEmptyTopic() {
        // MQTT 5: the PUBLISH names its topic by an alias set before the capture saw it.
        val aliased = publish("", "on".toByteArray()).copy(properties = mapOf("Topic Alias" to "3"))
        assertEquals(
            "# topic alias 3: its topic was not captured; put the topic in -t\n" +
                "mosquitto_pub -h 'broker.example.com' -p 1883 -t 'TOPIC' -q 0 -V mqttv5 \\\n  -m 'on'",
            mosquittoPub(conn(level = 5), aliased),
        )
    }

    @Test
    fun quotesQuoteNewlineDollarAndUnicode() {
        val cmd = mosquittoPub(conn(), publish("it's/\$SYS/ü", "a'b\nc \$HOME `id` ☃".toByteArray()))
        assertEquals(
            "mosquitto_pub -h 'broker.example.com' -p 1883 -t 'it'\\''s/\$SYS/ü' -q 0 -V mqttv311 \\\n" +
                "  -m 'a'\\''b\nc \$HOME `id` ☃'",
            cmd,
        )
    }

    @Test
    fun versionFromConnect() {
        val p = publish("t", "x".toByteArray())
        assertTrue(mosquittoPub(conn(level = 5), p).contains(" -V mqttv5 "))
        assertTrue(mosquittoPub(conn(level = 3), p).contains(" -V mqttv31 "))
        // No CONNECT seen (dropped from the capture): 3.1.1, the common default.
        assertTrue(mosquittoPub(conn(level = null), p).contains(" -V mqttv311 "))
    }

    @Test
    fun binaryAndTruncatedPayloadsGoThroughAFile() {
        val binary = mosquittoPub(conn(), publish("t", byteArrayOf(0, 1, 2, -1)))
        assertEquals(
            "# payload not included: binary payload\n" +
                "mosquitto_pub -h 'broker.example.com' -p 1883 -t 't' -q 0 -V mqttv311 \\\n  -f payload.bin",
            binary,
        )
        val truncated = mosquittoPub(conn(), publish("t", "abcdef".toByteArray(), cap = 3))
        assertTrue(truncated.startsWith("# payload not included: truncated at 2 MB\n"), truncated)
        assertTrue(truncated.endsWith("-f payload.bin"))
        val missing = mosquittoPub(conn(), publish("t", null))
        assertTrue(missing.startsWith("# payload not included: payload not captured\n"), missing)
        assertTrue(mosquittoPub(conn(), publish("t", ByteArray(0))).endsWith(" \\\n  -n"))
    }

    @Test
    fun usernameButNeverThePassword() {
        val cmd = mosquittoPub(conn(username = "o'neil"), publish("t", "x".toByteArray()))
        assertEquals(
            "# password not included\n" +
                "mosquitto_pub -h 'broker.example.com' -p 1883 -t 't' -q 0 -V mqttv311 -u 'o'\\''neil' \\\n  -m 'x'",
            cmd,
        )
        assertFalse(cmd.contains("-P"))
        assertFalse(cmd.contains("•"))
    }

    @Test
    fun tlsGetsANote() {
        val cmd = mosquittoPub(conn(url = "mqtts://broker.example.com:8883"), publish("t", "x".toByteArray()))
        assertTrue(cmd.startsWith("# TLS: add --cafile <broker CA file>, or --insecure to skip certificate checks\n"), cmd)
        assertTrue(cmd.contains(" -p 8883 "))
        val byPort = mosquittoPub(conn(url = "mqtt://broker.example.com:8883"), publish("t", "x".toByteArray()))
        assertTrue(byPort.startsWith("# TLS:"), byPort)
    }

    @Test
    fun websocketMqttNotesTheTransport() {
        val cmd = mosquittoPub(conn(url = "wss://broker.example.com/mqtt", kind = Kind.WebSocket), publish("t", "x".toByteArray()))
        assertTrue(cmd.contains("# captured over a websocket (wss://broker.example.com/mqtt); mosquitto_pub sends plain MQTT\n"), cmd)
        assertTrue(cmd.contains(" -p 8883 "), cmd)
    }

    @Test
    fun topicAndPayloadStartingWithADashStayValues() {
        // mosquitto_pub takes the argument after -t and -m as the value, so a leading '-' is not read as an option.
        val cmd = mosquittoPub(conn(), publish("-r", "-n".toByteArray()))
        assertEquals("mosquitto_pub -h 'broker.example.com' -p 1883 -t '-r' -q 0 -V mqttv311 \\\n  -m '-n'", cmd)
    }

    @Test
    fun onlyPublish() {
        assertFailsWith<IllegalArgumentException> {
            mosquittoPub(conn(), MqttPacket(type = MqttType.Pingreq, outgoing = true, at = 0))
        }
    }

    @Test
    fun bashParsesItToTheExactArguments() {
        // Only where a real /bin/bash runs (see ExportsTest.bashSyntaxWithUnreachableUrl).
        if (!File("/bin/bash").exists()) return
        val topic = "it's/\$SYS/ü \"q\""
        val payload = "a'b\nc \$HOME `id` \\n ☃ %x ^y"
        val cmd = mosquittoPub(conn(username = "u'1", url = "mqtts://broker.example.com:8883"), publish(topic, payload.toByteArray()))
        val script = File.createTempFile("mosq", ".sh").apply { deleteOnExit() }
        // A stand-in mosquitto_pub that prints each argument followed by a NUL.
        script.writeText("mosquitto_pub() { printf '%s\\0' \"\$@\"; }\n$cmd\n", Charsets.UTF_8)
        val syntax = ProcessBuilder("bash", "-n", script.path).redirectErrorStream(true).start()
        assertTrue(syntax.waitFor(10, TimeUnit.SECONDS))
        assertEquals(0, syntax.exitValue(), syntax.inputStream.readBytes().decodeToString())
        val run = ProcessBuilder("bash", script.path).also { it.environment()["LC_ALL"] = "C" }.start()
        val out = run.inputStream.readBytes()
        assertTrue(run.waitFor(10, TimeUnit.SECONDS))
        assertEquals(0, run.exitValue())
        val args = out.toString(Charsets.UTF_8).split('\u0000').dropLast(1)
        assertEquals(
            listOf("-h", "broker.example.com", "-p", "8883", "-t", topic, "-q", "0", "-V", "mqttv311", "-u", "u'1", "-m", payload),
            args,
        )
    }
}
