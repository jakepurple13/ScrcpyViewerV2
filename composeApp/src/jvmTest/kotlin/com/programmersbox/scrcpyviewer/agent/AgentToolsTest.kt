package com.programmersbox.scrcpyviewer.agent

import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.agent.tools.FakeAgentAdb
import com.programmersbox.scrcpyviewer.agent.tools.LogcatBuffers
import com.programmersbox.scrcpyviewer.agent.tools.PhoneDeps
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.capture.BodyTap
import com.programmersbox.scrcpyviewer.capture.CompanionStatus
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import com.programmersbox.scrcpyviewer.ui.mirror.network.CaptureRegistry
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeCapture
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeInstaller
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeProbe
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeSetup
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetConfirm
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkController
import com.programmersbox.scrcpyviewer.ui.mirror.network.app
import com.programmersbox.scrcpyviewer.ui.mirror.network.exchange
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.sse.SSE
import io.ktor.client.request.header
import io.ktor.http.HttpHeaders
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.StreamableHttpClientTransport
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDateTime
import java.util.concurrent.Executors
import kotlin.io.path.readText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The MCP tools end to end (MCP agent access, task 5): an SDK client against [AgentServer] with the real tools over a
 * fake capture. The controller lives on its own thread, as on the UI thread.
 */
class AgentToolsTest {
    private val h = AgentHarness()
    private val activity get() = h.activity
    private val downloads get() = h.downloads
    private val controller get() = h.controller
    private val agentServer get() = h.agentServer
    private val transports get() = h.transports
    private val capture get() = h.capture
    private val installer get() = h.installer
    private val setup get() = h.setup
    private var settings: AgentSettings
        get() = h.settings
        set(value) {
            h.settings = value
        }
    private val phone get() = h.phone

    @AfterTest
    fun tearDown() = h.close()

    private fun openWindow() = h.openWindow()

    private suspend fun startServer(): Int = h.start()

    private suspend fun connect(port: Int, name: String): Client = h.connect(port, name)

    private suspend fun until(cond: () -> Boolean) = h.until(cond)

    private suspend fun <T> onUi(block: () -> T): T = h.onUi(block)

    private suspend fun feed(vararg es: Exchange) = h.feed(*es)

    private fun bg(): CoroutineScope = h.bg()

    @Test
    fun listsEveryToolWithASchema(): Unit = runBlocking {
        openWindow()
        val client = connect(startServer(), "claude-code")
        val tools = client.listTools().tools
        assertEquals(AgentToolsImpl.TOOL_NAMES.toSet(), tools.map { it.name }.toSet())
        assertTrue(tools.all { !it.description.isNullOrBlank() })
        val start = tools.first { it.name == "start_capture" }
        assertTrue("apps" in start.inputSchema.properties!!.keys && "mode" in start.inputSchema.properties!!.keys)
        assertTrue("Never install" in client.serverInstructions.orEmpty())
    }

    @Test
    fun offRefusesEveryControlToolWithTheOffCopy(): Unit = runBlocking {
        settings = settings.copy(changeMode = ChangeMode.Ask).withSwitch(AgentSwitch.AllApps, true).withSwitch(AgentSwitch.CaptureControl, false)
        openWindow()
        val client = connect(startServer(), "claude-code")
        val off = AgentToolsImpl.switchOff(AgentSwitch.CaptureControl)
        assertEquals(off, client.call("start_capture", "serial" to "serial", "apps" to listOf("com.a")).error())
        assertEquals(off, client.call("set_apps", "serial" to "serial", "apps" to listOf("com.a")).error())
        assertEquals(off, client.call("set_mode", "serial" to "serial", "mode" to "all").error())
        // Letting go is always allowed, even with Start, stop and pick apps off.
        client.call("stop_capture", "serial" to "serial").ok()
        client.call("set_mode", "serial" to "serial", "mode" to "picked").ok()
        // Reading still works.
        client.call("capture_status", "serial" to "serial").ok()
        assertTrue(onUi { controller.agentApps.value.isEmpty() })
        val refused = activity.events.value.filter { it.refused }
        assertTrue(refused.isNotEmpty() && refused.all { it.tool == "claude-code" })
    }

    @Test
    fun aToolWithItsSwitchOffIsRefusedWithTheSwitchCopy(): Unit = runBlocking {
        settings = settings.withSwitch(AgentSwitch.CaptureRead, false)
        openWindow()
        val client = connect(startServer(), "claude-code")
        assertEquals(
            "\"Read captures\" is off in Scrcpy Vwr Settings › AI › Network. Ask the user to turn it on.",
            client.call("list_requests", "serial" to "serial").error(),
        )
    }

    @Test
    fun stopCaptureWorksWithStartStopAndPickAppsOff(): Unit = runBlocking {
        settings = settings.withSwitch(AgentSwitch.CaptureControl, false)
        openWindow()
        val client = connect(startServer(), "claude-code")
        onUi { controller.agentApps.value }.let { assertTrue(it.isEmpty()) }
        // Hold an app while the switch is on, then turn it off: stop still lets go of it.
        settings = settings.copy(changeMode = ChangeMode.Allow).withSwitch(AgentSwitch.CaptureControl, true)
        client.call("start_capture", "serial" to "serial", "apps" to listOf("com.a")).ok()
        assertEquals(setOf("com.a"), onUi { controller.agentApps.value["claude-code"] })
        settings = settings.withSwitch(AgentSwitch.CaptureControl, false)
        client.call("stop_capture", "serial" to "serial").ok()
        assertTrue(onUi { controller.agentApps.value["claude-code"].orEmpty().isEmpty() })
    }

