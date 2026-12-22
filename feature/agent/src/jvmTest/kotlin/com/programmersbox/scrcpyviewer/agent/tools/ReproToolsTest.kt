package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.ChangeLevel
import com.programmersbox.scrcpyviewer.agent.ChangeMode
import com.programmersbox.scrcpyviewer.agent.PermissionGate
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.defaultLevel
import com.programmersbox.scrcpyviewer.agent.error
import com.programmersbox.scrcpyviewer.agent.mode
import com.programmersbox.scrcpyviewer.agent.obj
import com.programmersbox.scrcpyviewer.agent.ok
import com.programmersbox.scrcpyviewer.agent.withLevel
import com.programmersbox.scrcpyviewer.repro.ReproKeepers
import com.programmersbox.scrcpyviewer.repro.ReproPart
import com.programmersbox.scrcpyviewer.repro.auto.ReproRequest
import com.programmersbox.scrcpyviewer.repro.auto.ReproSaves
import com.programmersbox.scrcpyviewer.repro.auto.SavedRepro
import com.programmersbox.scrcpyviewer.state.ReproSettings
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetConfirm
import io.modelcontextprotocol.kotlin.sdk.client.Client
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReproToolsTest {
    private var harness: AgentHarness? = null

    @AfterTest
    fun tearDown() {
        harness?.close()
    }

    private val device = Device("serial", DeviceState.Device, "device", "Pixel", "p", 1, false)
    private val mirror = FakeAgentMirror(open = mutableSetOf("serial"), modelName = "Galaxy A15")
    private val settings = MutableStateFlow(ReproSettings(hideTypedText = false))
    private val keepers = ReproKeepers(settings, CoroutineScope(Dispatchers.Unconfined))
    private val dir = Files.createTempDirectory("repro-tool")
    private val requests = CopyOnWriteArrayList<ReproRequest>()
    private val saves = ReproSaves(keepers, settings, captures = null) { r ->
        requests += r
        val f = dir.resolve("repro-${requests.size}.vwrrepro").also { Files.writeString(it, "zip") }
        SavedRepro(f, r.ticked, mapOf(ReproPart.Network to "The Network tab isn't capturing"), 3)
    }

    private suspend fun client(
        mode: ChangeMode = ChangeMode.Allow,
        window: Boolean = true,
        configure: (AgentSettings) -> AgentSettings = { it },
    ): Client {
        if (window) keepers.open("serial", { "Galaxy A15" }) { null }
        val h = AgentHarness(
            PhoneDeps(
                FakeAgentAdb(), { listOf(device) }, null, { Path.of("") }, { Path.of("") }, { emptyList() }, LogcatBuffers { null },
                mirror = mirror, repros = saves,
            ),
        ).also { harness = it }
        h.settings = configure(h.settings.mode(mode))
        val port = h.start()
        h.openWindow()
        return h.connect(port, "claude-code")
    }

    private val h get() = harness!!

    @Test
    fun savesTheOpenWindowsRepro(): Unit = runBlocking {
        val r = client().call("save_repro", "note" to "checkout hangs").ok().obj
        val file = Path.of(r["file"]!!.jsonPrimitive.content)
        assertTrue(Files.exists(file) && file.toString().endsWith(".vwrrepro"), "$file")
        assertEquals("checkout hangs", requests.single().note)
        assertEquals("The Network tab isn't capturing", (r["skipped"] as kotlinx.serialization.json.JsonObject)["Network"]!!.jsonPrimitive.content)
        assertTrue((r["parts"] as JsonArray).isNotEmpty())
    }

    @Test
    fun typedTextIsAlwaysHidden(): Unit = runBlocking {
        client().call("save_repro").ok()
        assertTrue(requests.single().settings.hideTypedText)
    }

    @Test
    fun includeNarrowsTheParts(): Unit = runBlocking {
        client().call("save_repro", "include" to listOf("logcat", "screenshot")).ok()
        assertEquals(setOf(ReproPart.Logcat, ReproPart.Screenshot), requests.single().ticked)
    }

    @Test
    fun anEmptyIncludeIsRefused(): Unit = runBlocking {
        val e = client().call("save_repro", "include" to emptyList<String>()).error()
        assertTrue("include is empty" in e && "video" in e, e)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun noWindowIsRefused(): Unit = runBlocking {
        val e = client(window = false).call("save_repro").error()
        // A background session never keeps a repro: the agent is told to ask for the window, not start_session.
        assertEquals(PermissionGate.noWindow("serial"), e)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun bugReportIsRefused(): Unit = runBlocking {
        val e = client().call("save_repro", "include" to listOf("bugreport")).error()
        assertTrue("bugreport_start" in e, e)
    }

    @Test
    fun unknownSourceIsRefused(): Unit = runBlocking {
        assertEquals("Unknown source: video2", client().call("save_repro", "include" to listOf("video2")).error())
    }

    @Test
    fun offSwitchRefuses(): Unit = runBlocking {
        client { it.withLevel(AgentSwitch.SaveRepros, ChangeLevel.Off) }.call("save_repro").error()
        assertTrue(requests.isEmpty())
    }

    @Test
    fun asksByDefault(): Unit = runBlocking {
        assertEquals(ChangeLevel.Ask, AgentSwitch.SaveRepros.defaultLevel)
        val c = client(mode = ChangeMode.Ask)
        val call = h.bg().async { c.call("save_repro") }
        h.until { h.controller.confirm is NetConfirm.AgentControl }
        assertTrue(requests.isEmpty(), "nothing saved before the user answers")
        h.onUi { h.controller.allowAgentControl(h.controller.confirm!!) }
        withTimeout(10_000) { call.await() }.ok()
        assertEquals(1, requests.size)
    }

    @Test
    fun anOffSwitchIsSaidEvenWithoutAWindow(): Unit = runBlocking {
        val e = client(window = false) { it.withLevel(AgentSwitch.SaveRepros, ChangeLevel.Off) }.call("save_repro").error()
        assertTrue("Off in Scrcpy Vwr Settings" in e, e)
    }
}
