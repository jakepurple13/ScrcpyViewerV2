package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.capture.BodyTap
import com.programmersbox.scrcpyviewer.capture.DnsInfo
import com.programmersbox.scrcpyviewer.capture.DnsQuestion
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.capture.Kind
import com.programmersbox.scrcpyviewer.capture.MqttConnect
import com.programmersbox.scrcpyviewer.capture.MqttPacket
import com.programmersbox.scrcpyviewer.capture.MqttType
import com.programmersbox.scrcpyviewer.capture.Timing
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import com.programmersbox.scrcpyviewer.ui.mirror.network.CaptureRegistry
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeCapture
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeInstaller
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeProbe
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeSetup
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkController
import com.programmersbox.scrcpyviewer.ui.mirror.network.app
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The agents' read model (MCP agent access, task 3): listing, filtering, detail, waiting and exports. */
class AgentCapturesTest {
    private val scopes = CopyOnWriteArrayList<CoroutineScope>()

    @AfterTest
    fun tearDown() {
        scopes.forEach { it.cancel() }
    }

    private class Rig(val scope: CoroutineScope, val registry: CaptureRegistry, var settings: AgentSettings) {
        lateinit var agent: AgentCaptures
        lateinit var controller: NetworkController
        lateinit var capture: FakeCapture

        /** A mirror window's controller for "serial", replacing (and closing) the one before. */
        fun open() {
            if (this::controller.isInitialized) controller.close()
            controller = NetworkController(
                serial = "serial", installer = FakeInstaller(), setup = FakeSetup(),
                sessionFactory = { sink -> FakeCapture(sink).also { capture = it } }, probe = FakeProbe(),
                apps = { listOf(app("com.a"), app("com.b")) }, parentScope = scope, registry = registry, notify = {},
                telemetry = FakeTelemetry(), autoStart = false, saveAutoStart = {}, io = EmptyCoroutineContext,
                computerName = { "Studio" },
            )
        }
    }

    private val phone = Device(
        "serial", DeviceState.Device, "device", "SM_A156U1", "a15", 1, false, DeviceInfo("SM-A156U1", "14", 34),
    )
    private val other = Device("other", DeviceState.Device, "device", "Pixel_8", null, 2, false, null)