    @Test
    fun setAppsOnlyDroppingAppsWorksWithStartStopAndPickAppsOff(): Unit = runBlocking {
        settings = settings.copy(changeMode = ChangeMode.Allow).withSwitch(AgentSwitch.CaptureControl, true)
        openWindow()
        val client = connect(startServer(), "claude-code")
        client.call("set_apps", "serial" to "serial", "apps" to listOf("com.a", "com.b")).ok()
        settings = settings.withSwitch(AgentSwitch.CaptureControl, false)
        client.call("set_apps", "serial" to "serial", "apps" to listOf("com.a")).ok()
        assertEquals(setOf("com.a"), onUi { controller.agentApps.value["claude-code"] })
        // Adding is refused with the switch copy.
        assertEquals(
            AgentToolsImpl.switchOff(AgentSwitch.CaptureControl),
            client.call("set_apps", "serial" to "serial", "apps" to listOf("com.a", "com.b")).error(),
        )
        assertEquals(setOf("com.a"), onUi { controller.agentApps.value["claude-code"] })
    }

    @Test
    fun allAppsRefusedWhenItsSwitchIsOff(): Unit = runBlocking {
        settings = settings.copy(changeMode = ChangeMode.Allow).withSwitch(AgentSwitch.AllApps, false)
        openWindow()
        val client = connect(startServer(), "claude-code")
        val copy = AgentToolsImpl.switchOff(AgentSwitch.AllApps)
        assertEquals(copy, client.call("set_mode", "serial" to "serial", "mode" to "all").error())
        assertEquals(copy, client.call("start_capture", "serial" to "serial", "mode" to "all").error())
    }

