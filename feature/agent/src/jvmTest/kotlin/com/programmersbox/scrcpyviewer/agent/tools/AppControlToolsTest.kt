package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.mode
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.ChangeMode
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.error
import com.programmersbox.scrcpyviewer.agent.ok
import com.programmersbox.scrcpyviewer.agent.text
import com.programmersbox.scrcpyviewer.agent.withSwitch
import com.programmersbox.scrcpyviewer.capture.COMPANION_PACKAGE
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetConfirm
import io.modelcontextprotocol.kotlin.sdk.client.Client
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AppControlToolsTest {
    private var harness: AgentHarness? = null

    @AfterTest
    fun tearDown() {
        harness?.close()
    }

    private val device = Device("serial", DeviceState.Device, "device", "Pixel", "p", 1, false)
    private val mirror = FakeAgentMirror(open = mutableSetOf("serial"), modelName = "Galaxy A15")

    private suspend fun client(
        adb: FakeAgentAdb,
        mode: ChangeMode = ChangeMode.Allow,
        configure: (AgentSettings) -> AgentSettings = { it },
    ): Client {
        val h = AgentHarness(
            PhoneDeps(adb, { listOf(device) }, null, { Path.of("") }, { Path.of("") }, { emptyList() }, LogcatBuffers { null }, mirror = mirror),
        ).also { harness = it }
        h.settings = configure(h.settings.mode(mode))
        val port = h.start()
        h.openWindow()
        return h.connect(port, "claude-code")
    }

    private val h get() = harness!!

    @Test
    fun launchRunsMonkeyWithTheLauncherCategory(): Unit = runBlocking {
        val adb = FakeAgentAdb("monkey" to "Events injected: 1\n## Network stats: elapsed time=5ms\n__svwr_exit=0\n")
        val c = client(adb)
        c.call("launch_app", "package" to "com.example.shop").ok()
        assertEquals(listOf("monkey -p 'com.example.shop' -c android.intent.category.LAUNCHER 1 2>&1; echo __svwr_exit=\$?"), adb.commands)
    }

    @Test
    fun launchWithoutALauncherScreenIsReadable(): Unit = runBlocking {
        val adb = FakeAgentAdb("monkey" to "** No activities found to run, monkey aborted.\n__svwr_exit=252\n")
        val e = client(adb).call("launch_app", "package" to "com.example.lib").error()
        assertEquals("com.example.lib has no launcher screen.", e)
    }

    @Test
    fun launchFailureShowsTheOutput(): Unit = runBlocking {
        val adb = FakeAgentAdb("monkey" to "monkey: unknown error\n__svwr_exit=1\n")
        val e = client(adb).call("launch_app", "package" to "com.example.shop").error()
        assertTrue("monkey: unknown error" in e, e)
    }

    @Test
    fun stopForceStops(): Unit = runBlocking {
        val adb = FakeAgentAdb("am force-stop" to "__svwr_exit=0\n")
        client(adb).call("stop_app", "package" to "com.example.shop").ok()
        assertEquals(listOf("am force-stop 'com.example.shop' 2>&1; echo __svwr_exit=\$?"), adb.commands)
    }

    @Test
    fun stopFailureShowsTheOutput(): Unit = runBlocking {
        val adb = FakeAgentAdb("am force-stop" to "Error: nope\n__svwr_exit=255\n")
        val e = client(adb).call("stop_app", "package" to "com.example.shop").error()
        assertTrue("Error: nope" in e, e)
    }

    @Test
    fun clearSaysTheDataWasDeleted(): Unit = runBlocking {
        val adb = FakeAgentAdb("pm clear" to "Success\n__svwr_exit=0\n")
        val r = client(adb).call("clear_app_data", "package" to "com.example.shop").ok()
        assertTrue("data was deleted" in r.text, r.text)
        assertEquals(listOf("pm clear 'com.example.shop' 2>&1; echo __svwr_exit=\$?"), adb.commands)
    }

    @Test
    fun clearFailureIsAnError(): Unit = runBlocking {
        val adb = FakeAgentAdb("pm clear" to "Failed\n__svwr_exit=0\n")
        val e = client(adb).call("clear_app_data", "package" to "com.example.shop").error()
        assertTrue("Failed" in e && "wasn't deleted" in e, e)
    }

    @Test
    fun grantAndRevoke(): Unit = runBlocking {
        val adb = FakeAgentAdb("pm " to "__svwr_exit=0\n")
        val c = client(adb)
        c.call("set_permission", "package" to "com.example.shop", "permission" to "android.permission.CAMERA", "granted" to true).ok()
        c.call("set_permission", "package" to "com.example.shop", "permission" to "android.permission.CAMERA", "granted" to false).ok()
        assertEquals(
            listOf(
                "pm grant 'com.example.shop' 'android.permission.CAMERA' 2>&1; echo __svwr_exit=\$?",
                "pm revoke 'com.example.shop' 'android.permission.CAMERA' 2>&1; echo __svwr_exit=\$?",
            ),
            adb.commands,
        )
    }

    @Test
    fun nonRuntimePermissionErrorsReadably(): Unit = runBlocking {
        val adb = FakeAgentAdb(
            "pm " to "Exception occurred while executing 'grant':\njava.lang.SecurityException: Permission android.permission.INTERNET " +
                "requested by com.example.shop is not a changeable permission type\n__svwr_exit=255\n",
        )
        val e = client(adb).call(
            "set_permission", "package" to "com.example.shop", "permission" to "android.permission.INTERNET", "granted" to true,
        ).error()
        assertTrue("android.permission.INTERNET" in e && "runtime" in e, e)
    }

    @Test
    fun grantedIsRequired(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val e = client(adb).call("set_permission", "package" to "com.example.shop", "permission" to "android.permission.CAMERA").error()
        assertTrue("granted" in e, e)
        assertTrue(adb.commands.isEmpty())
    }

    @Test
    fun openLinkQuotesTheUrl(): Unit = runBlocking {
        val adb = FakeAgentAdb("am start" to "Starting: Intent { act=android.intent.action.VIEW }\n__svwr_exit=0\n")
        client(adb).call("open_link", "url" to "https://example.com/a?b=1&c=it's;x").ok()
        assertEquals(
            listOf("am start -a android.intent.action.VIEW -d 'https://example.com/a?b=1&c=it'\\''s;x' 2>&1; echo __svwr_exit=\$?"),
            adb.commands,
        )
    }

    @Test
    fun openLinkNobodyHandlesIsReadable(): Unit = runBlocking {
        val adb = FakeAgentAdb("am start" to "Error: Activity not started, unable to resolve Intent { act=android.intent.action.VIEW dat=foo://x }\n__svwr_exit=0\n")
        val e = client(adb).call("open_link", "url" to "foo://x").error()
        assertTrue("Nothing on the phone opens" in e, e)
    }

    @Test
    fun badArgumentsNeverReachAdbOrAsk(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val c = client(adb, mode = ChangeMode.Ask)
        for (tool in listOf("launch_app", "stop_app", "clear_app_data")) {
            for (bad in listOf("shop", "com.example; rm -rf /", "1com.x", "")) {
                val e = c.call(tool, "package" to bad).error()
                assertTrue("package" in e, "$tool $bad: $e")
            }
        }
        for (p in listOf("android permission", "a;b", "", "x'y")) {
            c.call("set_permission", "package" to "com.example.shop", "permission" to p, "granted" to true).error()
        }
        c.call("set_permission", "package" to "shop", "permission" to "android.permission.CAMERA", "granted" to true).error()
        for (u in listOf("", "a b", "https://x.com/\nrm", "https://x.com/\u0007", "https://x.com/" + "a".repeat(2000))) {
            c.call("open_link", "url" to u).error()
        }
        assertTrue(adb.commands.isEmpty())
        assertEquals(null, h.controller.confirm)
    }

    @Test
    fun openLinkRefusesUnsafeSchemes(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val c = client(adb, mode = ChangeMode.Ask)
        for (u in listOf("javascript:alert(1)", "JavaScript:x", " intent:#Intent;end", "INTENT://x#Intent;end", "file:///sdcard/a", "File:/x", "content://media/x", "\tcontent:x")) {
            val e = c.call("open_link", "url" to u).error()
            assertTrue("javascript:, intent:, file: and content:" in e, "$u: $e")
        }
        assertTrue(adb.commands.isEmpty())
        assertEquals(null, h.controller.confirm, "refused before the gate")
    }

    @Test
    fun oddUrlsStayOneQuotedWord(): Unit = runBlocking {
        val adb = FakeAgentAdb("am start" to "Starting: Intent { act=android.intent.action.VIEW }\n__svwr_exit=0\n")
        val c = client(adb)
        for (u in listOf("-n com.evil/.Main", "\$(reboot)", "`reboot`", "https://x.com/\$(id)`id`").map { it.replace(" ", "%20") }) {
            c.call("open_link", "url" to u).ok()
        }
        assertEquals(
            listOf("'-n%20com.evil/.Main'", "'\$(reboot)'", "'`reboot`'", "'https://x.com/\$(id)`id`'")
                .map { "am start -a android.intent.action.VIEW -d $it 2>&1; echo __svwr_exit=\$?" },
            adb.commands,
        )
    }

    @Test
    fun theCompanionAppIsProtected(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val c = client(adb, mode = ChangeMode.Ask)
        val msg = "Scrcpy Vwr Capture is part of Scrcpy Vwr; change it from the app instead."
        assertEquals(msg, c.call("clear_app_data", "package" to COMPANION_PACKAGE).error())
        assertEquals(msg, c.call("stop_app", "package" to COMPANION_PACKAGE).error())
        assertEquals(msg, c.call("set_permission", "package" to COMPANION_PACKAGE, "permission" to "android.permission.CAMERA", "granted" to false).error())
        assertTrue(adb.commands.isEmpty())
        assertEquals(null, h.controller.confirm, "refused before the gate")
    }

    @Test
    fun developmentPermissionsAreRefused(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val c = client(adb, mode = ChangeMode.Ask)
        for (p in listOf("WRITE_SECURE_SETTINGS", "READ_LOGS", "DUMP", "PACKAGE_USAGE_STATS", "INTERACT_ACROSS_USERS")) {
            for (granted in listOf(true, false)) {
                val e = c.call("set_permission", "package" to "com.example.shop", "permission" to "android.permission.$p", "granted" to granted).error()
                assertEquals("android.permission.$p is a development permission; grant it from a computer shell yourself if you mean to.", e)
            }
        }
        assertTrue(adb.commands.isEmpty())
        assertEquals(null, h.controller.confirm, "refused before the gate")
    }

    @Test
    fun theFirstCallAsks(): Unit = runBlocking {
        val adb = FakeAgentAdb("am force-stop" to "__svwr_exit=0\n")
        val c = client(adb, mode = ChangeMode.Ask)
        val call = h.bg().async { c.call("stop_app", "package" to "com.example.shop") }
        h.until { h.controller.confirm is NetConfirm.AgentControl }
        assertEquals("Let Claude Code open and stop apps on Galaxy A15?", h.onUi { h.controller.confirm!!.title })
        assertTrue(adb.commands.isEmpty(), "nothing runs before the user answers")
        h.onUi { h.controller.allowAgentControl(h.controller.confirm!!) }
        withTimeout(10_000) { call.await() }.ok()
        assertEquals(1, adb.commands.size)
    }

    @Test
    fun switchOffRefusesEveryTool(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val c = client(adb) { it.withSwitch(AgentSwitch.AppControl, false) }
        val msg = "\"Open, stop and reset apps\" is Off in Scrcpy Vwr Settings › AI › Phone. Ask the user to set it to Ask or Allow."
        assertEquals(msg, c.call("launch_app", "package" to "com.example.shop").text)
        assertEquals(msg, c.call("stop_app", "package" to "com.example.shop").text)
        assertEquals(msg, c.call("clear_app_data", "package" to "com.example.shop").text)
        assertEquals(msg, c.call("set_permission", "package" to "com.example.shop", "permission" to "a.B", "granted" to true).text)
        assertEquals(msg, c.call("open_link", "url" to "https://example.com").text)
        assertTrue(adb.commands.isEmpty())
    }
}
