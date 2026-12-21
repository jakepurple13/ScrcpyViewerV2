package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.ChangeLevel
import com.programmersbox.scrcpyviewer.agent.ChangeMode
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.error
import com.programmersbox.scrcpyviewer.agent.mode
import com.programmersbox.scrcpyviewer.agent.obj
import com.programmersbox.scrcpyviewer.agent.ok
import com.programmersbox.scrcpyviewer.agent.withLevel
import com.programmersbox.scrcpyviewer.capture.ConditionPreset
import com.programmersbox.scrcpyviewer.capture.FakeRadios
import com.programmersbox.scrcpyviewer.capture.NetworkCondition
import com.programmersbox.scrcpyviewer.capture.SessionState
import com.programmersbox.scrcpyviewer.capture.SetBy
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetConfirm
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkController
import io.modelcontextprotocol.kotlin.sdk.client.Client
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** set_network_conditions and clear_network_conditions over MCP, and an agent's condition ending with its session. */
class ConditionToolsTest {
    private val h = AgentHarness(settings = null)
    private lateinit var controller: NetworkController

    @AfterTest
    fun tearDown() = h.close()

    /** A window whose capture runs for the agent, under [settings]. */
    private suspend fun ready(
        settings: AgentSettings = h.settings.mode(ChangeMode.Allow),
        radios: FakeRadios? = null,
        onUsb: () -> Boolean = { true },
        capture: Boolean = true,
    ): Client {
        h.settings = settings
        controller = h.openWindowFor("serial", radios, onUsb)
        h.controller = controller
        val client = h.connect(h.start(), "claude-code")
        if (capture) {
            client.call("start_capture", "serial" to "serial", "apps" to listOf("com.a")).ok()
            h.until { controller.session is SessionState.Watching }
        }
        return client
    }

    private suspend fun condition() = h.onUi { controller.conditionState.value }

    @Test
    fun setSlow3gAnswersThePrevious(): Unit = runBlocking {
        val client = ready()
        val reply = client.call("set_network_conditions", "serial" to "serial", "preset" to "slow_3g").ok().obj
        assertEquals("normal", reply["previous"]!!.jsonObject["preset"]!!.jsonPrimitive.content)
        assertEquals("slow_3g", reply["now"]!!.jsonObject["preset"]!!.jsonPrimitive.content)
        val st = condition()
        assertEquals(ConditionPreset.Slow3G, st.condition.preset)
        val by = assertIs<SetBy.Agent>(st.setBy)
        assertEquals("claude-code", by.tool)
        val status = client.call("capture_status", "serial" to "serial").ok().obj
        assertEquals("slow_3g", status["conditions"]!!.jsonObject["preset"]!!.jsonPrimitive.content)
        assertEquals("agent:claude-code", status["conditions"]!!.jsonObject["setBy"]!!.jsonPrimitive.content)
    }

    @Test
    fun customClamps(): Unit = runBlocking {
        val client = ready()
        val now = client.call(
            "set_network_conditions", "serial" to "serial", "preset" to "custom",
            "latency_ms" to 9000, "down_kbps" to 1, "up_kbps" to 300, "loss_percent" to 3,
        ).ok().obj["now"]!!.jsonObject
        assertEquals(2000, now["latencyMs"]!!.jsonPrimitive.int)
        assertEquals(50, now["downKbps"]!!.jsonPrimitive.int)
        assertEquals(NetworkCondition.custom(2000, 50, 300, 3), condition().condition)
    }

    @Test
    fun needsCapture(): Unit = runBlocking {
        val client = ready(capture = false)
        val e = client.call("set_network_conditions", "serial" to "serial", "preset" to "slow_3g").error()
        assertTrue("start_capture" in e, e)
        assertTrue(condition().condition.isNormal)
    }