    @Test
    fun listDevicesListsTheSwitchesThatAreOn(): Unit = runBlocking {
        settings = settings.withSwitch(AgentSwitch.Export, false)
        openWindow()
        val client = connect(startServer(), "claude-code")
        val caps = Json.parseToJsonElement(client.call("list_devices").ok().text).jsonArray.single()
            .jsonObject["capabilities"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertFalse("export" in caps)
        assertTrue("capture_read" in caps)
    }

    @Test
    fun listDevicesSaysTheSessionMode(): Unit = runBlocking {
        settings = settings.copy(sessionMode = SessionMode.Window)
        openWindow()
        val client = connect(startServer(), "claude-code")
        val mode = Json.parseToJsonElement(client.call("list_devices").ok().text).jsonArray.single()
            .jsonObject["sessionMode"]!!.jsonPrimitive.content
        assertEquals("window", mode)
    }

    @Test
    fun aRefusedCallIsInTheActivityList(): Unit = runBlocking {
        settings = settings.withSwitch(AgentSwitch.CaptureRead, false)
        openWindow()
        val client = connect(startServer(), "claude-code")
        client.call("list_requests", "serial" to "serial").error()
        val e = activity.events.value.last()
        assertTrue(e.refused)
        assertTrue(e.summary.startsWith("Refused: \"Read captures\" is off"), e.summary)
    }

    @Test
    fun askPromptsOnceThenLaterCallsGoThrough(): Unit = runBlocking {
        openWindow()
        val client = connect(startServer(), "claude-code")
        val pending = bg().async { client.call("start_capture", "serial" to "serial", "apps" to listOf("com.a")) }
        until { controller.confirm is NetConfirm.AgentControl }
        assertEquals("Let Claude Code control capture?", onUi { controller.confirm?.title })
        onUi { controller.allowAgentControl(controller.confirm!!) }
        val started = pending.await().ok().obj
        assertEquals("Watching com.a on serial.", started["message"]!!.jsonPrimitive.content)
        assertEquals(setOf("com.a"), onUi { controller.agentApps.value["claude-code"] })
        until { controller.session is com.programmersbox.scrcpyviewer.capture.SessionState.Watching }

        // No new prompt for the rest of the window's life.
        client.call("set_apps", "serial" to "serial", "apps" to listOf("com.a", "com.b")).ok()
        assertNull(onUi { controller.confirm })
        assertEquals(setOf("com.a", "com.b"), onUi { controller.agentApps.value["claude-code"] })
        // The user's views never changed.
        assertNull(onUi { controller.sheet.app })
    }

    @Test
    fun aSwitchTurnedOffWhileAskWaitsRefusesAfterAllow(): Unit = runBlocking {
        openWindow()
        val client = connect(startServer(), "claude-code")
        settings = settings.copy(changeMode = ChangeMode.Ask).withSwitch(AgentSwitch.CaptureControl, true)
        val pending = bg().async { client.call("start_capture", "serial" to "serial", "apps" to listOf("com.a")) }
        until { controller.confirm is NetConfirm.AgentControl }
        settings = settings.withSwitch(AgentSwitch.CaptureControl, false)
        onUi { controller.allowAgentControl(controller.confirm!!) }
        val refused = pending.await().error()
        assertTrue("\"Start, stop and pick apps\" is off" in refused || "is off in Scrcpy Vwr Settings" in refused, refused)
        assertTrue(onUi { controller.agentApps.value.isEmpty() })
    }

    @Test
    fun allAppsTurnedOffWhileAskWaitsRefusesAfterAllow(): Unit = runBlocking {
        openWindow()
        val client = connect(startServer(), "claude-code")
        settings = settings.copy(changeMode = ChangeMode.Ask).withSwitch(AgentSwitch.CaptureControl, true).withSwitch(AgentSwitch.AllApps, true)
        val pending = bg().async { client.call("start_capture", "serial" to "serial", "mode" to "all") }
        until { controller.confirm is NetConfirm.AgentControl }
        settings = settings.withSwitch(AgentSwitch.AllApps, false)
        onUi { controller.allowAgentControl(controller.confirm!!) }
        val refused = pending.await().error()
        assertTrue("is off in Scrcpy Vwr Settings" in refused, refused)
        assertTrue(onUi { controller.agentsHoldingAll.isEmpty() })
    }

    @Test
    fun stopWhileAskWaitsSaysStopNotTakeBack(): Unit = runBlocking {
        openWindow()
        val client = connect(startServer(), "claude-code")
        settings = settings.copy(changeMode = ChangeMode.Ask).withSwitch(AgentSwitch.CaptureControl, true)
        val pending = bg().async { client.call("start_capture", "serial" to "serial", "apps" to listOf("com.a")) }
        until { controller.confirm is NetConfirm.AgentControl }
        val prompt = onUi { controller.confirm as NetConfirm.AgentControl }
        onUi { controller.stop() }
        onUi { controller.allowAgentControl(prompt) }
        val refused = pending.await().error()
        assertTrue("stopped capture" in refused && "while this call was waiting" in refused, refused)
        assertFalse("took back" in refused, refused)
    }

    @Test
    fun dontAllowRefusesAndASecondCallDoesNotAskAgain(): Unit = runBlocking {
        openWindow()
        val client = connect(startServer(), "claude-code")
        val pending = bg().async { client.call("start_capture", "serial" to "serial", "apps" to listOf("com.a")) }
        until { controller.confirm is NetConfirm.AgentControl }
        onUi { controller.denyAgentControl(controller.confirm!!) }
        val first = pending.await().error()
        assertTrue("didn't allow Claude Code" in first, first)
        val second = client.call("start_capture", "serial" to "serial", "apps" to listOf("com.a")).error()
        assertEquals(first, second)
        assertNull(onUi { controller.confirm })
        assertTrue(onUi { controller.agentApps.value.isEmpty() })
    }

    @Test
    fun allAppsNeedsTheSettingAndAsksOnlyUnderAskMe(): Unit = runBlocking {
        settings = settings.copy(changeMode = ChangeMode.Allow).withSwitch(AgentSwitch.AllApps, false).withSwitch(AgentSwitch.CaptureControl, true)
        openWindow()
        val client = connect(startServer(), "claude-code")
        val off = client.call("set_mode", "serial" to "serial", "mode" to "all").error()
        assertEquals(AgentToolsImpl.switchOff(AgentSwitch.AllApps), off)
        assertEquals(CaptureMode.Picked, onUi { controller.mode })

        // Allow + switch on: no click.
        settings = settings.withSwitch(AgentSwitch.AllApps, true)
        val all = client.call("set_mode", "serial" to "serial", "mode" to "all").ok().obj
        assertEquals("Watching every app on serial.", all["message"]!!.jsonPrimitive.content)
        assertEquals(CaptureMode.All, onUi { controller.mode })
        assertNull(onUi { controller.confirm })

        // Back to picked: the agent let go, the user's Picked apps returns.
        client.call("set_mode", "serial" to "serial", "mode" to "picked").ok()
        assertEquals(CaptureMode.Picked, onUi { controller.mode })

        // Ask me + switch on, no grant yet: one prompt naming the whole phone; its Allow covers both.
        settings = settings.copy(changeMode = ChangeMode.Ask).withSwitch(AgentSwitch.CaptureControl, true)
        val pending = bg().async { client.call("start_capture", "serial" to "serial", "mode" to "all") }
        until { controller.confirm is NetConfirm.AgentControl }
        val prompt = onUi { controller.confirm as NetConfirm.AgentControl }
        assertTrue("Claude Code wants to watch every app on Galaxy A15." in prompt.message, prompt.message)
        onUi { controller.allowAgentControl(prompt) }
        pending.await().ok()
        assertNull(onUi { controller.confirm })
        assertEquals(CaptureMode.All, onUi { controller.mode })

        // With the grant, a later All apps asks "Watch every app?" alone.
        client.call("set_mode", "serial" to "serial", "mode" to "picked").ok()
        val later = bg().async { client.call("set_mode", "serial" to "serial", "mode" to "all") }
        until { controller.confirm is NetConfirm.WholePhone }
        onUi { controller.confirmWholePhone() }
        later.await().ok()
        assertEquals(CaptureMode.All, onUi { controller.mode })
    }

    @Test
    fun releasingNeverAsksAndNeverStartsCapture(): Unit = runBlocking {
        settings = settings.copy(changeMode = ChangeMode.Allow).withSwitch(AgentSwitch.CaptureControl, true)
        openWindow()
        val client = connect(startServer(), "claude-code")
        client.call("start_capture", "serial" to "serial", "apps" to listOf("com.a", "com.b")).ok()
        until { controller.session is com.programmersbox.scrcpyviewer.capture.SessionState.Watching }
        // Ask me without a grant (Allow grants nothing), in a Don't allow minute: letting go still goes through.
        settings = settings.copy(changeMode = ChangeMode.Ask).withSwitch(AgentSwitch.CaptureControl, true)
        val pending = bg().async { client.call("start_capture", "serial" to "serial", "apps" to listOf("com.c")) }
        until { controller.confirm is NetConfirm.AgentControl }
        onUi { controller.denyAgentControl(controller.confirm!!) }
        pending.await().error()
        client.call("set_apps", "serial" to "serial", "apps" to listOf("com.a")).ok()
        assertEquals(setOf("com.a"), onUi { controller.agentApps.value["claude-code"] })
        client.call("set_mode", "serial" to "serial", "mode" to "picked").ok()
        assertNull(onUi { controller.confirm })

        // A shrinking list never starts a capture the user stopped.
        onUi { controller.stop() }
        until { capture.stops == 1 }
        val starts = capture.starts.size
        controller.setAgentApps("claude-code", setOf("com.a", "com.b"), start = false)
        client.call("set_apps", "serial" to "serial", "apps" to listOf("com.b")).ok()
        assertEquals(setOf("com.b"), onUi { controller.agentApps.value["claude-code"] })
        client.call("stop_capture", "serial" to "serial").ok()
        assertEquals(starts, capture.starts.size)
        assertNull(onUi { controller.confirm })
    }

    @Test
    fun everySuccessfulCallOnADeviceShowsInItsBanner(): Unit = runBlocking {
        openWindow()
        val port = startServer()
        val client = connect(port, "claude-code")
        assertTrue(onUi { controller.agentRecent.isEmpty() })
        client.call("capture_status", "serial" to "serial").ok()
        assertEquals(listOf("claude-code"), onUi { controller.agentRecent })
        // A refused call doesn't count as reading.
        settings = settings.copy(changeMode = ChangeMode.Ask).withSwitch(AgentSwitch.CaptureControl, false)
        connect(port, "codex").call("start_capture", "serial" to "serial", "apps" to listOf("com.a")).error()
        assertEquals(listOf("claude-code"), onUi { controller.agentRecent })
    }

    @Test
    fun theUsersAllAppsStaysWhenAnAgentAsksForPicked(): Unit = runBlocking {
        settings = settings.copy(changeMode = ChangeMode.Allow).withSwitch(AgentSwitch.CaptureControl, true)
        openWindow()
        val client = connect(startServer(), "claude-code")
        onUi { controller.requestMode(CaptureMode.All) }
        onUi { controller.confirmWholePhone() }
        val r = client.call("set_mode", "serial" to "serial", "mode" to "picked").ok().obj
        assertEquals("The user chose All apps; it stays on.", r["message"]!!.jsonPrimitive.content)
        assertEquals(CaptureMode.All, onUi { controller.mode })
    }

    @Test
    fun clearAndSaveRefusedWhenTheSwitchIsOff(): Unit = runBlocking {
        settings = settings.copy(changeMode = ChangeMode.Allow).withSwitch(AgentSwitch.ClearSave, false).withSwitch(AgentSwitch.CaptureControl, true)
        openWindow()
        val client = connect(startServer(), "claude-code")
        val copy = AgentToolsImpl.switchOff(AgentSwitch.ClearSave)
        assertEquals(copy, client.call("clear_capture", "serial" to "serial").error())
        assertEquals(copy, client.call("save_har", "serial" to "serial").error())
        assertTrue(Files.list(downloads).use { it.count() } == 0L)
    }

    @Test
    fun clearAndSaveFollowOnlyTheirSwitchButHonourDontAllow(): Unit = runBlocking {
        settings = settings.copy(changeMode = ChangeMode.Ask).withSwitch(AgentSwitch.ClearSave, true).withSwitch(AgentSwitch.CaptureControl, false)
        openWindow()
        val client = connect(startServer(), "claude-code")
        // Start, stop and pick apps off doesn't refuse them.
        client.call("clear_capture", "serial" to "serial").ok()
        client.call("save_har", "serial" to "serial").ok()
        // Ask me: no prompt for them.
        settings = settings.copy(changeMode = ChangeMode.Ask).withSwitch(AgentSwitch.CaptureControl, true)
        client.call("clear_capture", "serial" to "serial").ok()
        client.call("save_har", "serial" to "serial").ok()
        assertNull(onUi { controller.confirm })
        // A tool the user just refused stays refused for the minute.
        val pending = bg().async { client.call("start_capture", "serial" to "serial", "apps" to listOf("com.a")) }
        until { controller.confirm is NetConfirm.AgentControl }
        onUi { controller.denyAgentControl(controller.confirm!!) }
        pending.await().error()
        assertTrue("didn't allow" in client.call("clear_capture", "serial" to "serial").error())
        assertTrue("didn't allow" in client.call("save_har", "serial" to "serial").error())
        assertNull(onUi { controller.confirm })
    }

    @Test
    fun twoToolsKeepTheirOwnWatchLists(): Unit = runBlocking {
        settings = settings.copy(changeMode = ChangeMode.Allow).withSwitch(AgentSwitch.CaptureControl, true)
        openWindow()
        val port = startServer()
        val claude = connect(port, "claude-code")
        val codex = connect(port, "codex")
        claude.call("start_capture", "serial" to "serial", "apps" to listOf("com.a")).ok()
        codex.call("start_capture", "serial" to "serial", "apps" to listOf("com.b")).ok()
        until { controller.session is com.programmersbox.scrcpyviewer.capture.SessionState.Watching }
        val stopped = codex.call("stop_capture", "serial" to "serial").ok().obj
        assertTrue("keeps running" in stopped["message"]!!.jsonPrimitive.content, stopped.toString())
        assertEquals(mapOf("claude-code" to setOf("com.a")), onUi { controller.agentApps.value })
        assertEquals(0, capture.stops)
        val status = claude.call("capture_status", "serial" to "serial").ok().obj
        assertEquals(listOf("com.a"), status["yourApps"]!!.jsonArray.map { it.jsonPrimitive.content })
        // A second session of the same tool shares its list.
        val claude2 = connect(port, "claude-code")
        val status2 = claude2.call("capture_status", "serial" to "serial").ok().obj
        assertEquals(listOf("com.a"), status2["yourApps"]!!.jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun stopCaptureReportsTheStatusAfterTheStop(): Unit = runBlocking {
        settings = settings.copy(changeMode = ChangeMode.Allow).withSwitch(AgentSwitch.CaptureControl, true)
        openWindow()
        val client = connect(startServer(), "claude-code")
        client.call("start_capture", "serial" to "serial", "apps" to listOf("com.a")).ok()
        until { controller.session is com.programmersbox.scrcpyviewer.capture.SessionState.Watching }
        val stopped = client.call("stop_capture", "serial" to "serial").ok().obj
        assertTrue("Capture stops" in stopped["message"]!!.jsonPrimitive.content, stopped.toString())
        assertEquals("idle", stopped["status"]!!.jsonObject["state"]!!.jsonPrimitive.content)
    }

    @Test
    fun stopCaptureSaysStoppingWhileThePhoneHasNotStoppedYet(): Unit = runBlocking {
        settings = settings.copy(changeMode = ChangeMode.Allow).withSwitch(AgentSwitch.CaptureControl, true)
        openWindow()
        val client = connect(startServer(), "claude-code")
        client.call("start_capture", "serial" to "serial", "apps" to listOf("com.a")).ok()
        until { controller.session is com.programmersbox.scrcpyviewer.capture.SessionState.Watching }
        capture.hangStop = true
        val stopped = client.call("stop_capture", "serial" to "serial").ok().obj
        assertEquals("stopping", stopped["status"]!!.jsonObject["state"]!!.jsonPrimitive.content)
    }

    @Test
    fun noMirrorWindowAnswersWithWhatTheUserMustDo(): Unit = runBlocking {
        settings = settings.copy(changeMode = ChangeMode.Allow).withSwitch(AgentSwitch.CaptureControl, true)
        val client = connect(startServer(), "claude-code")
        val copy = "No mirror window is open for serial. Ask the user to open it."
        assertEquals(copy, client.call("start_capture", "serial" to "serial", "apps" to listOf("com.a")).error())
        assertEquals(copy, client.call("list_requests", "serial" to "serial").error())
        val devices = Json.parseToJsonElement(client.call("list_devices").ok().text).jsonArray
        assertFalse(devices.single().jsonObject["mirrorWindowOpen"]!!.jsonPrimitive.boolean)
    }

    @Test
    fun aMissingCompanionIsTheUsersToInstall(): Unit = runBlocking {
        settings = settings.copy(changeMode = ChangeMode.Allow).withSwitch(AgentSwitch.CaptureControl, true)
        installer.current = CompanionStatus.Missing
        openWindow()
        val client = connect(startServer(), "claude-code")
        val e = client.call("start_capture", "serial" to "serial", "apps" to listOf("com.a")).error()
        assertTrue("press Install" in e && "never install it yourself" in e, e)
        assertTrue(onUi { controller.agentApps.value.isEmpty() })
    }

    @Test
    fun aStartWaitingOnAnotherVpnSaysSo(): Unit = runBlocking {
        settings = settings.copy(changeMode = ChangeMode.Allow).withSwitch(AgentSwitch.CaptureControl, true)
        setup.vpn = "WireGuard"
        openWindow()
        val client = connect(startServer(), "claude-code")
        val r = client.call("start_capture", "serial" to "serial", "apps" to listOf("com.a")).ok().obj
        val message = r["message"]!!.jsonPrimitive.content
        assertTrue(message.startsWith("Waiting for the user to confirm on the phone's mirror window"), message)
        assertIs<NetConfirm.OtherVpn>(onUi { controller.confirm })
    }

    @Test
    fun clearDeletesOnlyRowsOfAppsNoOneElseWatches(): Unit = runBlocking {
        settings = settings.copy(changeMode = ChangeMode.Allow).withSwitch(AgentSwitch.CaptureControl, true)
        openWindow()
        val client = connect(startServer(), "claude-code")
        client.call("start_capture", "serial" to "serial", "apps" to listOf("com.b")).ok()
        until { controller.session is com.programmersbox.scrcpyviewer.capture.SessionState.Watching }
        feed(exchange(1, 10_002), exchange(2, 10_002))
        val r = client.call("clear_capture", "serial" to "serial").ok().obj
        assertEquals(2, r["removed"]!!.jsonPrimitive.int)
        assertFalse(r["keptForOthers"]!!.jsonPrimitive.boolean)
        assertNull(onUi { controller.exchange(1) })
    }

    @Test
    fun clearKeepsRowsAUserViewAlsoWatchesAndHidesThemFromTheAgent(): Unit = runBlocking {
        settings = settings.copy(changeMode = ChangeMode.Allow).withSwitch(AgentSwitch.CaptureControl, true)
        openWindow()
        val client = connect(startServer(), "claude-code")
        onUi { controller.sheet.app = app("com.a") }
        client.call("start_capture", "serial" to "serial", "apps" to listOf("com.a", "com.b")).ok()
        until { controller.session is com.programmersbox.scrcpyviewer.capture.SessionState.Watching }
        feed(exchange(1, 10_001), exchange(2, 10_002), exchange(3, 10_001))
        val r = client.call("clear_capture", "serial" to "serial").ok().obj
        assertEquals(1, r["removed"]!!.jsonPrimitive.int)
        assertTrue(r["keptForOthers"]!!.jsonPrimitive.boolean)
        // The user's rows are still there for the user ...
        assertEquals(listOf(1L, 3L), onUi { controller.sheet.appRows.map { it.id } })
        // ... and the agent no longer sees them.
        val rows = client.call("list_requests", "serial" to "serial").ok().obj["rows"]!!.jsonArray
        assertTrue(rows.isEmpty(), rows.toString())
        assertTrue("No request 1" in client.call("get_request", "serial" to "serial", "id" to 1).error())
        // Newer rows show again.
        feed(exchange(4, 10_001))
        val after = client.call("list_requests", "serial" to "serial").ok().obj["rows"]!!.jsonArray
        assertEquals(listOf(4L), after.map { it.jsonObject["id"]!!.jsonPrimitive.long })
    }

    @Test
    fun saveHarWritesAMaskedFileToDownloads(): Unit = runBlocking {
        settings = settings.copy(changeMode = ChangeMode.Allow).withSwitch(AgentSwitch.CaptureControl, true)
        openWindow()
        val client = connect(startServer(), "claude-code")
        client.call("start_capture", "serial" to "serial", "apps" to listOf("com.a")).ok()
        until { controller.session is com.programmersbox.scrcpyviewer.capture.SessionState.Watching }
        feed(exchange(1, 10_001, url = "https://api.example.com/v1?token=abc123").copy(requestHeaders = listOf("Authorization" to "Bearer sekrit")))
        val saved = client.call("save_har", "serial" to "serial", "apps" to listOf("com.a")).ok().obj
        val path = Path.of(saved["path"]!!.jsonPrimitive.content)
        assertEquals(downloads.resolve("a-20261201-103005.har"), path)
        assertEquals(1, saved["entries"]!!.jsonPrimitive.int)
        val har = path.readText()
        assertTrue("\"entries\"" in har)
        assertFalse("sekrit" in har)
        assertFalse("abc123" in har)
        // A second save the same second doesn't overwrite.
        val again = client.call("save_har", "serial" to "serial", "apps" to listOf("com.a")).ok().obj
        assertEquals(downloads.resolve("a-20261201-103005-2.har").toString(), again["path"]!!.jsonPrimitive.content)
        val all = client.call("save_har", "serial" to "serial").ok().obj
        assertTrue(all["path"]!!.jsonPrimitive.content.endsWith("capture-20261201-103005.har"))
    }

    @Test
    fun everyCallIsLoggedWithoutHeaderValuesOrBodies(): Unit = runBlocking {
        settings = settings.copy(changeMode = ChangeMode.Allow).withSwitch(AgentSwitch.CaptureControl, true)
        openWindow()
        val client = connect(startServer(), "claude-code")
        client.call("start_capture", "serial" to "serial", "apps" to listOf("com.a")).ok()
        until { controller.session is com.programmersbox.scrcpyviewer.capture.SessionState.Watching }
        val body = BodyTap().also { it.append("BODY-SECRET".toByteArray(), 0, 11) }
        feed(
            exchange(1, 10_001, url = "https://api.example.com/v1?token=abc123")
                .copy(requestHeaders = listOf("Authorization" to "Bearer sekrit", "X-Trace" to "trace-value"), responseBody = body),
        )
        val calls = listOf(
            "list_devices" to arrayOf<Pair<String, Any?>>(),
            "capture_status" to arrayOf("serial" to "serial"),
            "apps_seen" to arrayOf("serial" to "serial"),
            "list_requests" to arrayOf("serial" to "serial", "text" to "abc123"),
            "get_request" to arrayOf("serial" to "serial", "id" to 1),
            "wait_for_request" to arrayOf("serial" to "serial", "since_id" to 0, "timeout_s" to 1),
            "export_curl" to arrayOf("serial" to "serial", "id" to 1),
            "export_mosquitto_pub" to arrayOf("serial" to "serial", "id" to 1),
            "set_apps" to arrayOf("serial" to "serial", "apps" to listOf("com.a")),
            "save_har" to arrayOf("serial" to "serial"),
            "clear_capture" to arrayOf("serial" to "serial"),
            "set_mode" to arrayOf("serial" to "serial", "mode" to "picked"),
            "stop_capture" to arrayOf("serial" to "serial"),
        )
        val before = activity.events.value.size
        for ((name, args) in calls) client.call(name, *args)
        val logged = activity.events.value.drop(before)
        assertEquals(calls.map { it.first }, logged.map { it.call })
        assertTrue(logged.all { it.tool == "claude-code" })
        val text = logged.joinToString("\n") { it.summary }
        for (secret in listOf("sekrit", "trace-value", "BODY-SECRET", "abc123", "token")) {
            assertFalse(secret in text, "\"$secret\" in activity: $text")
        }
    }

    @Test
    fun emptyAppsWithNothingWatchedIsANoOpWithoutAPrompt(): Unit = runBlocking {
        openWindow()
        val client = connect(startServer(), "claude-code")
        val reply = client.call("set_apps", "serial" to "serial", "apps" to listOf<String>()).ok().obj
        assertEquals("You watch no apps on serial now.", reply["message"]!!.jsonPrimitive.content)
        assertNull(onUi { controller.confirm })
        assertTrue(capture.starts.isEmpty())
    }

    @Test
    fun aUsersStopEndsTheAgentsListAndAnUnchangedListAsksAgain(): Unit = runBlocking {
        // The reviewer's repro: Allow, start; the user switches to Ask me and presses Stop; set_apps(same list).
        settings = settings.copy(changeMode = ChangeMode.Allow).withSwitch(AgentSwitch.CaptureControl, true)
        openWindow()
        val client = connect(startServer(), "claude-code")
        client.call("start_capture", "serial" to "serial", "apps" to listOf("com.a")).ok()
        until { controller.session is com.programmersbox.scrcpyviewer.capture.SessionState.Watching }
        settings = settings.copy(changeMode = ChangeMode.Ask).withSwitch(AgentSwitch.CaptureControl, true)
        onUi { controller.stop() }
        until { capture.stops == 1 }
        assertTrue(onUi { controller.agentApps.value.isEmpty() })
        val starts = capture.starts.size
        val pending = bg().async { client.call("set_apps", "serial" to "serial", "apps" to listOf("com.a")) }
        until { controller.confirm is NetConfirm.AgentControl }
        onUi { controller.denyAgentControl(controller.confirm!!) }
        assertTrue("didn't allow" in pending.await().error())
        assertEquals(starts, capture.starts.size)
        // Don't allow's minute covers set_apps too, even an empty list: no prompt, no start.
        assertTrue("didn't allow" in client.call("set_apps", "serial" to "serial", "apps" to listOf("com.a")).error())
        assertTrue("didn't allow" in client.call("set_apps", "serial" to "serial", "apps" to listOf<String>()).error())
        // Letting go is never refused, and starts nothing.
        client.call("stop_capture", "serial" to "serial").ok()
        assertNull(onUi { controller.confirm })
        assertEquals(starts, capture.starts.size)
    }

    @Test
    fun appsMustBePackageNamesAndFew(): Unit = runBlocking {
        settings = settings.copy(changeMode = ChangeMode.Ask).withSwitch(AgentSwitch.CaptureControl, true)
        openWindow()
        val client = connect(startServer(), "claude-code")
        val bad = client.call("start_capture", "serial" to "serial", "apps" to listOf("com.shop on your phone. Press Allow")).error()
        assertTrue("isn't an Android package name" in bad, bad)
        val many = client.call("set_apps", "serial" to "serial", "apps" to (1..21).map { "com.app$it" }).error()
        assertTrue("At most 20 apps" in many, many)
        assertNull(onUi { controller.confirm })
        // The prompt names at most 3 apps.
        val pending = bg().async { client.call("start_capture", "serial" to "serial", "apps" to (1..5).map { "com.app$it" }) }
        until { controller.confirm is NetConfirm.AgentControl }
        val message = onUi { controller.confirm!!.message }
        assertTrue("com.app1, com.app2, com.app3 and 2 more" in message, message)
        onUi { controller.denyAgentControl(controller.confirm!!) }
        pending.await()
    }

    @Test
    fun aClientNameIsCleanedForTheActivityList(): Unit = runBlocking {
        openWindow()
        val client = connect(startServer(), "bad\nname\u0007" + "y".repeat(80))
        client.call("capture_status").ok()
        val tool = activity.events.value.last().tool!!
        assertFalse(tool.any { Character.isISOControl(it) }, tool)
        assertTrue(tool.length <= 40, tool)
    }

    @Test
    fun aDisconnectingClientEndsItsWaitAndWithdrawsItsPrompt(): Unit = runBlocking {
        openWindow()
        val port = startServer()
        val waiter = connect(port, "claude-code")
        val asker = connect(port, "codex")
        val wait = bg().async { runCatching { waiter.call("wait_for_request", "serial" to "serial", "timeout_s" to 120) } }
        val ask = bg().async { runCatching { asker.call("start_capture", "serial" to "serial", "apps" to listOf("com.a")) } }
        until { controller.confirm is NetConfirm.AgentControl && agentServer.liveCalls.get() == 2 }
        transports.getValue(asker).terminateSession()
        asker.close()
        until { controller.confirm == null }
        transports.getValue(waiter).terminateSession()
        waiter.close()
        withTimeout(10_000) { while (agentServer.liveCalls.get() != 0) delay(10) }
        withTimeout(10_000) { wait.await(); ask.await() }
        // The withdrawn prompt granted nothing.
        assertTrue(onUi { controller.agentApps.value.isEmpty() })
    }

    @Test
    fun badArgumentsAreErrorsNotCrashes(): Unit = runBlocking {
        openWindow()
        val client = connect(startServer(), "claude-code")
        assertTrue("mode must be" in client.call("set_mode", "serial" to "serial", "mode" to "everything").error())
        assertTrue("Unknown kind" in client.call("list_requests", "serial" to "serial", "kinds" to listOf("smtp")).error())
        assertTrue("Pass id" in client.call("get_request", "serial" to "serial").error())
        // With one mirror window open, serial may be left out.
        client.call("capture_status").ok()
    }

    /** A harness whose phone tools see [h]'s phone attached, answering adb with [adb]. */
    private fun phoneHarness(adb: FakeAgentAdb = FakeAgentAdb()): AgentHarness = AgentHarness(
        PhoneDeps(adb, { listOf(phone) }, null, { Path.of("") }, { Path.of("") }, { emptyList() }, LogcatBuffers { null }),
        settings,
    )

    private fun AgentToolsImpl.Gated.refusal(): String =
        assertIs<AgentToolsImpl.Reply.Refused>(assertIs<AgentToolsImpl.Gated.Stop>(this).reply).message

    /** A call by Claude Code naming the phone, made directly on this harness's tools. */
    private fun AgentHarness.call(): AgentToolsImpl.Call = tools.Call(
        "claude-code", JsonObject(mapOf("serial" to JsonPrimitive("serial"))), AgentSessionContext(activity, Instant::now),
    )

    @Test
    fun switchOffBeforeWindowCheck(): Unit = runBlocking {
        val p = phoneHarness()
        try {
            p.settings = p.settings.copy(changeMode = ChangeMode.Allow).withSwitch(AgentSwitch.CaptureControl, false)
            p.start()
            // No window and the switch off: the switch is named first (spec 6.3).
            assertEquals(
                AgentToolsImpl.switchOff(AgentSwitch.CaptureControl),
                p.call().change(AgentSwitch.CaptureControl, "start watching").refusal(),
            )
            p.settings = p.settings.withSwitch(AgentSwitch.CaptureControl, true)
            assertEquals(
                PermissionGate.noWindow("serial"),
                p.call().change(AgentSwitch.CaptureControl, "start watching").refusal(),
            )
        } finally {
            p.close()
        }
    }

    @Test
    fun allowStillNeedsTheWindow(): Unit = runBlocking {
        val p = phoneHarness()
        try {
            p.settings = p.settings.copy(changeMode = ChangeMode.Allow)
            p.start()
            assertEquals(
                PermissionGate.noWindow("serial"),
                p.call().change(AgentSwitch.CaptureControl, "start watching").refusal(),
            )
            p.openWindow()
            assertEquals("serial", assertIs<AgentToolsImpl.Gated.Go>(p.call().change(AgentSwitch.CaptureControl, "start watching")).serial)
            assertNull(p.onUi { p.controller.confirm })
        } finally {
            p.close()
        }
    }

    @Test
    fun changeAsksWithTheSwitchsPhrase(): Unit = runBlocking {
        val p = phoneHarness()
        try {
            p.start()
            p.openWindow()
            val ask = p.bg().async { p.call().change(AgentSwitch.CaptureControl, "start watching") }
            p.until { p.controller.confirm is NetConfirm.AgentControl }
            assertEquals("Let Claude Code control capture?", p.onUi { p.controller.confirm!!.title })
            p.onUi { p.controller.allowAgentControl(p.controller.confirm!!) }
            assertIs<AgentToolsImpl.Gated.Go>(withTimeout(10_000) { ask.await() })
        } finally {
            p.close()
        }
    }

    @Test
    fun onlyChangesSwitchesGoThroughTheGate(): Unit = runBlocking {
        val p = phoneHarness()
        try {
            p.start()
            p.openWindow()
            assertFailsWith<IllegalArgumentException> { p.call().change(AgentSwitch.LogcatRead, "read") }
            assertFailsWith<IllegalArgumentException> { p.call().confirmEveryTime(AgentSwitch.Screenshots, "look") }
            assertNull(p.onUi { p.controller.confirm })
        } finally {
            p.close()
        }
    }

    @Test
    fun changeSwitchesHaveAPromptPhrase() {
        for (s in AgentSwitch.entries) {
            if (s.kind == SwitchKind.Changes) assertFalse(s.promptPhrase.isNullOrBlank(), s.name) else assertNull(s.promptPhrase, s.name)
        }
        assertEquals(PermissionGate.CAPTURE_PHRASE, AgentSwitch.CaptureControl.promptPhrase)
        assertEquals(PermissionGate.CAPTURE_PHRASE, AgentSwitch.AllApps.promptPhrase)
    }

    @Test
    fun deviceSizePrefersTheOverrideAndIsCached(): Unit = runBlocking {
        val adb = FakeAgentAdb("wm size" to "Physical size: 1080x2340\nOverride size: 720x1560\n")
        val p = phoneHarness(adb)
        try {
            p.start()
            assertEquals(IntSize(720, 1560), p.tools.deviceSize("serial"))
            assertEquals(IntSize(720, 1560), p.tools.deviceSize("serial"))
            assertEquals(listOf("wm size"), adb.commands)
        } finally {
            p.close()
        }
        val q = phoneHarness(FakeAgentAdb("wm size" to "Physical size: 1080x2340\n"))
        try {
            q.start()
            assertEquals(IntSize(1080, 2340), q.tools.deviceSize("serial"))
        } finally {
            q.close()
        }
    }
}
