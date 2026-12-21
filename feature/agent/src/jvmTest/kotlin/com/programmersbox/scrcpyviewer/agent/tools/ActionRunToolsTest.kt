package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.mode
import com.programmersbox.scrcpyviewer.actions.ActionSource
import com.programmersbox.scrcpyviewer.actions.CustomAction
import com.programmersbox.scrcpyviewer.actions.OutputTarget
import com.programmersbox.scrcpyviewer.actions.RunOnceAction
import com.programmersbox.scrcpyviewer.actions.ToggleAction
import com.programmersbox.scrcpyviewer.actions.Variable
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.ChangeMode
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.error
import com.programmersbox.scrcpyviewer.agent.obj
import com.programmersbox.scrcpyviewer.agent.ok
import com.programmersbox.scrcpyviewer.agent.text
import com.programmersbox.scrcpyviewer.agent.withSwitch
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetConfirm
import io.modelcontextprotocol.kotlin.sdk.client.Client
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ActionRunToolsTest {
    private var harness: AgentHarness? = null

    @AfterTest
    fun tearDown() {
        harness?.close()
    }

    private val device = Device("serial", DeviceState.Device, "device", "Pixel", "p", 1, false)
    private val mirror = FakeAgentMirror(open = mutableSetOf("serial"), modelName = "Galaxy A15")

    private val wifi = ToggleAction("wifi", "Wi-Fi", on = "svc wifi enable", off = "svc wifi disable")
    private val broadcast = RunOnceAction(
        "ping", "Ping app", command = "am broadcast -a {action} -p {package}",
        variables = mapOf("action" to Variable("Action", default = "com.x.PING"), "package" to Variable("Package")),
    )
    private val wipe = RunOnceAction("wipe", "Wipe cache", command = "pm trim-caches 1G", confirm = true)
    private val dump = RunOnceAction("dump", "Dump", command = "dumpsys activity", output = OutputTarget.None)

    private suspend fun client(
        adb: FakeAgentAdb,
        actions: List<CustomAction> = listOf(wifi, broadcast, wipe, dump),
        mode: ChangeMode = ChangeMode.Allow,
        configure: (AgentSettings) -> AgentSettings = { it },
    ): Client {
        val h = AgentHarness(
            PhoneDeps(adb, { listOf(device) }, null, { Path.of("") }, { Path.of("") }, { actions }, LogcatBuffers { null }, mirror = mirror),
        ).also { harness = it }
        h.settings = configure(h.settings.mode(mode))
        val port = h.start()
        h.openWindow()
        return h.connect(port, "claude-code")
    }

    private val h get() = harness!!

    private fun wrapped(cmd: String) = "( $cmd\n) 2>&1; echo __svwr_exit=\$?"

    @Test
    fun togglesRunOnAndOff(): Unit = runBlocking {
        val adb = FakeAgentAdb("( svc wifi" to "__svwr_exit=0\n")
        val c = client(adb)
        c.call("run_action", "id" to "wifi", "on" to true).ok()
        c.call("run_action", "name" to "Wi-Fi", "on" to false).ok()
        assertEquals(listOf(wrapped("svc wifi enable"), wrapped("svc wifi disable")), adb.commands)
        val e = c.call("run_action", "id" to "wifi").error()
        assertTrue("on" in e, e)
        assertEquals(2, adb.commands.size, "a toggle without on runs nothing")
    }

    @Test
    fun runOnceSubstitutesValues(): Unit = runBlocking {
        val adb = FakeAgentAdb("( am broadcast" to "Broadcast completed: result=0\n__svwr_exit=0\n")
        val c = client(adb)
        val r = c.call("run_action", "id" to "ping", "values" to mapOf("package" to "com.example.app")).ok().obj
        assertEquals("Broadcast completed: result=0", r["output"]!!.jsonPrimitive.content)
        // The user's default stays as written; the agent's value is quoted.
        c.call("run_action", "id" to "ping", "values" to mapOf("action" to "a; reboot", "package" to "com.example.app")).ok()
        assertEquals(
            listOf(
                wrapped("am broadcast -a com.x.PING -p 'com.example.app'"),
                wrapped("am broadcast -a 'a; reboot' -p 'com.example.app'"),
            ),
            adb.commands,
        )
    }

    @Test
    fun missingValueIsBadArgs(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val c = client(adb, mode = ChangeMode.Ask)
        val e = c.call("run_action", "id" to "ping").error()
        assertTrue("package" in e && "action" !in e.substringAfter("package"), e)
        val missing = c.call("run_action", "name" to "Nope").error()
        assertTrue("Wi-Fi" in missing && "Ping app" in missing && "Wipe cache" in missing, missing)
        c.call("run_action").error()
        assertTrue(adb.commands.isEmpty())
        assertEquals(null, h.controller.confirm, "bad arguments never ask")
    }

    @Test
    fun confirmActionsAlwaysAsk(): Unit = runBlocking {
        val adb = FakeAgentAdb("( pm trim-caches" to "__svwr_exit=0\n")
        val c = client(adb, mode = ChangeMode.Allow)
        repeat(2) { i ->
            val call = h.bg().async { c.call("run_action", "id" to "wipe") }
            h.until { (h.controller.confirm as? NetConfirm.AgentControl)?.everyTime == true }
            assertEquals("Let Claude Code run quick actions on Galaxy A15?", h.onUi { h.controller.confirm!!.title })
            assertEquals(i, adb.commands.size, "nothing runs before the user answers")
            h.onUi { h.controller.allowAgentControl(h.controller.confirm!!) }
            withTimeout(10_000) { call.await() }.ok()
            assertEquals(i + 1, adb.commands.size)
        }
        // Don't allow refuses and runs nothing.
        val call = h.bg().async { c.call("run_action", "id" to "wipe") }
        h.until { h.controller.confirm is NetConfirm.AgentControl }
        h.onUi { h.controller.denyAgentControl(h.controller.confirm!!) }
        withTimeout(10_000) { call.await() }
        assertEquals(2, adb.commands.size)
    }

    @Test
    fun agentWrittenActionsAlwaysAsk(): Unit = runBlocking {
        // An action an agent wrote (or changed through the inbox) is asked about every time, even under Allow.
        val aiToggle = wifi.copy(source = ActionSource.Ai)
        val aiOnce = dump.copy(source = ActionSource.Ai)
        val adb = FakeAgentAdb("( svc wifi" to "__svwr_exit=0\n", "( dumpsys" to "ok\n__svwr_exit=0\n")
        val c = client(adb, actions = listOf(aiToggle, aiOnce), mode = ChangeMode.Allow)
        for ((i, args) in listOf(arrayOf<Pair<String, Any?>>("id" to "wifi", "on" to true), arrayOf<Pair<String, Any?>>("id" to "dump")).withIndex()) {
            val call = h.bg().async { c.call("run_action", *args) }
            h.until { (h.controller.confirm as? NetConfirm.AgentControl)?.everyTime == true }
            assertEquals(i, adb.commands.size, "nothing runs before the user answers")
            h.onUi { h.controller.allowAgentControl(h.controller.confirm!!) }
            withTimeout(10_000) { call.await() }.ok()
            assertEquals(i + 1, adb.commands.size)
        }
    }

    @Test
    fun togglesTakeNoValues(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val c = client(adb, mode = ChangeMode.Ask)
        assertEquals("Toggles take no values.", c.call("run_action", "id" to "wifi", "on" to true, "values" to mapOf("x" to "1")).error())
        assertTrue(adb.commands.isEmpty())
        assertEquals(null, h.controller.confirm, "refused before the gate")
    }

    @Test
    fun confirmActionsAskEvenAfterAGrant(): Unit = runBlocking {
        val adb = FakeAgentAdb("( svc wifi" to "__svwr_exit=0\n", "( pm trim-caches" to "__svwr_exit=0\n")
        val c = client(adb, mode = ChangeMode.Ask)
        val first = h.bg().async { c.call("run_action", "id" to "wifi", "on" to true) }
        h.until { h.controller.confirm is NetConfirm.AgentControl }
        h.onUi { h.controller.allowAgentControl(h.controller.confirm!!) }
        withTimeout(10_000) { first.await() }.ok()
        val call = h.bg().async { c.call("run_action", "id" to "wipe") }
        h.until { (h.controller.confirm as? NetConfirm.AgentControl)?.everyTime == true }
        assertEquals(1, adb.commands.size)
        h.onUi { h.controller.allowAgentControl(h.controller.confirm!!) }
        withTimeout(10_000) { call.await() }.ok()
        assertEquals(2, adb.commands.size)
    }

    @Test
    fun outputIsCapped(): Unit = runBlocking {
        val adb = FakeAgentAdb("( dumpsys" to "x".repeat(10_000) + "\n__svwr_exit=0\n")
        val r = client(adb).call("run_action", "id" to "dump").ok().obj
        assertEquals(8 * 1024, r["output"]!!.jsonPrimitive.content.length)
        assertTrue("8192" in r["note"]!!.jsonPrimitive.content, r.toString())
    }

    @Test
    fun outputCapKeepsEmojiWhole(): Unit = runBlocking {
        // An emoji is two chars: one straddling the cap is left out, not cut in half.
        val adb = FakeAgentAdb("( dumpsys" to "x".repeat(8 * 1024 - 1) + "😀" + "y".repeat(10) + "\n__svwr_exit=0\n")
        val r = client(adb).call("run_action", "id" to "dump").ok().obj
        val out = r["output"]!!.jsonPrimitive.content
        assertEquals(8 * 1024 - 1, out.length)
        assertTrue(!out.last().isHighSurrogate())
        assertTrue("characters" in r["note"]!!.jsonPrimitive.content, r.toString())
    }

    @Test
    fun valuesCantBreakOutOfTheTemplatesQuotes(): Unit = runBlocking {
        val open = RunOnceAction(
            "open", "Open link", command = "am start -d '{url}' && echo \"{note}\"",
            variables = mapOf("url" to Variable("Link"), "note" to Variable("Note")),
        )
        val adb = FakeAgentAdb("( am start" to "__svwr_exit=0\n")
        client(adb, actions = listOf(open))
            .call("run_action", "id" to "open", "values" to mapOf("url" to "a';reboot;'", "note" to "\$(reboot)`id`")).ok()
        assertEquals(listOf(wrapped("am start -d 'a'\\'';reboot;'\\''' && echo \"\\$(reboot)\\`id\\`\"")), adb.commands)
    }

    @Test
    fun commandsTooComplexToFillAreRefused(): Unit = runBlocking {
        val heredoc = RunOnceAction(
            "here", "Heredoc", command = "cat <<EOF\n{x}\nEOF", variables = mapOf("x" to Variable("X", default = "hi")),
        )
        val adb = FakeAgentAdb("( cat" to "hi\n__svwr_exit=0\n")
        val c = client(adb, actions = listOf(heredoc), mode = ChangeMode.Ask)
        val e = c.call("run_action", "id" to "here", "values" to mapOf("x" to "\$(echo PWNED)")).error()
        assertEquals("This action's command is too complex to fill safely; leave out values or ask the user to run it.", e)
        assertTrue(adb.commands.isEmpty())
        assertEquals(null, h.controller.confirm, "refused before the gate")
        // With its defaults only, it runs as written.
        h.settings = h.settings.mode(ChangeMode.Allow)
        c.call("run_action", "id" to "here").ok()
        assertEquals(listOf(wrapped("cat <<EOF\nhi\nEOF")), adb.commands)
    }

    @Test
    fun lineBreaksInValuesAreRefused(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val e = client(adb).call("run_action", "id" to "ping", "values" to mapOf("package" to "com.a\nreboot")).error()
        assertTrue("package" in e && "line break" in e, e)
        assertTrue(adb.commands.isEmpty())
    }

    @Test
    fun unknownValueIsBadArgs(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val e = client(adb).call("run_action", "id" to "ping", "values" to mapOf("package" to "com.a", "pkg" to "com.b")).error()
        assertTrue("pkg" in e && "action" in e && "package" in e, e)
        assertTrue(adb.commands.isEmpty())
    }

    @Test
    fun exitInTheCommandKeepsTheExitCode(): Unit = runBlocking {
        // In a subshell, the action's own `exit` ends only the subshell: the exit marker still prints.
        val quit = RunOnceAction("quit", "Quit", command = "echo hi; exit 0")
        val adb = FakeAgentAdb("( echo hi" to "hi\n__svwr_exit=0\n")
        val r = client(adb, actions = listOf(quit)).call("run_action", "id" to "quit").ok().obj
        assertEquals("hi", r["output"]!!.jsonPrimitive.content)
        assertEquals(listOf(wrapped("echo hi; exit 0")), adb.commands)
    }

    @Test
    fun idComesBeforeName(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val e = client(adb).call("run_action", "id" to "nope", "name" to "Wi-Fi", "on" to true).error()
        assertTrue("id" in e && "before name" in e, e)
        assertTrue(adb.commands.isEmpty())
    }

    @Test
    fun confirmActionAsksOnceOnFirstCall(): Unit = runBlocking {
        val adb = FakeAgentAdb("( pm trim-caches" to "__svwr_exit=0\n")
        val c = client(adb, mode = ChangeMode.Ask)
        val call = h.bg().async { c.call("run_action", "id" to "wipe") }
        h.until { h.controller.confirm is NetConfirm.AgentControl }
        assertEquals(true, (h.onUi { h.controller.confirm } as NetConfirm.AgentControl).everyTime, "the one prompt is the every-time ask")
        h.onUi { h.controller.allowAgentControl(h.controller.confirm!!) }
        // No second prompt: the call finishes on this one answer.
        withTimeout(10_000) { call.await() }.ok()
        assertEquals(1, adb.commands.size)
    }

    @Test
    fun failureIsAnErrorWithTheOutput(): Unit = runBlocking {
        val adb = FakeAgentAdb("( dumpsys" to "dumpsys: nope\n__svwr_exit=1\n")
        val e = client(adb).call("run_action", "id" to "dump").error()
        assertTrue("dumpsys: nope" in e && "Dump" in e, e)
    }

    @Test
    fun switchOffRefuses(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val c = client(adb) { it.withSwitch(AgentSwitch.RunActions, false) }
        assertEquals(
            "\"Run quick actions\" is Off in Scrcpy Vwr Settings › AI › Phone. Ask the user to set it to Ask or Allow.",
            c.call("run_action", "id" to "wifi", "on" to true).text,
        )
        assertEquals(
            "\"Run quick actions\" is Off in Scrcpy Vwr Settings › AI › Phone. Ask the user to set it to Ask or Allow.",
            c.call("run_action", "id" to "wipe").text,
        )
        assertTrue(adb.commands.isEmpty())
        assertEquals(null, h.controller.confirm)
    }
}
