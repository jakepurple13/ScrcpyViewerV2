package com.programmersbox.scrcpyviewer.ui.mirror.network

import com.programmersbox.scrcpyviewer.capture.BodyTap
import com.programmersbox.scrcpyviewer.capture.CompanionStatus
import com.programmersbox.scrcpyviewer.capture.CompanionMismatch
import com.programmersbox.scrcpyviewer.capture.InstallResult
import com.programmersbox.scrcpyviewer.capture.DnsInfo
import com.programmersbox.scrcpyviewer.capture.DnsQuestion
import com.programmersbox.scrcpyviewer.capture.Kind
import com.programmersbox.scrcpyviewer.capture.heldBytes
import com.programmersbox.scrcpyviewer.capture.RootAccess
import com.programmersbox.scrcpyviewer.capture.RootCaCleanup
import com.programmersbox.scrcpyviewer.capture.SessionState
import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import com.programmersbox.scrcpyviewer.capture.protocol.UidReason
import com.programmersbox.scrcpyviewer.database.RootState
import com.programmersbox.scrcpyviewer.database.SuStyle
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import com.programmersbox.scrcpyviewer.telemetry.TelemetryEvent
import com.programmersbox.scrcpyviewer.ui.mirror.apps.InstalledApps
import com.programmersbox.scrcpyviewer.ui.mirror.apps.PickerGroup
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NetworkControllerTest {
    /** Scopes on the test scheduler but outside the test's job, so advanceUntilIdle runs them and the test ends. */
    private val scopes = CopyOnWriteArrayList<CoroutineScope>()

    @AfterTest
    fun tearDown() {
        scopes.forEach { it.cancel() }
    }

    private class Rig(
        val controller: NetworkController,
        val capture: FakeCapture,
        val installer: FakeInstaller,
        val setup: FakeSetup,
        val probe: FakeProbe,
        val registry: CaptureRegistry,
        val telemetry: FakeTelemetry,
        val notes: MutableList<String>,
        val saved: MutableList<Boolean>,
    ) {
        fun emit(e: com.programmersbox.scrcpyviewer.capture.Exchange) = capture.onExchange(e)
    }

    private fun TestScope.rig(
        installer: FakeInstaller = FakeInstaller(),
        setup: FakeSetup = FakeSetup(),
        probe: FakeProbe = FakeProbe(),
        autoStart: Boolean = false,
        capacity: Int = NetworkController.CAPACITY,
        bodyBudget: Long = NetworkController.BODY_BUDGET,
        apps: List<com.programmersbox.scrcpyviewer.apps.DeviceApp>? = null,
        installedApps: InstalledApps? = null,
    ): Rig {
        lateinit var capture: FakeCapture
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)).also { scopes += it }
        val registry = CaptureRegistry(scope)
        val telemetry = FakeTelemetry()
        val notes = CopyOnWriteArrayList<String>()
        val saved = CopyOnWriteArrayList<Boolean>()
        val controller = NetworkController(
            serial = "serial",
            installer = installer,
            setup = setup,
            sessionFactory = { sink -> FakeCapture(sink).also { capture = it } },
            probe = probe,
            apps = { apps },
            parentScope = scope,
            registry = registry,
            notify = { notes += it },
            telemetry = telemetry,
            autoStart = autoStart,
            saveAutoStart = { saved += it },
            io = EmptyCoroutineContext,
            computerName = { "Studio" },
            capacity = capacity,
            bodyBudget = bodyBudget,
            installedApps = installedApps,
        )
        runCurrent()
        return Rig(controller, capture, installer, setup, probe, registry, telemetry, notes, saved)
    }

    private fun TestScope.flush() {
        advanceTimeBy(NetworkController.FLUSH_MS + 1)
        runCurrent()
    }

    @Test
    fun anotherVpnAsksFirstAndStartsOnlyAfterConfirm() = runTest {
        val r = rig(setup = FakeSetup(vpn = "com.example.vpn"))
        r.controller.start()
        advanceUntilIdle()
        assertEquals(NetConfirm.OtherVpn("com.example.vpn"), r.controller.confirm)
        assertTrue(r.capture.starts.isEmpty())
        r.controller.confirmOtherVpn()
        advanceUntilIdle()
        assertNull(r.controller.confirm)
        assertEquals(1, r.capture.starts.size)
        assertEquals("Studio", r.capture.starts.single().second)
    }

    @Test
    fun outdatedCompanionNeitherStartsNorInstalls() = runTest {
        for (status in listOf(CompanionStatus.Outdated, CompanionStatus.Missing, CompanionStatus.Newer)) {
            val r = rig(installer = FakeInstaller(current = status))
            r.controller.start()
            advanceUntilIdle()
            assertEquals(status, r.controller.companion)
            assertTrue(r.capture.starts.isEmpty(), "$status")
            assertTrue(r.installer.installs.isEmpty(), "$status")
        }
    }

    @Test
    fun twoWindowsWatchBothAppsAndClosingOneKeepsCapture() = runTest {
        val r = rig()
        r.controller.start()
        advanceUntilIdle()
        val one = r.controller.popOut()
        one.app = app("com.a")
        val two = r.controller.popOut()
        two.app = app("com.b")
        advanceUntilIdle()
        assertEquals(setOf("com.a", "com.b"), r.capture.packageSets.last())
        r.controller.closeWindow(two.id)
        advanceUntilIdle()
        assertEquals(setOf("com.a"), r.capture.packageSets.last())
        assertEquals(0, r.capture.stops)
        assertTrue(r.controller.session is SessionState.Watching)
    }

    @Test
    fun startingWithNoAppPicksOneLikePopOut() = runTest {
        val sys = com.programmersbox.scrcpyviewer.apps.DeviceApp("com.sys", "Sys", true, null, null)
        val user = app("com.user")
        val debug = app("com.debug").copy(debuggable = true)
        val r = rig(apps = listOf(sys, user, debug))
        r.controller.start()
        advanceUntilIdle()
        assertEquals("com.debug", r.controller.sheet.app?.packageName)
        assertEquals(setOf("com.debug"), r.capture.starts.single().first)
    }

    @Test
    fun startingNeverPicksASystemAppOrTheCompanion() = runTest {
        val sys = com.programmersbox.scrcpyviewer.apps.DeviceApp("com.sys", "Sys", true, null, null)
        val r = rig(apps = listOf(sys, app(com.programmersbox.scrcpyviewer.capture.COMPANION_PACKAGE)))
        r.controller.start()
        advanceUntilIdle()
        assertNull(r.controller.sheet.app)
        assertEquals(emptySet(), r.capture.starts.single().first)
    }

    @Test
    fun startingPicksAUserAppOverTheCompanion() = runTest {
        val r = rig(apps = listOf(app(com.programmersbox.scrcpyviewer.capture.COMPANION_PACKAGE), app("com.user")))
        r.controller.start()
        advanceUntilIdle()
        assertEquals("com.user", r.controller.sheet.app?.packageName)
    }

    @Test
    fun startingPrefersADebugBuildOverAUserApp() = runTest {
        val r = rig(apps = listOf(app("com.user"), app("com.debug").copy(debuggable = true)))
        r.controller.start()
        advanceUntilIdle()
        assertEquals("com.debug", r.controller.sheet.app?.packageName)
    }

    @Test
    fun startingWithNoAppAndNoListStartsWithNone() = runTest {
        val r = rig(apps = null)
        r.controller.start()
        advanceUntilIdle()
        assertNull(r.controller.sheet.app)
        assertEquals(emptySet(), r.capture.starts.single().first)
        assertEquals(SessionState.Watching(emptySet()), r.controller.session)
    }

    @Test
    fun startingKeepsAPickedApp() = runTest {
        val r = rig(apps = listOf(app("com.user").copy(debuggable = true)))
        r.controller.sheet.app = app("com.mine")
        r.controller.start()
        advanceUntilIdle()
        assertEquals(setOf("com.mine"), r.capture.starts.single().first)
    }

    @Test
    fun poppingOutMovesTheSheetsAppAndPutBackReturnsIt() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        val w = r.controller.popOut()
        assertEquals("com.a", w.app?.packageName)
        assertTrue(r.controller.sheetAway)
        val other = r.controller.popOut()
        assertNull(other.app)
        other.app = app("com.b")
        advanceUntilIdle()
        assertEquals(setOf("com.a", "com.b"), r.controller.watched())
        r.controller.dock(w.id)
        assertFalse(r.controller.sheetAway)
        assertEquals("com.a", r.controller.sheet.app?.packageName)
        assertEquals(listOf(other.id), r.controller.windows.map { it.id })
        assertEquals(setOf("com.a", "com.b"), r.controller.watched())
    }

    @Test
    fun withoutAutoStartHidingTheTabKeepsCapture() = runTest {
        val r = rig(autoStart = false)
        r.controller.onTabVisible(true)
        advanceUntilIdle()
        assertTrue(r.capture.starts.isEmpty(), "opening the tab doesn't start without autoStart")
        r.controller.start()
        advanceUntilIdle()
        r.controller.onTabVisible(false)
        advanceUntilIdle()
        assertEquals(0, r.capture.stops)
    }

    @Test
    fun autoStartStartsOnTabAndStopsWhenNoViewWatches() = runTest {
        val r = rig(autoStart = true)
        r.controller.onTabVisible(true)
        advanceUntilIdle()
        assertEquals(1, r.capture.starts.size)
        val w = r.controller.popOut()
        r.controller.onTabVisible(false)
        advanceUntilIdle()
        assertEquals(0, r.capture.stops, "a window still watches")
        r.controller.closeWindow(w.id)
        advanceUntilIdle()
        assertEquals(1, r.capture.stops)
        assertTrue(r.controller.session is SessionState.Off)
        val stopped = r.telemetry.events.filterIsInstance<TelemetryEvent.NetworkCaptureStopped>().single()
        assertEquals("autostart", stopped.props()["reason"])
    }

    @Test
    fun aStopDuringPreStartChecksCancelsTheStart() = runTest {
        val gate = CompletableDeferred<Unit>()
        val r = rig(setup = FakeSetup().apply { vpnGate = gate }, autoStart = true)
        r.controller.onTabVisible(true)
        advanceUntilIdle()
        assertTrue(r.controller.starting, "Starting... while the checks run")
        r.controller.onTabVisible(false)
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(r.capture.starts.isEmpty())
        assertFalse(r.controller.starting)
    }

    @Test
    fun userStopDuringPreStartChecksCancelsTheStart() = runTest {
        val gate = CompletableDeferred<Unit>()
        val r = rig(setup = FakeSetup().apply { vpnGate = gate })
        r.controller.start()
        advanceUntilIdle()
        r.controller.stop()
        gate.complete(Unit)
        advanceUntilIdle()
        assertTrue(r.capture.starts.isEmpty())
    }

    @Test
    fun stopBeforeTheStartIsDispatchedDoesNotWedgeTheController() = runTest {
        val r = rig()
        r.controller.start()
        r.controller.stop() // before the dispatcher runs the start
        advanceUntilIdle()
        assertFalse(r.controller.starting)
        assertTrue(r.capture.starts.isEmpty())
        r.controller.start()
        advanceUntilIdle()
        assertEquals(1, r.capture.starts.size)
    }

    @Test
    fun exchangesOfEachRunKeepTheirApps() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        r.emit(exchange(1, 10_001))
        flush()
        r.controller.stop()
        advanceUntilIdle()
        r.controller.sheet.app = app("com.b")
        r.controller.start()
        advanceUntilIdle()
        // The session numbers exchanges per device, not per run: the next run carries on from 1.
        r.emit(exchange(2, 10_002))
        flush()
        assertEquals(listOf(2L), r.controller.sheet.rows.map { it.id })
        r.controller.sheet.app = app("com.a")
        assertEquals(listOf(1L), r.controller.sheet.rows.map { it.id })
    }

    @Test
    fun bodiesPastTheBudgetAreDroppedOldestFirstButRowsStay() = runTest {
        val r = rig(bodyBudget = 20_000)
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        fun withBody(id: Long) = exchange(id, 10_001).copy(responseBody = BodyTap().apply { append(ByteArray(8_000), 0, 8_000) })
        val first = withBody(1)
        r.emit(first)
        r.emit(withBody(2))
        flush()
        assertTrue(r.controller.droppedBodies.isEmpty())
        r.emit(withBody(3))
        flush()
        assertEquals(listOf(1L, 2L, 3L), r.controller.sheet.rows.map { it.id })
        assertEquals(setOf(1L), r.controller.droppedBodies)
        assertNull(r.controller.exchange(1)!!.responseBody)
        assertTrue(r.controller.exchange(3)!!.responseBody != null)
        r.emit(first.copy(status = 201)) // a later report of a dropped body stays stripped
        flush()
        assertEquals(201, r.controller.exchange(1)!!.status)
        assertNull(r.controller.exchange(1)!!.responseBody)
        r.controller.clear(r.controller.sheet)
        assertTrue(r.controller.droppedBodies.isEmpty())
    }

    @Test
    fun websocketTextCountsTowardTheBodyBudget() = runTest {
        val r = rig(bodyBudget = 20_000)
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        val m = com.programmersbox.scrcpyviewer.capture.WsMessage(outgoing = false, opcode = 1, text = "x".repeat(4_000), size = 4_000, at = 0)
        fun socket(id: Long) = exchange(id, 10_001, url = "wss://example.com/live", kind = Kind.WebSocket, status = 101)
            .copy(wsMessages = List(2) { m }, wsTextBytes = 16_000)
        r.emit(socket(1))
        flush()
        assertTrue(r.controller.droppedBodies.isEmpty())
        r.emit(socket(2))
        flush()
        assertEquals(setOf(1L), r.controller.droppedBodies)
        assertTrue(r.controller.exchange(1)!!.wsMessages.isEmpty())
        assertEquals(2, r.controller.exchange(2)!!.wsMessages.size)
        r.emit(socket(1)) // a live socket's next report stays stripped
        flush()
        assertTrue(r.controller.exchange(1)!!.wsMessages.isEmpty())
    }

    @Test
    fun mqttPacketsCountTowardTheBodyBudget() = runTest {
        val r = rig(bodyBudget = 20_000)
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        fun pub(i: Int) = com.programmersbox.scrcpyviewer.capture.MqttPacket(
            type = com.programmersbox.scrcpyviewer.capture.MqttType.Publish, outgoing = true, at = i.toLong(),
            topic = "t/$i", qos = 1, packetId = i, payload = BodyTap().apply { append(ByteArray(4_000), 0, 4_000) },
        )
        fun conn(id: Long, packets: List<com.programmersbox.scrcpyviewer.capture.MqttPacket> = List(2, ::pub), dropped: Long = 0) =
            exchange(id, 10_001, url = "mqtt://broker:1883", kind = Kind.Mqtt)
                .copy(mqtt = packets, mqttBytes = 16_000, mqttDropped = dropped, bytesUp = 9_000)
        r.emit(conn(1))
        flush()
        assertTrue(r.controller.droppedBodies.isEmpty())
        r.emit(conn(2))
        flush()
        assertEquals(setOf(1L), r.controller.droppedBodies)
        // Dropping keeps the packets' metadata, not their payloads.
        val stripped = r.controller.exchange(1)!!
        assertEquals(listOf("t/0", "t/1"), stripped.mqtt.map { it.topic })
        assertTrue(stripped.mqtt.all { it.payload == null })
        assertEquals(0L, stripped.mqttBytes)
        assertEquals(9_000L, stripped.bytesUp)
        assertEquals(2, r.controller.exchange(2)!!.mqtt.size)
        assertTrue(r.controller.exchange(2)!!.mqtt.all { it.payload != null })
        // A live connection's next report stays stripped and follows the packet window.
        r.emit(conn(1, packets = (1..3).map(::pub), dropped = 1))
        flush()
        assertEquals(listOf("t/1", "t/2", "t/3"), r.controller.exchange(1)!!.mqtt.map { it.topic })
        assertEquals(1L, r.controller.exchange(1)!!.mqttDropped)
        assertTrue(r.controller.exchange(1)!!.mqtt.all { it.payload == null })
    }

    @Test
    fun theTimelineCacheLetsPayloadsGoOnBudgetDropAndClear() = runTest {
        MqttRowCache.clear()
        val r = rig(bodyBudget = 20_000)
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        fun pub(i: Int) = com.programmersbox.scrcpyviewer.capture.MqttPacket(
            type = com.programmersbox.scrcpyviewer.capture.MqttType.Publish, outgoing = true, at = i.toLong(),
            topic = "t/$i", qos = 1, packetId = i, payload = BodyTap().apply { append(ByteArray(4_000), 0, 4_000) },
        )
        fun conn(id: Long) = exchange(id, 10_001, url = "mqtt://broker:1883", kind = Kind.Mqtt)
            .copy(mqtt = List(2, ::pub), mqttBytes = 16_000)
        r.emit(conn(1))
        flush()
        // The timeline worked out exchange 1's rows: its cache holds the packets, payloads and all.
        mqttRows(r.controller.exchange(1)!!.mqtt, 0, MqttRowCache.entry(r.controller, 1))
        assertEquals(2, MqttRowCache.held(r.controller, 1))
        r.emit(conn(2))
        flush()
        mqttRows(r.controller.exchange(2)!!.mqtt, 0, MqttRowCache.entry(r.controller, 2))
        assertEquals(setOf(1L), r.controller.droppedBodies)
        assertEquals(0, MqttRowCache.held(r.controller, 1), "a budget drop takes the stripped exchange's cached packets too")
        assertEquals(2, MqttRowCache.held(r.controller, 2))
        r.controller.clear(r.controller.sheet)
        assertEquals(0, MqttRowCache.held(r.controller, 2), "Clear takes the cleared exchanges' cached packets")
    }

    @Test
    fun theBodyCacheLetsTapsGoOnClearDisconnectAndClose() = runTest {
        // M18: rendered bodies (and their 2 MB taps) must not outlive the exchanges they came from.
        BodyCache.clear()
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        fun withBody(id: Long) = exchange(id, 10_001).copy(responseBody = BodyTap().apply { append(ByteArray(10), 0, 10) })
        val rendered = RenderedBody(null, null, 10, false, null, false)
        fun cache(id: Long): BodyTap = r.controller.exchange(id)!!.responseBody!!.also {
            BodyCache.put(BodyKey(it, it.total, BodyMode.Response, false, androidx.compose.ui.graphics.Color.Black), rendered)
        }
        r.emit(withBody(1))
        flush()
        val one = cache(1)
        r.controller.clear(r.controller.sheet)
        assertFalse(BodyCache.holds(one), "Clear takes the cleared exchanges' renderings")

        r.emit(withBody(2))
        flush()
        val two = cache(2)
        r.capture.state.value = SessionState.Off("The phone stopped answering")
        runCurrent()
        assertFalse(BodyCache.holds(two), "a disconnect lets the session's renderings go")

        r.emit(withBody(3))
        flush()
        val three = cache(3)
        r.controller.close()
        assertFalse(BodyCache.holds(three), "closing the window lets them go")
    }

    @Test
    fun theTimelineCacheKeepsTwoDevicesExchangesApart() = runTest {
        // Exchange ids count per device: both phones have an exchange 1.
        MqttRowCache.clear()
        val a = Any()
        val b = Any()
        fun pub(topic: String) = com.programmersbox.scrcpyviewer.capture.MqttPacket(
            type = com.programmersbox.scrcpyviewer.capture.MqttType.Publish, outgoing = true, at = 0, topic = topic, qos = 0,
        )
        val rowsA = mqttRows(listOf(pub("a/1")), 0, MqttRowCache.entry(a, 1))
        assertEquals(null, MqttRowCache.entry(b, 1).rows, "device B's exchange 1 never starts from device A's rows")
        val rowsB = mqttRows(listOf(pub("b/1"), pub("b/2")), 0, MqttRowCache.entry(b, 1))
        assertEquals(1, rowsA.size)
        assertEquals(2, rowsB.size)
        MqttRowCache.forget(b, 1)
        assertEquals(1, MqttRowCache.held(a, 1), "forgetting B's exchange keeps A's")
        assertEquals(0, MqttRowCache.held(b, 1))
    }

    @Test
    fun rawTcpAndUdpTapsCountTowardTheBodyBudget() = runTest {
        for (kind in listOf(Kind.Tcp, Kind.Udp)) {
            val r = rig(bodyBudget = 20_000)
            r.controller.sheet.app = app("com.a")
            r.controller.start()
            advanceUntilIdle()
            fun raw(n: Int) = BodyTap(com.programmersbox.scrcpyviewer.capture.RawCaptureBytes).apply { append(ByteArray(n), 0, n) }
            fun flow(id: Long) = exchange(id, 10_001, url = "${kind.name.lowercase()}://host:9", kind = kind).copy(
                requestBody = raw(6_000), responseBody = raw(6_000), bytesUp = 6_000, bytesDown = 6_000,
                udp = if (kind == Kind.Udp) com.programmersbox.scrcpyviewer.capture.UdpStats(3, 4, 0) else null,
            )
            r.emit(flow(1))
            flush()
            assertTrue(r.controller.droppedBodies.isEmpty(), kind.name)
            r.emit(flow(2))
            flush()
            assertEquals(setOf(1L), r.controller.droppedBodies, kind.name)
            val stripped = r.controller.exchange(1)!!
            assertNull(stripped.requestBody)
            assertNull(stripped.responseBody)
            assertEquals(6_000L, stripped.bytesUp)
            assertEquals(6_000L, stripped.bytesDown)
            if (kind == Kind.Udp) assertEquals(com.programmersbox.scrcpyviewer.capture.UdpStats(3, 4, 0), stripped.udp)
            assertTrue(r.controller.exchange(2)!!.requestBody != null)
            r.controller.close()
        }
    }

    @Test
    fun dnsAnswersCountTowardTheBodyBudget() = runTest {
        val r = rig(bodyBudget = 20_000)
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        val answer = com.programmersbox.scrcpyviewer.capture.DnsRecord(
            "example.com", 1, 300, java.net.InetAddress.getByName("93.184.216.34"), null, null,
        )
        val info = com.programmersbox.scrcpyviewer.capture.DnsInfo(
            com.programmersbox.scrcpyviewer.capture.DnsQuestion("example.com", 1), List(10) { answer }, rcode = 0, server = "10.0.2.3:53",
        )
        assertTrue(info.heldBytes in 1_000L..2_000L, "${info.heldBytes}")
        fun query(id: Long) = exchange(id, 10_001, url = "dns://10.0.2.3/example.com", kind = Kind.Dns).copy(dns = info)
        (1L..10L).forEach { r.emit(query(it)) }
        flush()
        assertTrue(r.controller.droppedBodies.isEmpty())
        (11L..20L).forEach { r.emit(query(it)) }
        flush()
        assertTrue(1L in r.controller.droppedBodies, "the oldest answers go first")
        assertTrue(20L !in r.controller.droppedBodies)
        // A stripped query keeps its question, rcode and resolver; only the answers go.
        val stripped = r.controller.exchange(1)!!.dns!!
        assertEquals(info.question, stripped.question)
        assertEquals(0, stripped.rcode)
        assertEquals("10.0.2.3:53", stripped.server)
        assertTrue(stripped.answers.isEmpty())
        assertEquals(10, r.controller.exchange(20)!!.dns!!.answers.size)
    }

    @Test
    fun clearInterceptsPassedThroughHostsAgain() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        r.controller.clear(r.controller.sheet)
        assertEquals(1, r.capture.passThroughForgets)
    }

    @Test
    fun aConfirmShowsInTheViewThatAskedForIt() = runTest {
        val r = rig()
        r.controller.start()
        advanceUntilIdle()
        val w = r.controller.popOut()
        val other = r.controller.popOut()
        r.controller.requestUninstall(host = w.id)
        assertEquals(NetConfirm.Uninstall, r.controller.confirm)
        assertEquals(w.id, r.controller.confirmHost)
        r.controller.dismissConfirm()
        r.controller.requestReinstall(host = other.id)
        assertEquals(other.id, r.controller.confirmHost)
        // Its window closing hands the question to the sheet rather than losing it.
        r.controller.closeWindow(other.id)
        assertEquals(NetConfirm.ReinstallToMatch, r.controller.confirm)
        assertEquals(r.controller.sheet.id, r.controller.confirmHost)
    }

    @Test
    fun anotherVpnQuestionShowsWhereStartWasPressed() = runTest {
        val r = rig(setup = FakeSetup(vpn = "com.example.vpn"))
        val w = r.controller.popOut()
        r.controller.start(host = w.id)
        advanceUntilIdle()
        assertEquals(NetConfirm.OtherVpn("com.example.vpn"), r.controller.confirm)
        assertEquals(w.id, r.controller.confirmHost)
    }

    @Test
    fun autoStartSwitchIsSaved() = runTest {
        val r = rig()
        assertFalse(r.controller.autoStart)
        r.controller.autoStart = true
        assertEquals(listOf(true), r.saved)
    }

    @Test
    fun pausedViewFreezesItsRowsUntilResumed() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        r.emit(exchange(1, 10_001))
        flush()
        assertEquals(listOf(1L), r.controller.sheet.rows.map { it.id })
        r.controller.sheet.paused = true
        r.emit(exchange(2, 10_001))
        r.emit(exchange(1, 10_001, status = 404))
        flush()
        assertEquals(listOf(1L), r.controller.sheet.rows.map { it.id })
        assertEquals(200, r.controller.sheet.rows.single().status)
        r.controller.sheet.paused = false
        assertEquals(listOf(1L, 2L), r.controller.sheet.rows.map { it.id })
        assertEquals(404, r.controller.sheet.rows.first().status)
    }

    @Test
    fun updatesAreBatched() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        r.emit(exchange(1, 10_001))
        runCurrent()
        assertTrue(r.controller.sheet.rows.isEmpty(), "not before the batch window")
        flush()
        assertEquals(1, r.controller.sheet.rows.size)
    }

    @Test
    fun ringBufferDropsTheOldestPastCapacity() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        for (id in 1L..5_001L) r.emit(exchange(id, 10_001))
        flush()
        val rows = r.controller.sheet.rows
        assertEquals(5_000, rows.size)
        assertEquals(2L, rows.first().id)
        assertEquals(5_001L, rows.last().id)
        assertNull(r.controller.exchange(1))
    }

    @Test
    fun unpickedAndUnknownAppsAreNotRecordedButCounted() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        r.emit(exchange(1, 10_001))
        r.emit(exchange(2, -1))
        r.emit(exchange(3, 10_002))
        r.emit(exchange(3, 10_002, status = 500)) // an update of a dropped exchange counts once
        flush()
        assertEquals(listOf(1L), r.controller.sheet.rows.map { it.id })
        assertNull(r.controller.exchange(2))
        assertNull(r.controller.exchange(3))
        assertEquals(2, r.controller.unattributed)
    }

    @Test
    fun connectionsTheSessionRefusedAreCountedToo() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        r.capture.refused.value = 3
        advanceUntilIdle()
        assertEquals(3, r.controller.unattributed)
        r.emit(exchange(2, 10_002))
        flush()
        r.capture.refused.value = 4
        advanceUntilIdle()
        assertEquals(5, r.controller.unattributed)
    }

    @Test
    fun anOutdatedCompanionIsShownUntilTheSessionSaysOtherwise() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        assertFalse(r.controller.companionOutdated)
        r.capture.companionMismatch.value = CompanionMismatch.Older
        advanceUntilIdle()
        assertTrue(r.controller.companionOutdated)
        r.capture.companionMismatch.value = null
        advanceUntilIdle()
        assertFalse(r.controller.companionOutdated)
    }

    @Test
    fun onlyAStrictPrivateDnsIsNoted() = runTest {
        assertTrue(privateDnsStrict("strict:dns.google"))
        assertFalse(privateDnsStrict("automatic"))
        assertFalse(privateDnsStrict("off"))
        assertFalse(privateDnsStrict(null))
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        assertFalse(r.controller.privateDnsStrict)
        r.capture.privateDns.value = "strict:dns.google"
        advanceUntilIdle()
        assertTrue(r.controller.privateDnsStrict)
        r.capture.privateDns.value = "automatic"
        advanceUntilIdle()
        assertFalse(r.controller.privateDnsStrict)
    }

    @Test
    fun aSharedUidExchangeGoesToThePickedPackage() = runTest {
        val setup = FakeSetup(uids = emptyMap()).apply { shared = mapOf(1000 to listOf("android", "com.android.settings", "com.android.keychain")) }
        val r = rig(setup = setup)
        r.controller.sheet.app = app("com.android.settings")
        r.controller.start()
        advanceUntilIdle()
        r.emit(exchange(1, 1000))
        flush()
        assertEquals(listOf(1L), r.controller.sheet.rows.map { it.id })
        assertEquals(0, r.controller.unattributed)
    }

    @Test
    fun aSharedUidExchangeShowsInEveryViewWatchingOneOfItsPackages() = runTest {
        val setup = FakeSetup(uids = emptyMap()).apply { shared = mapOf(1000 to listOf("android", "com.android.settings")) }
        val r = rig(setup = setup)
        r.controller.sheet.app = app("android")
        r.controller.start()
        advanceUntilIdle()
        r.controller.popOut()
        val other = r.controller.popOut()
        other.app = app("com.android.settings")
        advanceUntilIdle()
        r.emit(exchange(1, 1000))
        flush()
        assertEquals(listOf(1L), r.controller.windows.first().rows.map { it.id })
        assertEquals(listOf(1L), other.rows.map { it.id })
    }

    @Test
    fun clearInOneWindowKeepsASharedUidExchangeInTheOtherUntilBothClear() = runTest {
        val setup = FakeSetup(uids = emptyMap()).apply { shared = mapOf(1000 to listOf("android", "com.android.settings")) }
        val r = rig(setup = setup)
        r.controller.sheet.app = app("android")
        r.controller.start()
        advanceUntilIdle()
        r.controller.popOut()
        val first = r.controller.windows.first()
        val other = r.controller.popOut()
        other.app = app("com.android.settings")
        advanceUntilIdle()
        r.emit(exchange(1, 1000))
        flush()
        r.controller.clear(first)
        assertTrue(first.rows.isEmpty(), "the window that cleared shows nothing")
        assertEquals(listOf(1L), other.rows.map { it.id }, "the other window keeps its row")
        assertEquals(1L, r.controller.exchange(1)?.id, "still stored for the other package")
        r.emit(exchange(1, 1000))
        flush()
        assertTrue(first.rows.isEmpty(), "an update of a cleared exchange stays out of the window that cleared it")
        r.controller.clear(other)
        assertTrue(other.rows.isEmpty())
        assertNull(r.controller.exchange(1), "forgotten once no package is left")
    }

    @Test
    fun sharedUidCountNamesTheOtherPackagesOnItsUid() = runTest {
        val setup = FakeSetup(uids = mapOf(10_001 to "com.a")).apply { shared = mapOf(1000 to listOf("android", "com.android.settings", "com.android.keychain")) }
        val r = rig(setup = setup)
        assertEquals(0, r.controller.sharedUidCount("com.android.settings"), "unknown until the packages are read")
        r.controller.loadInstalled()
        advanceUntilIdle()
        assertEquals(2, r.controller.sharedUidCount("com.android.settings"))
        assertEquals(0, r.controller.sharedUidCount("com.a"))
        assertEquals(0, r.controller.sharedUidCount("com.missing"))
    }

    @Test
    fun theInstalledListLoadsOffTheUiOnceAtATimeAndRefreshesOnReopen() = runTest {
        val gate = CompletableDeferred<Unit>()
        val setup = FakeSetup().apply { installedGate = gate }
        val r = rig(setup = setup, apps = listOf(app("com.a")))
        assertNull(r.controller.installed)
        r.controller.loadInstalled()
        runCurrent()
        assertTrue(r.controller.loadingInstalled)
        r.controller.loadInstalled()
        runCurrent()
        assertEquals(1, setup.installedFetches, "a second open while loading reads nothing more")
        gate.complete(Unit)
        advanceUntilIdle()
        assertFalse(r.controller.loadingInstalled)
        assertEquals(setOf("com.a", "com.b", "com.c"), r.controller.installed!!.map { it.name }.toSet())
        setup.installedGate = null
        setup.installed = listOf(com.programmersbox.scrcpyviewer.capture.InstalledPackage("com.z", listOf(10_050), system = true))
        r.controller.loadInstalled()
        advanceUntilIdle()
        assertEquals(2, setup.installedFetches)
        assertEquals(listOf("com.z"), r.controller.installed!!.map { it.name })
        assertEquals(
            listOf(PickerGroup.Apps to listOf("com.a"), PickerGroup.Background to listOf("com.z")),
            r.controller.pickerSections("").map { it.group to it.apps.map { a -> a.packageName } },
        )
    }

    @Test
    fun theWindowsSharedInstalledListIsReadOnceForTheDataAndNetworkTabs() = runTest {
        val setup = FakeSetup(uids = emptyMap()).apply { shared = mapOf(1000 to listOf("android", "com.android.settings")) }
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler)).also { scopes += it }
        val shared = InstalledApps(setup::installedPackages, scope, EmptyCoroutineContext)
        val r = rig(setup = setup, installedApps = shared)
        // The Data tab's picker opens: the Network tab sees the same list (and its uids) without reading again.
        shared.load()
        advanceUntilIdle()
        assertEquals(1, setup.installedFetches)
        assertEquals(setOf("android", "com.android.settings"), r.controller.installed!!.map { it.name }.toSet())
        assertEquals(1, r.controller.sharedUidCount("android"))
        r.controller.loadInstalled()
        advanceUntilIdle()
        assertEquals(2, setup.installedFetches, "each picker open refreshes the one shared list")
    }

    @Test
    fun aFailedInstalledListingKeepsTheAppsTabList() = runTest {
        val setup = object : FakeSetup() {
            override suspend fun installedPackages(): List<com.programmersbox.scrcpyviewer.capture.InstalledPackage> =
                throw java.io.IOException("adb went away")
        }
        val r = rig(setup = setup, apps = listOf(app("com.a")))
        r.controller.loadInstalled()
        advanceUntilIdle()
        assertFalse(r.controller.loadingInstalled)
        assertEquals(listOf(PickerGroup.Apps to listOf("com.a")), r.controller.pickerSections("").map { it.group to it.apps.map { a -> a.packageName } })
    }

    @Test
    fun watchedSetChangeRefetchesTheUidMap() = runTest {
        val setup = FakeSetup(uids = mapOf(10_001 to "com.a"))
        val r = rig(setup = setup)
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        val before = setup.uidFetches
        setup.uids = mapOf(10_001 to "com.a", 10_009 to "com.new")
        r.controller.sheet.app = app("com.new")
        advanceUntilIdle()
        assertTrue(setup.uidFetches > before)
        r.emit(exchange(7, 10_009))
        flush()
        assertEquals(listOf(7L), r.controller.sheet.rows.map { it.id })
    }

    @Test
    fun filtersAndQueryNarrowRows() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        r.emit(exchange(1, 10_001, url = "https://api.example.com/users"))
        r.emit(exchange(2, 10_001, url = "wss://ws.example.com/live", kind = Kind.WebSocket, status = 101))
        r.emit(exchange(3, 10_001, url = "https://api.example.com/fail", status = 500))
        flush()
        val view = r.controller.sheet
        view.kinds = setOf(KindChip.Ws)
        assertEquals(listOf(2L), view.rows.map { it.id })
        view.kinds = setOf(KindChip.Errors)
        assertEquals(listOf(3L), view.rows.map { it.id })
        view.toggleKind(KindChip.Ws)
        assertEquals(listOf(2L, 3L), view.rows.map { it.id }, "kinds combine")
        view.toggleKind(KindChip.All)
        view.query = "users"
        assertEquals(listOf(1L), view.rows.map { it.id })
        view.query = ""
        val counts = view.kindCounts
        assertEquals(3, counts[KindChip.All])
        assertEquals(2, counts[KindChip.Http])
        assertEquals(1, counts[KindChip.Ws])
        assertEquals(1, counts[KindChip.Errors])
    }

    @Test
    fun dnsFailuresShowUnderErrors() = runTest {
        val r = rig()
        watchingAll(r)
        fun dns(id: Long, rcode: Int?, error: String? = null) = exchange(id, 10_001, url = "dns://10.0.2.3:53/a.example", kind = Kind.Dns, status = null, error = error)
            .copy(dns = DnsInfo(DnsQuestion("a.example", 1), emptyList(), rcode, "10.0.2.3:53"))
        r.emit(dns(1, 0))
        r.emit(dns(2, 3)) // NXDOMAIN
        r.emit(dns(3, 2)) // SERVFAIL
        r.emit(dns(4, null, error = "No answer")) // timed out
        r.emit(dns(5, null)) // still waiting
        flush()
        val view = r.controller.sheet
        view.kinds = setOf(KindChip.Errors)
        assertEquals(listOf(2L, 3L, 4L), view.rows.map { it.id })
        assertEquals(3, view.kindCounts[KindChip.Errors])
        assertEquals(5, view.kindCounts[KindChip.Dns])
    }

    @Test
    fun aModeSwitchWhileTheStartRunsReachesTheRun() = runTest {
        val r = rig()
        r.controller.requestMode(CaptureMode.All)
        r.controller.confirmWholePhone()
        val gate = CompletableDeferred<Unit>()
        r.capture.startGate = gate
        r.controller.start()
        advanceUntilIdle()
        assertEquals(listOf(CaptureMode.All), r.capture.startModes)
        // The capture has no run yet: this switch alone would be lost.
        r.controller.requestMode(CaptureMode.Picked)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(CaptureMode.Picked, r.controller.mode)
        val start = r.capture.events.indexOf("start:All")
        assertTrue(start >= 0 && r.capture.events.drop(start + 1).lastOrNull() == "mode:Picked", "${r.capture.events}")
    }

    @Test
    fun allAppsBeforeTheFirstStatusFallsBackWithoutFailingTheRun() = runTest {
        val r = rig()
        // No Status yet: the tunnel is assumed available, so All apps can be picked before Start.
        r.controller.requestMode(CaptureMode.All)
        assertTrue(r.controller.confirm is NetConfirm.WholePhone)
        r.controller.confirmWholePhone()
        r.controller.start()
        advanceUntilIdle()
        assertEquals(listOf(CaptureMode.All), r.capture.startModes)
        // The first Status says the phone can't (the capture then watches picked apps, in the same run).
        r.capture.tunnelAvailable.value = false
        advanceUntilIdle()
        assertEquals(CaptureMode.Picked, r.controller.mode)
        assertEquals(listOf(NetworkController.NO_TUNNEL), r.notes)
        assertTrue(r.controller.session is SessionState.Watching, "the run goes on")
        assertEquals(0, r.capture.stops)
    }

    @Test
    fun clearEmptiesTheViewsApp() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        r.emit(exchange(1, 10_001))
        flush()
        r.controller.clear(r.controller.sheet)
        assertTrue(r.controller.sheet.rows.isEmpty())
        assertNull(r.controller.exchange(1))
    }

    @Test
    fun closeStopsCaptureAndUnregisters() = runTest {
        val r = rig()
        r.controller.start()
        advanceUntilIdle()
        assertEquals(r.controller, r.registry.controllers.value["serial"])
        r.controller.close()
        advanceUntilIdle()
        assertEquals(1, r.capture.stops)
        assertTrue(r.registry.controllers.value.isEmpty())
        val stopped = r.telemetry.events.filterIsInstance<TelemetryEvent.NetworkCaptureStopped>().single()
        assertEquals("WindowClosed", stopped.reason)
    }

    @Test
    fun telemetryCarriesNoPackagesOrHosts() = runTest {
        val r = rig(setup = FakeSetup(uids = mapOf(10_001 to "com.secret.bank")))
        r.controller.sheet.app = app("com.secret.bank")
        r.controller.start()
        advanceUntilIdle()
        r.emit(exchange(1, 10_001, url = "https://private.bank.example/login"))
        flush()
        r.controller.stop()
        advanceUntilIdle()
        val events = r.telemetry.events.filter {
            it is TelemetryEvent.NetworkCaptureStarted || it is TelemetryEvent.NetworkCaptureStopped
        }
        assertEquals(2, events.size)
        val started = events[0] as TelemetryEvent.NetworkCaptureStarted
        assertEquals(false, started.rooted)
        assertEquals(1, started.appsWatched)
        assertEquals("User", (events[1] as TelemetryEvent.NetworkCaptureStopped).reason)
        for (e in events) {
            val text = (e.props().values.map { it.toString() } + e.toString()).joinToString(" ")
            for (secret in listOf("secret", "bank", "example", "login", "com.")) assertFalse(secret in text, "$secret in $text")
        }
    }

    @Test
    fun stopReasonsFollowTheSession() = runTest {
        val r = rig()
        r.controller.start()
        advanceUntilIdle()
        r.capture.state.value = SessionState.StoppedOnPhone
        runCurrent()
        r.controller.start()
        advanceUntilIdle()
        r.capture.state.value = SessionState.Off("The phone stopped answering")
        runCurrent()
        r.controller.start()
        advanceUntilIdle()
        r.capture.state.value = SessionState.Failed("boom")
        runCurrent()
        assertEquals(
            listOf("Phone", "Disconnected", "Error"),
            r.telemetry.events.filterIsInstance<TelemetryEvent.NetworkCaptureStopped>().map { it.reason },
        )
    }

    @Test
    fun httpsModeFollowsWhatWasDecrypted() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        r.emit(exchange(1, 10_001, url = "api.example.com:443", kind = Kind.Encrypted, status = null))
        flush()
        assertEquals(HttpsMode.HostOnly, r.controller.httpsMode(r.controller.sheet))
        r.emit(exchange(2, 10_001, url = "https://api.example.com/x"))
        flush()
        assertEquals(HttpsMode.Decrypted, r.controller.httpsMode(r.controller.sheet))
    }

    @Test
    fun httpsModeIsAllAppsWithTheRootCa() = runTest {
        val r = rig(probe = FakeProbe(RootState.Available))
        r.controller.start()
        advanceUntilIdle()
        assertEquals(RootAccess.Su(SuStyle.DashC), r.capture.starts.single().third)
        r.capture.rootCaInstalled.value = true
        runCurrent()
        assertEquals(HttpsMode.AllApps, r.controller.httpsMode(r.controller.sheet))
    }

    @Test
    fun theCompanionIsCheckedOnTheFirstShowNotOnEverySwitch() = runTest {
        val r = rig()
        repeat(3) {
            r.controller.onTabVisible(true)
            advanceUntilIdle()
            r.controller.onTabVisible(false)
            advanceUntilIdle()
        }
        assertEquals(1, r.installer.statusChecks, "one check for three shows")
        r.controller.loadInstalled()
        advanceUntilIdle()
        assertEquals(2, r.installer.statusChecks, "the app picker checks again")
        r.controller.start()
        advanceUntilIdle()
        assertEquals(3, r.installer.statusChecks, "Start checks again")
    }

    @Test
    fun rootIsNotAskedBeforeStart() = runTest {
        val r = rig(probe = FakeProbe(RootState.Available))
        r.controller.onTabVisible(true)
        r.controller.sheet.app = app("com.a")
        advanceUntilIdle()
        assertEquals(0, r.probe.asks)
        r.controller.start()
        advanceUntilIdle()
        assertEquals(1, r.probe.asks)
        r.controller.stop()
        advanceUntilIdle()
        r.controller.start()
        advanceUntilIdle()
        assertEquals(1, r.probe.asks, "asked once per controller")
    }

    @Test
    fun uninstallStopsFirstThenUninstallsWithRoot() = runTest {
        val events = CopyOnWriteArrayList<String>()
        val installer = FakeInstaller(cleanup = RootCaCleanup.MayRemain, events = events)
        val r = rig(installer = installer, probe = FakeProbe(RootState.AdbRoot))
        r.controller.start()
        advanceUntilIdle()
        r.capture.events.clear()
        r.controller.requestUninstall()
        assertEquals(NetConfirm.Uninstall, r.controller.confirm)
        r.controller.uninstall()
        advanceUntilIdle()
        assertNull(r.controller.confirm)
        assertEquals(1, r.capture.stops)
        assertEquals(listOf<RootAccess>(RootAccess.AdbRoot), installer.uninstallRoots.toList())
        assertTrue(NetworkController.CA_MAY_REMAIN in r.notes)
    }

    @Test
    fun signatureMismatchOnUpdateAsksToReinstall() = runTest {
        val installer = FakeInstaller(current = CompanionStatus.Outdated, installResult = InstallResult.SignatureMismatch)
        val r = rig(installer = installer)
        r.controller.update()
        advanceUntilIdle()
        assertEquals(NetConfirm.Reinstall, r.controller.confirm)
        val text = NetConfirm.Reinstall.message
        assertTrue("certificate" in text && "permission" in text, text)
        installer.installResult = InstallResult.Ok
        installer.current = CompanionStatus.Current
        r.controller.reinstall()
        advanceUntilIdle()
        assertNull(r.controller.confirm)
        assertEquals(CompanionStatus.Current, r.controller.companion)
        assertEquals(listOf("install", "reinstall"), installer.installs)
    }

    @Test
    fun tabsDependOnTheExchange() {
        assertEquals(listOf(DetailTab.Overview, DetailTab.Timing), tabsFor(exchange(1, 1, kind = Kind.Encrypted)))
        assertEquals(
            listOf(DetailTab.Messages, DetailTab.Headers, DetailTab.Timing),
            tabsFor(exchange(1, 1, kind = Kind.WebSocket)),
        )
        assertEquals(
            listOf(DetailTab.Headers, DetailTab.Preview, DetailTab.Response, DetailTab.Timing),
            tabsFor(exchange(1, 1)),
        )
        assertEquals(
            listOf(DetailTab.Headers, DetailTab.Payload, DetailTab.Preview, DetailTab.Response, DetailTab.Timing),
            tabsFor(exchange(1, 1).copy(requestBody = BodyTap())),
        )
    }

    @Test
    fun stopAllIsBoundedWhenAStopHangs() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            lateinit var capture: FakeCapture
            val registry = CaptureRegistry(scope)
            NetworkController(
                serial = "serial", installer = FakeInstaller(), setup = FakeSetup(),
                sessionFactory = { sink -> FakeCapture(sink).also { capture = it } }, probe = FakeProbe(),
                apps = { null }, parentScope = scope, registry = registry, notify = {}, telemetry = FakeTelemetry(),
                autoStart = false, saveAutoStart = {},
            )
            capture.hangStop = true
            val began = System.nanoTime()
            registry.stopAll(200)
            val tookMs = (System.nanoTime() - began) / 1_000_000
            assertTrue(tookMs < 2_000, "took $tookMs ms")
            assertEquals(1, capture.stops)
        } finally {
            scope.cancel()
        }
    }

    // ---- All apps mode (full tunnel task 10) ----

    private fun TestScope.watchingAll(r: Rig) {
        r.controller.start()
        advanceUntilIdle()
        r.controller.requestMode(CaptureMode.All)
        r.controller.confirmWholePhone()
        advanceUntilIdle()
    }

    @Test
    fun allAppsAsksOnceThenSendsModeAll() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        r.controller.requestMode(CaptureMode.All, host = 3)
        val ask = r.controller.confirm
        assertTrue(ask is NetConfirm.WholePhone, "$ask")
        assertEquals("Watch every app?", ask.title)
        assertEquals("Every app on serial sends its traffic through this computer while watching.", ask.message)
        assertEquals(3, ask.bullets.size)
        assertEquals(3, r.controller.confirmHost)
        assertEquals(CaptureMode.Picked, r.controller.mode)
        assertTrue(r.capture.modeSets.isEmpty(), "nothing sent before the answer")
        r.controller.confirmWholePhone()
        advanceUntilIdle()
        assertNull(r.controller.confirm)
        assertEquals(CaptureMode.All, r.controller.mode)
        assertEquals(listOf(CaptureMode.All), r.capture.modeSets)
        // Already in All: asking again does nothing.
        r.controller.requestMode(CaptureMode.All)
        assertNull(r.controller.confirm)
        assertEquals(listOf(CaptureMode.All), r.capture.modeSets)
    }

    @Test
    fun cancellingTheQuestionStaysOnPickedApps() = runTest {
        val r = rig()
        r.controller.start()
        advanceUntilIdle()
        r.controller.requestMode(CaptureMode.All)
        r.controller.dismissConfirm()
        advanceUntilIdle()
        assertEquals(CaptureMode.Picked, r.controller.mode)
        assertTrue(r.capture.modeSets.isEmpty())
    }

    @Test
    fun eachSwitchToAllAppsAsksAgainAndSwitchingBackSendsPickedOnce() = runTest {
        val r = rig()
        watchingAll(r)
        r.controller.requestMode(CaptureMode.Picked)
        advanceUntilIdle()
        assertNull(r.controller.confirm, "going back to picked apps needs no question")
        assertEquals(CaptureMode.Picked, r.controller.mode)
        assertEquals(listOf(CaptureMode.All, CaptureMode.Picked), r.capture.modeSets)
        r.controller.requestMode(CaptureMode.All)
        assertTrue(r.controller.confirm is NetConfirm.WholePhone)
    }

    @Test
    fun allAppsChosenBeforeStartingStartsInAllMode() = runTest {
        val r = rig()
        r.controller.requestMode(CaptureMode.All)
        r.controller.confirmWholePhone()
        r.controller.start()
        advanceUntilIdle()
        assertEquals(listOf(CaptureMode.All), r.capture.startModes)
        assertNull(r.controller.sheet.app, "All apps needs no picked app")
    }

    @Test
    fun withoutTheTunnelAllAppsIsRefused() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        r.capture.tunnelAvailable.value = false
        advanceUntilIdle()
        assertFalse(r.controller.tunnelAvailable)
        r.controller.requestMode(CaptureMode.All)
        assertNull(r.controller.confirm)
        assertEquals(CaptureMode.Picked, r.controller.mode)
        assertTrue(r.capture.modeSets.isEmpty())
        assertEquals(listOf(NetworkController.NO_TUNNEL), r.notes)
    }

    @Test
    fun losingTheTunnelInAllAppsGoesBackToPickedApps() = runTest {
        val r = rig()
        watchingAll(r)
        r.capture.tunnelAvailable.value = false
        advanceUntilIdle()
        assertEquals(CaptureMode.Picked, r.controller.mode)
        assertEquals(listOf(NetworkController.NO_TUNNEL), r.notes)
    }

    @Test
    fun allAppsStoresEveryAppAndTheFilterNarrowsIt() = runTest {
        val r = rig()
        watchingAll(r)
        r.emit(exchange(1, 10_001))
        r.emit(exchange(2, 10_002))
        r.emit(exchange(3, 10_003))
        flush()
        val view = r.controller.sheet
        assertEquals(listOf(1L, 2L, 3L), view.rows.map { it.id }, "empty filter shows every app")
        view.appFilter = setOf("com.a", "com.c")
        assertEquals(listOf(1L, 3L), view.rows.map { it.id })
        view.appFilter = setOf("com.b")
        assertEquals(listOf(2L), view.rows.map { it.id })
        assertEquals(0, r.controller.unattributed)
    }

    @Test
    fun eachWindowHasItsOwnAppFilter() = runTest {
        val r = rig()
        watchingAll(r)
        val one = r.controller.popOut()
        val two = r.controller.popOut()
        r.emit(exchange(1, 10_001))
        r.emit(exchange(2, 10_002))
        flush()
        one.appFilter = setOf("com.a")
        assertEquals(listOf(1L), one.rows.map { it.id })
        assertEquals(listOf(1L, 2L), two.rows.map { it.id })
    }

    @Test
    fun theAppFilterStartsEmptyEachSession() = runTest {
        val r = rig()
        watchingAll(r)
        r.controller.sheet.appFilter = setOf("com.a")
        val w = r.controller.popOut()
        w.appFilter = setOf("com.b")
        r.controller.stop()
        advanceUntilIdle()
        r.controller.start()
        advanceUntilIdle()
        assertEquals(emptySet(), w.appFilter)
        assertEquals(CaptureMode.All, r.controller.mode, "the mode stays for the window's life")
    }

    @Test
    fun kindChipsCombineAndAllIsExclusive() = runTest {
        val r = rig()
        watchingAll(r)
        r.emit(exchange(1, 10_001, kind = Kind.Mqtt, status = null))
        r.emit(exchange(2, 10_001, kind = Kind.Dns, status = null))
        r.emit(exchange(3, 10_001))
        r.emit(exchange(4, 10_001, kind = Kind.Tcp, status = null, error = "Interrupted"))
        r.emit(exchange(5, 10_001, kind = Kind.Udp, status = null))
        r.emit(exchange(6, 10_001, kind = Kind.WebSocket, status = 101))
        flush()
        val view = r.controller.sheet
        assertEquals(setOf(KindChip.All), view.kinds)
        assertEquals(6, view.rows.size)
        view.toggleKind(KindChip.Mqtt)
        view.toggleKind(KindChip.Dns)
        assertEquals(setOf(KindChip.Mqtt, KindChip.Dns), view.kinds)
        assertEquals(listOf(1L, 2L), view.rows.map { it.id })
        view.toggleKind(KindChip.Errors)
        assertEquals(listOf(1L, 2L, 4L), view.rows.map { it.id })
        view.toggleKind(KindChip.All)
        assertEquals(setOf(KindChip.All), view.kinds)
        assertEquals(6, view.rows.size)
        view.toggleKind(KindChip.Ws)
        view.toggleKind(KindChip.Ws)
        assertEquals(setOf(KindChip.All), view.kinds, "nothing left selected means All")
        view.kinds = setOf(KindChip.All, KindChip.Http)
        assertEquals(setOf(KindChip.All), view.kinds)
        assertEquals(
            mapOf(
                KindChip.All to 6, KindChip.Http to 1, KindChip.Ws to 1, KindChip.Mqtt to 1, KindChip.Dns to 1,
                KindChip.Tcp to 1, KindChip.Udp to 1, KindChip.Errors to 1,
            ),
            view.kindCounts,
        )
    }

    @Test
    fun unknownUidTunnelFlowsGoUnderUnknownAppWithTheirReason() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        r.emit(exchange(1, 10_001))
        r.emit(exchange(2, -1, kind = Kind.Dns, status = null, uidReason = UidReason.SystemDns))
        r.emit(exchange(3, 10_002)) // another app: picked mode never keeps it
        flush()
        assertEquals(listOf(1L, 2L), r.controller.sheet.rows.map { it.id })
        assertEquals(UidReason.SystemDns, r.controller.exchange(2)?.uidReason)
        assertNull(r.controller.exchange(3))
        assertEquals(1, r.controller.unattributed)
        val unknown = r.controller.appsSeen().single { it.pkg == UNKNOWN_APP }
        assertEquals(AppSeen(UNKNOWN_APP, "Unknown app (one of your watched apps)", 1, system = false), unknown)
    }

    @Test
    fun allModeUnknownAndUidBucketsAreListedOnlyWithRows() = runTest {
        val r = rig()
        watchingAll(r)
        r.emit(exchange(1, 10_001))
        flush()
        assertEquals(listOf("com.a"), r.controller.appsSeen().map { it.pkg })
        r.emit(exchange(2, -1, uidReason = UidReason.ShortLived))
        r.emit(exchange(3, 20_000))
        flush()
        val seen = r.controller.appsSeen()
        assertTrue(seen.none { it.pkg == UNKNOWN_APP }, "All mode never claims a watched app")
        assertTrue(AppSeen(UNKNOWN_ANY, "Unknown app", 1, system = false) in seen, "$seen")
        assertTrue(AppSeen("uid:20000", "Android uid 20000", 1, system = true) in seen, "$seen")
        assertEquals(UidReason.ShortLived, r.controller.exchange(2)?.uidReason)
        r.controller.sheet.appFilter = setOf(UNKNOWN_ANY)
        assertEquals(listOf(2L), r.controller.sheet.rows.map { it.id })
        r.controller.sheet.appFilter = setOf("uid:20000")
        assertEquals(listOf(3L), r.controller.sheet.rows.map { it.id })
    }

    @Test
    fun aUidWithoutAPackageIsDroppedInPickedAndBucketedInAll() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        r.controller.start()
        advanceUntilIdle()
        r.emit(exchange(1, 20_000))
        flush()
        assertNull(r.controller.exchange(1), "picked apps never records an unpicked app")
        assertEquals(1, r.controller.unattributed)
        assertTrue(r.controller.appsSeen().none { it.pkg.startsWith(UID_PREFIX) })
        r.controller.requestMode(CaptureMode.All)
        r.controller.confirmWholePhone()
        advanceUntilIdle()
        r.emit(exchange(2, 20_000))
        flush()
        assertEquals(listOf(2L), r.controller.sheet.rows.map { it.id })
        assertEquals(AppSeen("uid:20000", "Android uid 20000", 1, system = true), r.controller.appsSeen().single())
        assertEquals(1, r.controller.unattributed)
    }

    @Test
    fun backToPickedKeepsTheStoreButHidesAllModeBuckets() = runTest {
        val r = rig()
        r.controller.sheet.app = app("com.a")
        watchingAll(r)
        r.emit(exchange(1, 10_001))
        r.emit(exchange(2, -1, uidReason = UidReason.SystemDns))
        r.emit(exchange(3, 20_000))
        r.emit(exchange(4, 10_002))
        flush()
        r.controller.requestMode(CaptureMode.Picked)
        advanceUntilIdle()
        r.emit(exchange(5, -1, uidReason = UidReason.ShortLived))
        flush()
        assertEquals(listOf(1L, 5L), r.controller.sheet.rows.map { it.id })
        for (id in 1L..5L) assertTrue(r.controller.exchange(id) != null, "exchange $id stays stored")
        val seen = r.controller.appsSeen().associateBy { it.pkg }
        assertEquals(UNKNOWN_APP_LABEL, seen.getValue(UNKNOWN_APP).label)
        assertEquals(1, seen.getValue(UNKNOWN_ANY).count)
    }

    @Test
    fun anOwnerlessFlowFromTheAllAppsVpnIsNeverShownInPickedAfterASwitch() = runTest {
        // All -> Picked: the phone keeps its All apps VPN for the debounce and its rebuild. A uid -1 flow accepted in
        // that window (stamped anyApp) may be an unpicked app's: never record it as "one of your watched apps".
        val r = rig()
        r.controller.sheet.app = app("com.a")
        watchingAll(r)
        r.controller.requestMode(CaptureMode.Picked)
        r.emit(exchange(1, -1, uidReason = UidReason.ShortLived, anyApp = true))
        flush()
        advanceUntilIdle()
        r.emit(exchange(2, -1, uidReason = UidReason.Unknown, anyApp = true))
        r.emit(exchange(3, -1, uidReason = UidReason.ShortLived))
        flush()
        assertNull(r.controller.exchange(1), "accepted while every app was tunneled: dropped in Picked")
        assertNull(r.controller.exchange(2))
        assertEquals(listOf(3L), r.controller.sheet.rows.map { it.id }, "the Picked VPN's own unknown flow stays")
        assertEquals(2, r.controller.unattributed)
        assertEquals(1, r.controller.appsSeen().single { it.pkg == UNKNOWN_APP }.count)
    }

    @Test
    fun appsSeenCountsLabelsAndKeepsSystemApps() = runTest {
        val camera = com.programmersbox.scrcpyviewer.apps.DeviceApp("com.c", "Camera", true, null, null)
        val r = rig(apps = listOf(app("com.a").copy(label = "Alpha"), camera))
        watchingAll(r)
        r.emit(exchange(1, 10_001))
        r.emit(exchange(2, 10_003))
        r.emit(exchange(3, 10_003))
        r.emit(exchange(4, 10_002))
        flush()
        assertEquals(
            listOf(
                AppSeen("com.c", "Camera", 2, system = true),
                AppSeen("com.a", "Alpha", 1, system = false),
                AppSeen("com.b", "com.b", 1, system = false),
            ),
            r.controller.appsSeen(),
        )
        assertEquals(r.controller.appsSeen(), r.registry.appsSeen("serial"))
        assertEquals(CaptureMode.All, r.registry.mode("serial"))
    }

    @Test
    fun clearInAllAppsRemovesTheFilteredApps() = runTest {
        val r = rig()
        watchingAll(r)
        r.emit(exchange(1, 10_001))
        r.emit(exchange(2, 10_002))
        flush()
        r.controller.sheet.appFilter = setOf("com.b")
        r.controller.clear(r.controller.sheet)
        r.controller.sheet.appFilter = emptySet()
        assertEquals(listOf(1L), r.controller.sheet.rows.map { it.id })
        r.controller.clear(r.controller.sheet)
        assertTrue(r.controller.sheet.rows.isEmpty())
    }

    @Test
    fun alwaysAllowIsOfferedOnlyForAToolsFirstQuestion() {
        assertTrue(NetConfirm.AgentControl("Claude Code", "tap", null, "Pixel 8", phrase = "tap and type").alwaysAllow)
        assertFalse(NetConfirm.AgentControl("Claude Code", NetConfirm.AgentControl.WHOLE_PHONE_VERB, null, "Pixel 8").alwaysAllow)
        assertFalse(NetConfirm.AgentControl("Claude Code", "run Wi-Fi", null, "Pixel 8", phrase = "run quick actions", everyTime = true).alwaysAllow)
    }
}
