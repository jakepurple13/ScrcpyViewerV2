package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.actions.CustomAction
import com.programmersbox.scrcpyviewer.actions.RunOnceAction
import com.programmersbox.scrcpyviewer.actions.StepsAction
import com.programmersbox.scrcpyviewer.actions.macros.FakeStepInput
import com.programmersbox.scrcpyviewer.actions.macros.Key
import com.programmersbox.scrcpyviewer.actions.macros.MacroRunner
import com.programmersbox.scrcpyviewer.actions.macros.PlayTiming
import com.programmersbox.scrcpyviewer.actions.macros.Type
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.ChangeMode
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.error
import com.programmersbox.scrcpyviewer.agent.mode
import com.programmersbox.scrcpyviewer.agent.obj
import com.programmersbox.scrcpyviewer.agent.ok
import com.programmersbox.scrcpyviewer.agent.withSwitch
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetConfirm
import io.modelcontextprotocol.kotlin.sdk.client.Client
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MacroToolsTest {
    private var harness: AgentHarness? = null

    @AfterTest
    fun tearDown() {
        harness?.close()
    }

    private val device = Device("serial", DeviceState.Device, "device", "Pixel", "p", 1, false)
    private val mirror = FakeAgentMirror(open = mutableSetOf("serial"), modelName = "Galaxy A15")
    private val input = FakeStepInput()
    private val runner = MacroRunner({ input }, { _, _ -> "" })

    private fun macro(id: String, name: String, vararg steps: com.programmersbox.scrcpyviewer.actions.macros.MacroStep) =
        StepsAction(id, name, steps = steps.toList(), timing = PlayTiming.KeepMyTiming)

    private val keys = macro("keys", "Three keys", Key(4), Key(3), Key(187))
    private val login = macro("login", "Log in", Key(4), Type(null), Key(3))
    private val wifi = RunOnceAction("wifi", "Wi-Fi", command = "svc wifi enable")

    private suspend fun client(
        actions: List<CustomAction> = listOf(wifi, keys, login),
        mode: ChangeMode = ChangeMode.Allow,
        macros: MacroRunner? = runner,
        configure: (AgentSettings) -> AgentSettings = { it },
    ): Client {
        val h = AgentHarness(
            PhoneDeps(
                FakeAgentAdb(), { listOf(device) }, null, { Path.of("") }, { Path.of("") }, { actions }, LogcatBuffers { null },
                mirror = mirror, macros = macros,
            ),
        ).also { harness = it }
        h.settings = configure(h.settings.mode(mode))
        val port = h.start()
        h.openWindow()
        return h.connect(port, "claude-code")
    }

    private val h get() = harness!!

    @Test
    fun listMacrosListsOnlyMacros(): Unit = runBlocking {
        val c = client()
        val list = c.call("list_macros").ok().obj["macros"]!!.jsonArray
        assertEquals(listOf("keys", "login"), list.map { it.jsonObject["id"]!!.jsonPrimitive.content })
        val l = list[1].jsonObject
        assertEquals(listOf("Key Back", "Type (text left out)", "Key Home"), l["steps"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf(2), l["textLeftOut"]!!.jsonArray.map { it.jsonPrimitive.int })
        assertEquals("KeepMyTiming", l["timing"]!!.jsonPrimitive.content)
    }

    @Test
    fun listMacrosHidesTypedText(): Unit = runBlocking {
        val c = client(listOf(macro("pw", "Password", Type("hunter2"))))
        val steps = c.call("list_macros").ok().obj["macros"]!!.jsonArray.single().jsonObject["steps"]!!.jsonArray
        assertEquals(listOf("Type text"), steps.map { it.jsonPrimitive.content })
    }

    @Test
    fun listMacrosOffIsRefused(): Unit = runBlocking {
        val c = client { it.withSwitch(AgentSwitch.MacrosList, false) }
        c.call("list_macros").error()
    }

    @Test
    fun playMacroReturnsEachStep(): Unit = runBlocking {
        val r = client().call("play_macro", "macro" to "keys").ok().obj
        assertEquals("done", r["result"]!!.jsonPrimitive.content)
        assertEquals(listOf("done", "done", "done"), r["steps"]!!.jsonArray.map { it.jsonObject["result"]!!.jsonPrimitive.content })
        assertEquals(listOf("key 4", "key 3", "key 187"), input.calls.filter { it.startsWith("key") })
    }

    @Test
    fun playMacroFailureNamesTheStep(): Unit = runBlocking {
        val waits = macro("wait", "Waits", Key(4), com.programmersbox.scrcpyviewer.actions.macros.WaitForText("Never shows", timeoutMs = 1_000), Key(3))
        val c = client(listOf(wifi, keys, login, waits))
        val r = c.call("play_macro", "macro" to "Waits").ok().obj
        assertEquals("failed", r["result"]!!.jsonPrimitive.content)
        val steps = r["steps"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("done", "failed", "not run"), steps.map { it["result"]!!.jsonPrimitive.content })
        assertTrue(steps[1]["reason"]!!.jsonPrimitive.content.startsWith("Step 2:"), steps[1].toString())
        val done = c.call("play_macro", "macro" to "login", "text" to mapOf("2" to "pw")).ok().obj
        assertEquals("done", done["result"]!!.jsonPrimitive.content)
        assertTrue("type pw" in input.calls, "${input.calls}")
    }

    @Test
    fun playMacroAmbiguousOrNotAMacro(): Unit = runBlocking {
        val c = client(listOf(wifi, macro("a", "Login", Key(4)), macro("b", "login", Key(3))))
        val e = c.call("play_macro", "macro" to "LOGIN").error()
        assertTrue("a" in e && "b" in e && "id" in e, e)
        assertEquals("\"Wi-Fi\" is a quick action, not a macro. Use run_action.", c.call("play_macro", "macro" to "Wi-Fi").error())
        assertEquals("\"Wi-Fi\" is a quick action, not a macro. Use run_action.", c.call("play_macro", "macro" to "wi-fi").error())
        assertTrue(input.calls.isEmpty(), "nothing played")
    }

    @Test
    fun withoutARunnerMacrosCantPlay(): Unit = runBlocking {
        assertEquals("Macros can't play here.", client(macros = null).call("play_macro", "macro" to "keys").error())
    }

    @Test
    fun askPromptReadsPlayMacros(): Unit = runBlocking {
        val c = client(mode = ChangeMode.Ask)
        val call = h.bg().async { c.call("play_macro", "macro" to "keys") }
        h.until { h.controller.confirm is NetConfirm.AgentControl }
        assertEquals("play macros on", (h.onUi { h.controller.confirm } as NetConfirm.AgentControl).phrase)
        assertTrue(input.calls.isEmpty(), "nothing plays before the user answers")
        h.onUi { h.controller.allowAgentControl(h.controller.confirm!!) }
        withTimeout(10_000) { call.await() }.ok()
    }

    @Test
    fun runActionPointsToPlayMacro(): Unit = runBlocking {
        val e = client().call("run_action", "id" to "keys").error()
        assertTrue("play_macro" in e, e)
    }

    @Test
    fun agentWrittenMacrosAlwaysAsk(): Unit = runBlocking {
        // A macro an agent wrote (or changed through the inbox) is asked about every time, even under Allow.
        val ai = keys.copy(source = com.programmersbox.scrcpyviewer.actions.ActionSource.Ai)
        val c = client(listOf(ai), mode = ChangeMode.Allow)
        val call = h.bg().async { c.call("play_macro", "macro" to "keys") }
        h.until { (h.controller.confirm as? NetConfirm.AgentControl)?.everyTime == true }
        assertTrue(input.calls.isEmpty(), "nothing plays before the user answers")
        h.onUi { h.controller.allowAgentControl(h.controller.confirm!!) }
        withTimeout(10_000) { call.await() }.ok()
    }

    @Test
    fun missingTextIsRefusedBeforeAnyStepPlays(): Unit = runBlocking {
        val e = client().call("play_macro", "macro" to "login").error()
        assertEquals("Step 2 needs text: pass text, e.g. {\"2\": \"…\"} (see textLeftOut in list_macros).", e)
        assertTrue(input.calls.isEmpty(), "nothing played: ${input.calls}")
    }
}
