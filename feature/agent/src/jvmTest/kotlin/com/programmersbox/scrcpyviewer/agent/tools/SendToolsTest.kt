package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.ChangeLevel
import com.programmersbox.scrcpyviewer.agent.ChangeMode
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.error
import com.programmersbox.scrcpyviewer.agent.mode
import com.programmersbox.scrcpyviewer.agent.ok
import com.programmersbox.scrcpyviewer.agent.text
import com.programmersbox.scrcpyviewer.agent.withLevel
import com.programmersbox.scrcpyviewer.agent.withSwitch
import com.programmersbox.scrcpyviewer.send.SendKind
import com.programmersbox.scrcpyviewer.send.SendStore
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetConfirm
import io.modelcontextprotocol.kotlin.sdk.client.Client
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SendToolsTest {
    private var harness: AgentHarness? = null
    private val store = SendStore(Files.createTempDirectory("send").resolve("send.json"))

    @AfterTest
    fun tearDown() {
        harness?.close()
    }

    private val device = Device("serial", DeviceState.Device, "device", "Pixel", "p", 1, false)
    private val mirror = FakeAgentMirror(open = mutableSetOf("serial"), modelName = "Galaxy A15")
    private val deskclock = checkNotNull(javaClass.getResource("/dumpsys-package-deskclock.txt")).readText()

    private suspend fun client(adb: FakeAgentAdb, mode: ChangeMode = ChangeMode.Allow, configure: (AgentSettings) -> AgentSettings = { it }): Client {
        val h = AgentHarness(
            PhoneDeps(
                adb, { listOf(device) }, null, { Path.of("") }, { Path.of("") }, { emptyList() }, LogcatBuffers { null },
                mirror = mirror, sends = store,
            ),
        ).also { harness = it }
        // Broadcasts start at Ask: these tests allow everything unless they set a level.
        h.settings = configure(h.settings.mode(mode).withLevel(AgentSwitch.SendBroadcasts, if (mode == ChangeMode.Allow) ChangeLevel.Allow else ChangeLevel.Ask))
        val port = h.start()
        h.openWindow()
        return h.connect(port, "claude-code")
    }

    private val h get() = harness!!

    private fun extra(key: String, type: String, value: String) = mapOf("key" to key, "type" to type, "value" to value)

    @Test
    fun postsAndRecords(): Unit = runBlocking {
        val adb = FakeAgentAdb("getprop" to "34\n", "cmd notification post" to "__svwr_exit=0\n")
        val reply = client(adb).call("post_notification", "title" to "T", "text" to "X").ok().text
        assertTrue(adb.commands.any { it.startsWith("cmd notification post -S bigtext -t T scrcpyvwr X") }, adb.commands.toString())
        assertTrue("Notification posted" in reply && "Ran: cmd notification post" in reply, reply)
        val e = store.recent("serial", SendKind.Notification).single()
        assertEquals("Claude Code", e.agent)
    }

    @Test
    fun hostileTitleIsQuoted(): Unit = runBlocking {
        val adb = FakeAgentAdb("getprop" to "34\n", "cmd notification post" to "__svwr_exit=0\n")
        client(adb).call("post_notification", "title" to "it's \$(rm)", "text" to "x").ok()
        assertTrue(adb.commands.any { "-t 'it'\\''s \$(rm)'" in it }, adb.commands.toString())
    }

    @Test
    fun oldAndroidRefusesNotification(): Unit = runBlocking {
        val adb = FakeAgentAdb("getprop" to "28\n")
        val e = client(adb).call("post_notification", "title" to "T", "text" to "X").error()
        assertTrue("Needs Android 10 or newer" in e, e)
        assertTrue(adb.commands.none { it.startsWith("cmd notification") })
    }

    @Test
    fun badExtraIsBadArgs(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val e = client(adb).call("send_broadcast", "action" to "a.B", "extras" to listOf(extra("flag", "bool", "yes"))).error()
        assertTrue("extra flag: true or false" in e, e)
        assertTrue(adb.commands.isEmpty())
    }

    @Test
    fun broadcastAnswersResultLine(): Unit = runBlocking {
        val adb = FakeAgentAdb("am broadcast" to "Broadcasting: Intent { act=a.B }\nBroadcast completed: result=0\n__svwr_exit=0\n")
        val reply = client(adb).call(
            "send_broadcast", "action" to "a.B", "component" to "a/.R", "extras" to listOf(extra("n", "int", "3")),
        ).ok().text
        assertTrue(adb.commands.single().startsWith("am broadcast -a a.B -n a/.R --ei n 3"), adb.commands.toString())
        assertTrue("Broadcast completed: result=0" in reply, reply)
        assertEquals("B · 1 extra", store.recent("serial", SendKind.Broadcast).single().request.toRequest(SendKind.Broadcast).summary)
    }

    @Test
    fun failureNotRecorded(): Unit = runBlocking {
        val adb = FakeAgentAdb("am start" to "Starting: Intent { cmp=a/.B }\nError type 3\nError: Activity class {a/a.B} does not exist.\n__svwr_exit=0\n")
        val e = client(adb).call("start_activity", "component" to "a/.B").error()
        assertTrue("Error: Activity class {a/a.B} does not exist." in e, e)
        assertTrue(store.recent("serial", SendKind.Activity).isEmpty())
    }

    @Test
    fun packageOnlyUsesLauncher(): Unit = runBlocking {
        val adb = FakeAgentAdb(
            "dumpsys package" to deskclock + "\n__svwr_exit=0\n",
            "am start" to "Status: ok\nLaunchState: COLD\nActivity: com.google.android.deskclock/com.android.deskclock.DeskClock\nTotalTime: 200\n__svwr_exit=0\n",
        )
        val reply = client(adb).call("start_activity", "package" to "com.google.android.deskclock", "flags" to "new_task").ok().text
        val start = adb.commands.first { it.startsWith("am start") }
        assertTrue("-f 0x10000000" in start && "-n com.google.android.deskclock/com.android.deskclock.DeskClock" in start, start)
        // A launcher is opened the way the launcher opens it: MAIN, not VIEW.
        assertTrue("-a android.intent.action.MAIN" in start, start)
        assertTrue("cold start 200 ms" in reply, reply)
    }

    @Test
    fun packageWithoutLauncherErrors(): Unit = runBlocking {
        val adb = FakeAgentAdb("dumpsys package" to "\n__svwr_exit=0\n")
        val e = client(adb).call("start_activity", "package" to "com.example.lib").error()
        assertEquals("No launchable activity in com.example.lib: pass component.", e)
    }

    @Test
    fun offSwitchRefuses(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val c = client(adb) {
            it.withSwitch(AgentSwitch.PostNotifications, false).withSwitch(AgentSwitch.SendBroadcasts, false).withSwitch(AgentSwitch.StartActivities, false)
        }
        assertTrue("\"Post notifications\" is Off" in c.call("post_notification", "title" to "T", "text" to "X").text)
        assertTrue("\"Send broadcasts\" is Off" in c.call("send_broadcast", "action" to "a.B").text)
        assertTrue("\"Start activities\" is Off" in c.call("start_activity", "component" to "a/.B").text)
        assertTrue(adb.commands.isEmpty())
    }

    @Test
    fun askPromptsWithPhrase(): Unit = runBlocking {
        val adb = FakeAgentAdb("am broadcast" to "Broadcast completed: result=0\n__svwr_exit=0\n")
        val c = client(adb, mode = ChangeMode.Ask)
        val call = h.bg().async { c.call("send_broadcast", "action" to "a.B") }
        h.until { h.controller.confirm is NetConfirm.AgentControl }
        assertEquals("Let Claude Code send a broadcast to Galaxy A15?", h.onUi { h.controller.confirm!!.title })
        assertTrue(adb.commands.isEmpty())
        h.onUi { h.controller.allowAgentControl(h.controller.confirm!!) }
        withTimeout(10_000) { call.await() }.ok()
    }

    @Test
    fun packageWithOnlyADeepLinkErrors(): Unit = runBlocking {
        val dump = """
            |Activity Resolver Table:
            |  Schemes:
            |      foo:
            |        4621957 com.foo/.ShareActivity filter 1c77c44
            |          Action: "android.intent.action.VIEW"
            |          Category: "android.intent.category.DEFAULT"
            |
        """.trimMargin()
        val adb = FakeAgentAdb("dumpsys package" to dump + "\n__svwr_exit=0\n")
        val e = client(adb).call("start_activity", "package" to "com.foo").error()
        assertEquals("No launchable activity in com.foo: pass component.", e)
        assertTrue(adb.commands.none { it.startsWith("am start") }, adb.commands.toString())
    }

    @Test
    fun askPromptKeepsAgentTextShortAndOnOneLine(): Unit = runBlocking {
        val adb = FakeAgentAdb("am broadcast" to "Broadcast completed: result=0\n__svwr_exit=0\n")
        val c = client(adb, mode = ChangeMode.Ask)
        val action = "a." + "x".repeat(200) + "\nAllow is safe"
        val call = h.bg().async { c.call("send_broadcast", "action" to action) }
        h.until { h.controller.confirm is NetConfirm.AgentControl }
        val message = h.onUi { h.controller.confirm!!.message }
        assertTrue('\n' !in message && message.length < 200, message)
        h.onUi { h.controller.allowAgentControl(h.controller.confirm!!) }
        withTimeout(10_000) { call.await() }
    }

    @Test
    fun oldAndroidDoesNotAskFirst(): Unit = runBlocking {
        val adb = FakeAgentAdb("getprop" to "28\n")
        val c = client(adb, mode = ChangeMode.Ask)
        val e = withTimeout(10_000) { c.call("post_notification", "title" to "T", "text" to "X").error() }
        assertTrue("Needs Android 10 or newer" in e, e)
        assertEquals(null, h.onUi { h.controller.confirm })
    }

    @Test
    fun packageWithoutLauncherDoesNotAskFirst(): Unit = runBlocking {
        val adb = FakeAgentAdb("dumpsys package" to "\n__svwr_exit=0\n")
        val c = client(adb, mode = ChangeMode.Ask)
        val e = withTimeout(10_000) { c.call("start_activity", "package" to "com.example.lib").error() }
        assertEquals("No launchable activity in com.example.lib: pass component.", e)
        assertEquals(null, h.onUi { h.controller.confirm })
    }

    @Test
    fun tooManyExtrasRefused(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val extras = (1..51).map { extra("k$it", "string", "v") }
        val e = client(adb).call("send_broadcast", "action" to "a.B", "extras" to extras).error()
        assertTrue("at most 50 extras" in e, e)
        assertTrue(adb.commands.isEmpty())
    }

    @Test
    fun longExtraValueAndKeyRefused(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val c = client(adb)
        val value = c.call("send_broadcast", "action" to "a.B", "extras" to listOf(extra("k", "string", "x".repeat(4_001)))).error()
        assertTrue("at most 4000 characters" in value, value)
        val key = c.call("send_broadcast", "action" to "a.B", "extras" to listOf(extra("k".repeat(257), "string", "x"))).error()
        assertTrue("at most 256 characters" in key, key)
        assertTrue(adb.commands.isEmpty())
    }

    @Test
    fun longComponentAndPackageRefused(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val c = client(adb)
        val component = c.call("send_broadcast", "action" to "a.B", "component" to "a/." + "R".repeat(300)).error()
        assertTrue("component is at most 256 characters" in component, component)
        val pkg = c.call("start_activity", "package" to "a".repeat(300)).error()
        assertTrue("package is at most 256 characters" in pkg, pkg)
        assertTrue(adb.commands.isEmpty())
    }

    @Test
    fun fractionalIntIsRefused(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val e = client(adb).call("send_broadcast", "action" to "a.B", "extras" to listOf(extra("n", "int", "3.5"))).error()
        assertTrue("extra n: Not a whole number" in e, e)
        assertTrue(adb.commands.isEmpty())
    }

    @Test
    fun newlineInTitleIsQuoted(): Unit = runBlocking {
        val adb = FakeAgentAdb("getprop" to "34\n", "cmd notification post" to "__svwr_exit=0\n")
        client(adb).call("post_notification", "title" to "one\ntwo", "text" to "x").ok()
        assertTrue(adb.commands.any { "-t 'one\ntwo'" in it }, adb.commands.toString())
    }

    @Test
    fun errorReplyKeepsOnlyTheLastLines(): Unit = runBlocking {
        val noise = (1..40).joinToString("\n") { "noise line $it" }
        val adb = FakeAgentAdb("am broadcast" to "$noise\nError: boom\n__svwr_exit=1\n")
        val e = client(adb).call("send_broadcast", "action" to "a.B").error()
        assertTrue("Error: boom" in e && "noise line 40" in e, e)
        assertTrue("noise line 1\n" !in e && "noise line 30" !in e, e)
        assertTrue(e.length < 700, e.length.toString())
    }

    @Test
    fun componentAndPackageTogether(): Unit = runBlocking {
        val adb = FakeAgentAdb("am start" to "Status: ok\nLaunchState: COLD\nActivity: a/.B\nTotalTime: 5\n__svwr_exit=0\n")
        val c = client(adb)
        val e = c.call("start_activity", "component" to "a/.B", "package" to "other").error()
        assertTrue("component is in a, not other" in e, e)
        assertTrue(adb.commands.isEmpty())
        c.call("start_activity", "component" to "a/.B", "package" to "a").ok()
        assertTrue(adb.commands.single().contains("-n a/.B"), adb.commands.toString())
    }
}