    @Test
    fun offIsRefused(): Unit = runBlocking {
        val client = ready()
        h.settings = h.settings.withLevel(AgentSwitch.NetworkConditions, ChangeLevel.Off)
        val e = client.call("set_network_conditions", "serial" to "serial", "preset" to "slow_3g").error()
        assertTrue("\"Set network conditions\" is Off" in e, e)
    }

    @Test
    fun wholePhoneNeedsItsSwitchAndUsb(): Unit = runBlocking {
        val radios = FakeRadios()
        var usb = true
        val client = ready(radios = radios, onUsb = { usb })
        val off = client.call("set_network_conditions", "serial" to "serial", "preset" to "offline", "scope" to "whole_phone").error()
        assertTrue("\"Offline for the whole phone\" is Off" in off, off)
        h.settings = h.settings.withLevel(AgentSwitch.WholePhoneOffline, ChangeLevel.Allow)
        usb = false
        val noUsb = client.call("set_network_conditions", "serial" to "serial", "preset" to "offline", "scope" to "whole_phone").error()
        assertTrue("Needs USB" in noUsb, noUsb)
        assertEquals(emptyList(), radios.calls)
        usb = true
        client.call("set_network_conditions", "serial" to "serial", "preset" to "offline", "scope" to "whole_phone").ok()
        h.until { radios.calls.isNotEmpty() }
        assertEquals(listOf("off wifi", "off data"), radios.calls)
    }

    @Test
    fun askPromptsWithTheCondition(): Unit = runBlocking {
        val client = ready(settings = h.settings.mode(ChangeMode.Allow).withLevel(AgentSwitch.NetworkConditions, ChangeLevel.Ask))
        val pending = h.bg().async { client.call("set_network_conditions", "serial" to "serial", "preset" to "slow_3g") }
        h.until { controller.confirm is NetConfirm.AgentControl }
        val prompt = h.onUi { controller.confirm as NetConfirm.AgentControl }
        assertEquals("Let Claude Code throttle Galaxy A15?", prompt.title)
        assertTrue("Slow 3G (400 ms · 400 kbps down · 400 kbps up)" in prompt.message, prompt.message)
        h.onUi { controller.allowAgentControl(prompt) }
        pending.await().ok()
        assertEquals(ConditionPreset.Slow3G, condition().condition.preset)
    }

    @Test
    fun clearGoesNormal(): Unit = runBlocking {
        val client = ready()
        client.call("set_network_conditions", "serial" to "serial", "preset" to "fast_3g").ok()
        val reply = client.call("clear_network_conditions", "serial" to "serial").ok().obj
        assertEquals("fast_3g", reply["previous"]!!.jsonObject["preset"]!!.jsonPrimitive.content)
        assertTrue(condition().condition.isNormal)
        client.call("clear_network_conditions", "serial" to "serial").ok()
    }

    @Test
    fun sessionCloseClearsOnlyItsOwn(): Unit = runBlocking {
        val client = ready()
        client.call("set_network_conditions", "serial" to "serial", "preset" to "slow_3g").ok()
        h.transports.getValue(client).terminateSession()
        h.until { controller.conditionState.value.condition.isNormal }

        // The user's own pick after the agent's is never cleared by the agent leaving.
        val second = h.connect(h.port, "claude-code")
        second.call("set_network_conditions", "serial" to "serial", "preset" to "slow_3g").ok()
        h.onUi { controller.setCondition(NetworkCondition.of(ConditionPreset.Fast3G)) }
        // Another session's condition survives this one closing.
        val third = h.connect(h.port, "claude-code")
        h.transports.getValue(second).terminateSession()
        Thread.sleep(300)
        assertEquals(ConditionPreset.Fast3G, condition().condition.preset)
        third.call("set_network_conditions", "serial" to "serial", "preset" to "lossy_wifi").ok()
        val fourth = h.connect(h.port, "claude-code")
        h.transports.getValue(fourth).terminateSession()
        Thread.sleep(300)
        assertEquals(ConditionPreset.LossyWifi, condition().condition.preset)
    }