    /** A controller watching com.a (10_001) and com.b (10_002) for the agent "claude", and the read model over it. */
    private fun TestScope.rig(settings: AgentSettings = AgentSettings()): Rig {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher).also { scopes += it }
        val rig = Rig(scope, CaptureRegistry(scope), settings)
        rig.agent = AgentCaptures(rig.registry, { listOf(phone, other) }, { rig.settings }, dispatcher)
        rig.open()
        runCurrent()
        return rig
    }

    private fun TestScope.feed(r: Rig, vararg es: Exchange) {
        es.forEach(r.capture.onExchange)
        advanceTimeBy(NetworkController.FLUSH_MS + 1)
        runCurrent()
    }

    private suspend fun TestScope.watching(r: Rig) {
        r.controller.setAgentApps("claude", setOf("com.a", "com.b"))
        advanceUntilIdle()
    }

    private fun <T> AgentResult<T>.ok(): T = assertIs<AgentResult.Ok<T>>(this, "expected Ok, got $this").value

    @Test
    fun filtersCombine() = runTest {
        val r = rig()
        watching(r)
        feed(
            r,
            ex(1, A, "https://api.example.com/v1/a"),
            ex(2, B, "https://api.example.com/v1/b", method = "POST", status = 500),
            ex(3, A, "mqtt://broker.example.com:1883", kind = Kind.Mqtt, status = null, topic = "home/kitchen"),
            ex(4, A, "https://cdn.example.com/v1/img", status = 404),
            ex(5, B, "dns://8.8.8.8", kind = Kind.Dns, status = null, dnsName = "api.example.com", rcode = 3),
            ex(6, A, "https://api.example.com/v2/c", error = "Connection reset", status = null),
        )
        suspend fun ids(f: RequestFilter) =
            r.agent.listRequests("claude", "serial", f, limit = 50, cursor = null).ok().rows.map { it.id }
        assertEquals(listOf(6L, 5, 4, 3, 2, 1), ids(RequestFilter()))
        assertEquals(listOf(6L, 4, 3, 1), ids(RequestFilter(apps = setOf("com.a"))))
        assertEquals(listOf(4L), ids(RequestFilter(apps = setOf("com.a"), kinds = setOf(Kind.Http), statusMin = 400)))
        assertEquals(listOf(4L, 2), ids(RequestFilter(statusMin = 400, statusMax = 599)))
        assertEquals(listOf(6L, 5, 4, 2), ids(RequestFilter(errorsOnly = true)))
        assertEquals(listOf(4L), ids(RequestFilter(errorsOnly = true, kinds = setOf(Kind.Http), text = "CDN")))
        assertEquals(listOf(3L), ids(RequestFilter(text = "kitchen")))
        assertEquals(listOf(6L, 5, 2, 1), ids(RequestFilter(text = "api.example.com", kinds = setOf(Kind.Http, Kind.Dns))))
        assertEquals(listOf(2L), ids(RequestFilter(method = "post")))
        assertEquals(listOf(6L, 5, 4), ids(RequestFilter(sinceId = 3)))
    }

    @Test
    fun concurrentReadsShareOneCopyOfTheStorePerChange() = runTest {
        val r = rig()
        watching(r)
        feed(r, *(1L..5_000L).map { ex(it, if (it % 2 == 0L) A else B, "https://api.example.com/v1/$it") }.toTypedArray())
        val before = r.controller.snapshotCopies
        val calls = (1..50).map { async { r.agent.listRequests("claude", "serial", RequestFilter(), limit = 10, cursor = null) } }
        advanceUntilIdle()
        calls.forEach { assertEquals(10, it.await().ok().rows.size) }
        assertEquals(before + 1, r.controller.snapshotCopies)
        feed(r, ex(5_001, A, "https://api.example.com/v1/new"))
        val more = (1..50).map { async { r.agent.listRequests("claude", "serial", RequestFilter(), limit = 1, cursor = null) } }
        advanceUntilIdle()
        more.forEach { assertEquals(listOf(5_001L), it.await().ok().rows.map { row -> row.id }) }
        assertEquals(before + 2, r.controller.snapshotCopies)
    }

    @Test
    fun pagingNeverRepeatsARow() = runTest {
        val r = rig()
        watching(r)
        feed(r, *(1L..7L).map { ex(it, A, "https://api.example.com/v1/$it") }.toTypedArray())
        val seen = mutableListOf<Long>()
        var cursor: String? = null
        var pages = 0
        do {
            val page = r.agent.listRequests("claude", "serial", RequestFilter(), limit = 3, cursor = cursor).ok()
            seen += page.rows.map { it.id }
            cursor = page.nextCursor
            // New traffic between pages must not shift the next page.
            if (pages == 0) feed(r, ex(8, A, "https://api.example.com/v1/8"))
            pages++
        } while (cursor != null)
        assertEquals(listOf(7L, 6, 5, 4, 3, 2, 1), seen)
        assertEquals(3, pages)
    }

    @Test
    fun readBaselineHidesOlderRowsForThatToolOnly() = runTest {
        val r = rig()
        watching(r)
        feed(r, *(1L..4L).map { ex(it, A, "https://api.example.com/v1/$it") }.toTypedArray())
        r.agent.setReadBaseline("claude", "serial", 2)
        assertEquals(listOf(4L, 3), r.agent.listRequests("claude", "serial", RequestFilter()).ok().rows.map { it.id })
        assertEquals(listOf(4L, 3, 2, 1), r.agent.listRequests("codex", "serial", RequestFilter()).ok().rows.map { it.id })
    }

    @Test
    fun detailMasksSecretsWhenOn() = runTest {
        val r = rig()
        watching(r)
        feed(
            r,
            ex(
                1, A, "https://api.example.com/v1/me?token=abc123&page=2",
                req = listOf("authorization" to "Bearer s3cret", "Cookie" to "sid=42", "Accept" to "*/*"),
                res = listOf("SET-COOKIE" to "sid=43", "Content-Type" to "application/json"),
                resBody = """{"ok":true}""",
            ),
        )
        val d = r.agent.getRequest("claude", "serial", 1, null).ok()
        val req = d.requestHeaders!!.associate { it.name to it.value }
        assertEquals("•••", req["authorization"])
        assertEquals("•••", req["Cookie"])
        assertEquals("*/*", req["Accept"])
        assertEquals("•••", d.responseHeaders!!.single { it.name == "SET-COOKIE" }.value)
        assertEquals("https://api.example.com/v1/me?token=•••&page=2", d.row.url)
        assertFalse(d.row.target.contains("abc123"))
        assertTrue(d.responseBody!!.json)
        assertTrue(d.responseBody!!.text!!.contains("\"ok\": true"))
        val row = r.agent.listRequests("claude", "serial", RequestFilter()).ok().rows.single()
        assertEquals("https://api.example.com/v1/me?token=•••&page=2", row.url)
        // A search can't find a hidden value.
        assertTrue(r.agent.listRequests("claude", "serial", RequestFilter(text = "abc123")).ok().rows.isEmpty())

        r.settings = AgentSettings(hideSecrets = false)
        val plain = r.agent.getRequest("claude", "serial", 1, null).ok()
        assertEquals("Bearer s3cret", plain.requestHeaders!!.single { it.name == "authorization" }.value)
        assertEquals("sid=42", plain.requestHeaders!!.single { it.name == "Cookie" }.value)
        assertEquals("https://api.example.com/v1/me?token=abc123&page=2", plain.row.url)
    }

    @Test
    fun bigBodyIsCutAtTheLimitWithANote() = runTest {
        val r = rig()
        watching(r)
        val ten = 10 * 1024 * 1024
        val tap = BodyTap().also { t -> val chunk = ByteArray(64 * 1024) { 'a'.code.toByte() }; repeat(ten / chunk.size) { t.append(chunk, 0, chunk.size) } }
        feed(r, ex(1, A, "https://api.example.com/big", res = listOf("Content-Type" to "text/plain")).copy(responseBody = tap))
        val body = r.agent.getRequest("claude", "serial", 1, setOf(Part.Body)).ok().responseBody!!
        assertEquals(64 * 1024, body.text!!.length)
        assertEquals(64 * 1024, body.shownBytes)
        assertEquals(ten.toLong(), body.totalBytes)
        assertEquals("… ${ten - 64 * 1024} more bytes not shown", body.note)
        assertFalse(body.binary)

        r.settings = AgentSettings(bodyLimitKb = 16)
        assertEquals(16 * 1024, r.agent.getRequest("claude", "serial", 1, setOf(Part.Body)).ok().responseBody!!.shownBytes)
    }

    @Test
    fun binaryBodyIsBase64AndFlagged() = runTest {
        val r = rig()
        watching(r)
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0, 1, 2, 3)
        val tap = BodyTap().also { it.append(png, 0, png.size) }
        feed(r, ex(1, A, "https://api.example.com/logo.png", res = listOf("Content-Type" to "image/png")).copy(responseBody = tap))
        val d = r.agent.getRequest("claude", "serial", 1, setOf(Part.Body)).ok()
        val body = d.responseBody!!
        assertTrue(body.binary)
        assertNull(body.text)
        assertEquals(png.toList(), Base64.getDecoder().decode(body.base64).toList())
        assertNull(d.requestHeaders, "only the parts asked for")
    }

    @Test
    fun waitReturnsTheFirstMatchAfterTheCall() = runTest {
        val r = rig()
        watching(r)
        feed(r, ex(1, A, "https://api.example.com/login"))
        val waiting = async { r.agent.waitForRequest("claude", "serial", RequestFilter(text = "login"), timeoutS = 30) }
        runCurrent()
        feed(r, ex(2, B, "https://api.example.com/other"))
        advanceTimeBy(2_000)
        feed(r, ex(3, A, "https://api.example.com/login?step=2"), ex(4, A, "https://api.example.com/login?step=3"))
        advanceUntilIdle()
        assertEquals(3L, waiting.await().ok()?.id)
    }

    @Test
    fun waitTimesOutWithNull() = runTest {
        val r = rig()
        watching(r)
        val start = testScheduler.currentTime
        val waiting = async { r.agent.waitForRequest("claude", "serial", RequestFilter(text = "never"), timeoutS = 5) }
        runCurrent()
        feed(r, ex(1, A, "https://api.example.com/other"))
        advanceUntilIdle()
        assertNull(waiting.await().ok())
        assertTrue(testScheduler.currentTime - start in 5_000L..5_200L)
    }

    @Test
    fun curlExportIsMasked() = runTest {
        val r = rig()
        watching(r)
        feed(r, ex(1, A, "https://api.example.com/v1/me?access_token=zzz", req = listOf("AUTHORIZATION" to "Bearer s3cret")))
        val text = r.agent.exportCurl("claude", "serial", 1).ok().text
        assertFalse(text.contains("s3cret"), text)
        assertFalse(text.contains("zzz"), text)
        assertTrue(text.contains("AUTHORIZATION: •••"), text)
        r.settings = AgentSettings(hideSecrets = false)
        assertTrue(r.agent.exportCurl("claude", "serial", 1).ok().text.contains("s3cret"))
    }

    @Test
    fun mqttPasswordIsAlwaysHidden() = runTest {
        val r = rig(AgentSettings(hideSecrets = false))
        watching(r)
        val connect = MqttPacket(
            MqttType.Connect, true, 1, connect = MqttConnect("MQTT", 4, "client-1", "user", "hunter2", 60, true),
        )
        val pub = MqttPacket(MqttType.Publish, true, 2, topic = "home/kitchen", qos = 1, payload = BodyTap().also { it.append("on".toByteArray(), 0, 2) })
        feed(r, ex(1, A, "mqtt://broker.example.com:1883", kind = Kind.Mqtt, status = null).copy(mqtt = listOf(connect, pub), mqttTopic = "home/kitchen"))
        val d = r.agent.getRequest("claude", "serial", 1, null).ok()
        assertEquals("•••", d.mqttPackets!![0].connect!!.password)
        assertEquals("on", d.mqttPackets!![1].payload!!.text)
        val cmd = r.agent.exportMosquittoPub("claude", "serial", 1, null).ok().text
        assertTrue(cmd.contains("-t 'home/kitchen'"), cmd)
        assertFalse(cmd.contains("hunter2"))
    }

    @Test
    fun unknownSerialAndClosedMirrorAreErrors() = runTest {
        val r = rig()
        val unknown = r.agent.listRequests("claude", "nope", RequestFilter())
        assertIs<AgentError>(unknown)
        assertTrue(unknown.message.contains("nope"))
        val closed = r.agent.captureStatus("claude", "other")
        assertIs<AgentError>(closed)
        assertEquals("No mirror window is open for other. Ask the user to open it.", closed.message)
        assertIs<AgentError>(r.agent.getRequest("claude", "serial", 99, null))
    }

    private fun TestScope.connections(vararg ds: Device): List<DeviceDto> {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher).also { scopes += it }
        val agent = AgentCaptures(CaptureRegistry(scope), { ds.toList() }, { AgentSettings() }, dispatcher)
        var out: List<DeviceDto> = emptyList()
        scope.launch { out = agent.listDevices() }
        advanceUntilIdle()
        return out
    }

    private val remotePhone = Device(
        "127.0.0.1:5600", DeviceState.Device, "device", "SM_A156U1", null, 3, true,
        remote = com.programmersbox.scrcpyviewer.adb.RemoteInfo(
            peer = com.programmersbox.scrcpyviewer.remote.PeerId("a".repeat(64)), name = "Galaxy A15",
            hardwareSerial = "R5CX", kind = com.programmersbox.scrcpyviewer.remote.DeviceKind.Phone, enabled = true,
            reachable = true, lastSeen = null, path = com.programmersbox.scrcpyviewer.remote.LinkPath.Direct,
        ),
    )

    @Test
    fun remoteDeviceListedAsRemote() = runTest {
        val dto = connections(remotePhone).single()
        assertEquals("remote", dto.connection)
        assertEquals("Galaxy A15", dto.name)
    }

    @Test
    fun usbAndWifiConnections() = runTest {
        val wifi = Device("192.168.1.5:5555", DeviceState.Device, "device", "Pixel_8", null, 4, true)
        val dtos = connections(phone, wifi).associateBy { it.serial }
        assertEquals("usb", dtos.getValue("serial").connection)
        assertEquals("wifi", dtos.getValue("192.168.1.5:5555").connection)
    }

    @Test
    fun devicesStatusAndApps() = runTest {
        val r = rig()
        watching(r)
        feed(r, ex(1, A, "https://api.example.com/a"), ex(2, A, "https://api.example.com/b"), ex(3, B, "https://api.example.com/c"))
        val devices = r.agent.listDevices()
        val phoneDto = devices.single { it.serial == "serial" }
        assertTrue(phoneDto.mirrorWindowOpen)
        assertEquals("watching", phoneDto.capture)
        assertEquals("picked", phoneDto.mode)
        assertEquals(listOf("com.a", "com.b"), phoneDto.watchedApps)
        assertEquals("SM-A156U1", phoneDto.model)
        assertEquals("14", phoneDto.androidVersion)
        val otherDto = devices.single { it.serial == "other" }
        assertFalse(otherDto.mirrorWindowOpen)
        assertNull(otherDto.capture)

        val status = r.agent.captureStatus("claude", "serial").ok()
        assertEquals(mapOf("http" to 3), status.countsByKind)
        assertEquals(listOf("com.a", "com.b"), status.yourApps)
        val apps = r.agent.appsSeen("serial").ok()
        assertEquals(listOf("com.a" to 2, "com.b" to 1), apps.map { it.pkg to it.count })
    }

    @Test
    fun appendedCarriesFinishedExchangesOnce() = runTest {
        val r = rig()
        watching(r)
        val seen = CopyOnWriteArrayList<Long>()
        val job = backgroundScope.launch { r.controller.appended.collect { seen += it.exchange.id } }
        runCurrent()
        val pending = ex(1, A, "https://api.example.com/slow").copy(timing = Timing(null, null, null, null))
        feed(r, pending)
        assertTrue(seen.isEmpty())
        feed(r, pending.copy(timing = Timing(1, 1, 1, 5)))
        feed(r, pending.copy(timing = Timing(1, 1, 1, 6)))
        assertEquals(listOf(1L), seen)
        assertNotNull(r.controller.snapshot().single())
        job.cancel()
    }

    @Test
    fun baselineAndCursorEndWithTheMirrorWindow() = runTest {
        val r = rig()
        watching(r)
        feed(r, *(1L..5L).map { ex(it, A, "https://api.example.com/v1/$it") }.toTypedArray())
        r.agent.setReadBaseline("claude", "serial", 5)
        assertTrue(r.agent.listRequests("claude", "serial").ok().rows.isEmpty())
        val cursor = r.agent.listRequests("codex", "serial", limit = 2).ok().nextCursor
        assertNotNull(cursor)

        // The user closes and reopens the mirror window: a new controller numbers its exchanges from 1 again.
        r.open()
        runCurrent()
        watching(r)
        feed(r, ex(1, A, "https://api.example.com/again/1"), ex(2, A, "https://api.example.com/again/2"))
        assertEquals(listOf(2L, 1), r.agent.listRequests("claude", "serial").ok().rows.map { it.id })
        assertEquals("https://api.example.com/again/1", r.agent.getRequest("claude", "serial", 1, null).ok().row.url)
        assertIs<AgentError>(r.agent.listRequests("codex", "serial", cursor = cursor))
    }

    @Test
    fun waitSeesAnMqttPublishOnAnOpenConnection() = runTest {
        val r = rig()
        watching(r)
        val connect = MqttPacket(MqttType.Connect, true, 1, connect = MqttConnect("MQTT", 4, "c", null, null, 60, true))
        val open = ex(1, A, "mqtt://broker.example.com:1883", kind = Kind.Mqtt, status = null)
            .copy(mqtt = listOf(connect), timing = Timing(1, null, null, null))
        feed(r, open)
        val waiting = async { r.agent.waitForRequest("claude", "serial", RequestFilter(text = "home/kitchen"), timeoutS = 60) }
        runCurrent()
        advanceTimeBy(1_000)
        assertFalse(waiting.isCompleted)
        val pub = MqttPacket(MqttType.Publish, true, 2, topic = "home/kitchen", qos = 0)
        feed(r, open.copy(mqtt = listOf(connect, pub), mqttTopic = "home/kitchen"))
        advanceTimeBy(NetworkController.EMIT_THROTTLE_MS)
        runCurrent()
        assertTrue(waiting.isCompleted)
        assertEquals(1L, waiting.await().ok()?.id)
    }

    @Test
    fun waitReturnsAnOpenTcpFlowBeforeItCloses() = runTest {
        val r = rig()
        watching(r)
        val waiting = async { r.agent.waitForRequest("claude", "serial", RequestFilter(kinds = setOf(Kind.Tcp)), timeoutS = 60) }
        runCurrent()
        feed(r, ex(7, A, "tcp://10.0.0.2:5555", kind = Kind.Tcp, status = null).copy(timing = Timing(1, null, null, null)))
        assertTrue(waiting.isCompleted)
        val row = waiting.await().ok()!!
        assertEquals(7L, row.id)
        assertTrue(row.pending)
    }

    @Test
    fun waitReturnsHttpOnlyOnceItFinishes() = runTest {
        val r = rig()
        watching(r)
        val waiting = async { r.agent.waitForRequest("claude", "serial", RequestFilter(text = "/login"), timeoutS = 60) }
        runCurrent()
        val pending = ex(3, A, "https://api.example.com/login", status = null).copy(timing = Timing(1, 1, null, null))
        feed(r, pending)
        advanceTimeBy(1_000)
        assertFalse(waiting.isCompleted)
        feed(r, pending.copy(status = 200, timing = Timing(1, 1, 5, 9)))
        assertTrue(waiting.isCompleted)
        val row = waiting.await().ok()!!
        assertEquals(200, row.status)
        assertFalse(row.pending)
    }

    @Test
    fun waitWithSinceFindsARequestAlreadyStored() = runTest {
        val r = rig()
        watching(r)
        feed(r, ex(1, A, "https://api.example.com/done"))
        val got = r.agent.waitForRequest("claude", "serial", RequestFilter(text = "done", sinceId = 0), timeoutS = 5)
        assertEquals(1L, got.ok()?.id)
        assertNull(r.agent.waitForRequest("claude", "serial", RequestFilter(text = "done"), timeoutS = 1).ok())
    }

    @Test
    fun urlHeadersAreMaskedInDetailAndCurl() = runTest {
        val r = rig()
        watching(r)
        feed(
            r,
            ex(
                1, A, "https://api.example.com/v1/me",
                req = listOf("Referer" to "https://app.example.com/cb?token=t0p&x=1"),
                res = listOf("Location" to "https://app.example.com/cb#access_token=t1p&state=s"),
            ),
        )
        val d = r.agent.getRequest("claude", "serial", 1, setOf(Part.Headers)).ok()
        assertEquals("https://app.example.com/cb?token=•••&x=1", d.requestHeaders!!.single().value)
        assertEquals("https://app.example.com/cb#access_token=•••&state=s", d.responseHeaders!!.single().value)
        val curl = r.agent.exportCurl("claude", "serial", 1).ok().text
        assertFalse(curl.contains("t0p"), curl)
    }

    private companion object {
        const val A = 10_001
        const val B = 10_002

        fun tap(text: String) = BodyTap().also { val b = text.toByteArray(); it.append(b, 0, b.size) }

        fun ex(
            id: Long,
            uid: Int,
            url: String,
            method: String = "GET",
            status: Int? = 200,
            kind: Kind = Kind.Http,
            req: List<Pair<String, String>> = emptyList(),
            res: List<Pair<String, String>> = emptyList(),
            resBody: String? = null,
            error: String? = null,
            topic: String? = null,
            dnsName: String? = null,
            rcode: Int? = null,
        ) = Exchange(
            id = id, uid = uid, method = method, url = url, host = java.net.URI(url).host ?: url, status = status,
            kind = kind, requestHeaders = req, responseHeaders = res, requestBody = null,
            responseBody = resBody?.let(::tap), wsMessages = emptyList(), startedAt = 1_780_000_000_000L + id * 1_000,
            timing = Timing(10, 20, 30, 40), bytesUp = 100, bytesDown = 200, error = error, mqttTopic = topic,
            dns = dnsName?.let { DnsInfo(DnsQuestion(it, 1), emptyList(), rcode, "8.8.8.8:53") },
        )
    }
}