    @Test
    fun requestsCarryAddedMs(): Unit = runBlocking {
        val client = ready()
        val e = com.programmersbox.scrcpyviewer.ui.mirror.network.exchange(1, 10_001)
            .copy(timing = com.programmersbox.scrcpyviewer.capture.Timing(1, 1, 100, 664, 544))
        h.feed(e)
        val rows = client.call("list_requests", "serial" to "serial").ok().obj["rows"]!!.toString()
        assertTrue("\"addedMs\":544" in rows, rows)
    }

    /** Answers the prompt the window shows, after waiting for it. */
    private suspend fun allowPrompt(): NetConfirm.AgentControl {
        h.until { controller.confirm is NetConfirm.AgentControl }
        val prompt = h.onUi { controller.confirm as NetConfirm.AgentControl }
        h.onUi { controller.allowAgentControl(prompt) }
        return prompt
    }

    @Test
    fun wholePhoneAsksEveryTimeEvenAfterAGrant(): Unit = runBlocking {
        val radios = FakeRadios()
        val client = ready(
            settings = h.settings.mode(ChangeMode.Allow)
                .withLevel(AgentSwitch.NetworkConditions, ChangeLevel.Ask).withLevel(AgentSwitch.WholePhoneOffline, ChangeLevel.Ask),
            radios = radios,
        )
        val first = h.bg().async { client.call("set_network_conditions", "serial" to "serial", "preset" to "slow_3g") }
        allowPrompt()
        first.await().ok()
        val whole = h.bg().async { client.call("set_network_conditions", "serial" to "serial", "preset" to "offline", "scope" to "whole_phone") }
        val prompt = allowPrompt()
        assertTrue("Offline (whole phone)" in prompt.message, prompt.message)
        whole.await().ok()
        h.until { radios.calls.isNotEmpty() }
    }

    @Test
    fun wholePhoneAsksWhenConditionsAsk(): Unit = runBlocking {
        val client = ready(
            settings = h.settings.mode(ChangeMode.Allow)
                .withLevel(AgentSwitch.NetworkConditions, ChangeLevel.Ask).withLevel(AgentSwitch.WholePhoneOffline, ChangeLevel.Allow),
            radios = FakeRadios(),
        )
        val whole = h.bg().async { client.call("set_network_conditions", "serial" to "serial", "preset" to "offline", "scope" to "whole_phone") }
        allowPrompt()
        whole.await().ok()
        assertTrue(condition().condition.isOffline)
    }

    @Test
    fun clearingTheUsersConditionFollowsTheSwitch(): Unit = runBlocking {
        val client = ready()
        h.onUi { controller.setCondition(NetworkCondition.of(ConditionPreset.Fast3G)) }
        h.settings = h.settings.withLevel(AgentSwitch.NetworkConditions, ChangeLevel.Off)
        val e = client.call("clear_network_conditions", "serial" to "serial").error()
        assertTrue("\"Set network conditions\" is Off" in e, e)
        assertEquals(ConditionPreset.Fast3G, condition().condition.preset)
    }

    @Test
    fun captureStoppedWhileAskingSetsNothing(): Unit = runBlocking {
        val client = ready(settings = h.settings.mode(ChangeMode.Allow).withLevel(AgentSwitch.NetworkConditions, ChangeLevel.Ask))
        val pending = h.bg().async { client.call("set_network_conditions", "serial" to "serial", "preset" to "slow_3g") }
        h.until { controller.confirm is NetConfirm.AgentControl }
        h.onUi { controller.stop() }
        h.until { !controller.shaping }
        val prompt = h.onUi { controller.confirm as NetConfirm.AgentControl }
        h.onUi { controller.allowAgentControl(prompt) }
        val e = pending.await().error()
        assertTrue("Capture stopped" in e, e)
        assertTrue(condition().condition.isNormal)
    }
}
