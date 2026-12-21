package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.mode
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.ChangeMode
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.error
import com.programmersbox.scrcpyviewer.agent.obj
import com.programmersbox.scrcpyviewer.agent.ok
import com.programmersbox.scrcpyviewer.agent.text
import com.programmersbox.scrcpyviewer.agent.withSwitch
import io.modelcontextprotocol.kotlin.sdk.client.Client
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeviceSettingToolsTest {
    private var harness: AgentHarness? = null

    @AfterTest
    fun tearDown() {
        harness?.close()
    }

    private val device = Device("serial", DeviceState.Device, "device", "Pixel", "p", 1, false)
    private val mirror = FakeAgentMirror(open = mutableSetOf("serial"), modelName = "Galaxy A15")
    private val h get() = harness!!
    private val done = "__svwr_exit=0\n"
    private val withExit = " 2>&1; echo __svwr_exit=\$?"

    private suspend fun client(adb: FakeAgentAdb, mode: ChangeMode = ChangeMode.Allow, switchOn: Boolean = true): Client {
        val hh = AgentHarness(
            PhoneDeps(adb, { listOf(device) }, null, { Path.of("") }, { Path.of("") }, { emptyList() }, LogcatBuffers { null }, mirror = mirror),
        ).also { harness = it }
        hh.settings = hh.settings.mode(mode).withSwitch(AgentSwitch.DeviceSettings, switchOn)
        val port = hh.start()
        hh.openWindow()
        return hh.connect(port, "claude-code")
    }

    @Test
    fun darkModeReadsThenSets(): Unit = runBlocking {
        val adb = FakeAgentAdb("cmd uimode night yes" to done, "cmd uimode night" to "Night mode: no\n")
        val r = client(adb).call("set_device_setting", "name" to "dark_mode", "value" to true).ok().obj
        assertEquals(listOf("cmd uimode night", "cmd uimode night yes$withExit"), adb.commands)
        assertEquals("dark_mode", r["name"]!!.jsonPrimitive.content)
        assertEquals("false", r["previous"]!!.jsonPrimitive.content)
        assertEquals("true", r["now"]!!.jsonPrimitive.content)
    }

    @Test
    fun darkModeOffAndAutoPrevious(): Unit = runBlocking {
        val adb = FakeAgentAdb("cmd uimode night no" to done, "cmd uimode night" to "Night mode: auto\n")
        val r = client(adb).call("set_device_setting", "name" to "dark_mode", "value" to "false").ok().obj
        assertEquals("cmd uimode night no$withExit", adb.commands.last())
        assertEquals("auto", r["previous"]!!.jsonPrimitive.content)
    }

    @Test
    fun darkModeAutoIsAccepted(): Unit = runBlocking {
        val adb = FakeAgentAdb("cmd uimode night auto" to done, "cmd uimode night" to "Night mode: yes\n")
        val r = client(adb).call("set_device_setting", "name" to "dark_mode", "value" to "auto").ok().obj
        assertEquals("cmd uimode night auto$withExit", adb.commands.last())
        assertEquals("true", r["previous"]!!.jsonPrimitive.content)
        assertEquals("auto", r["now"]!!.jsonPrimitive.content)
    }

    @Test
    fun darkModePreviousCanBePassedBack(): Unit = runBlocking {
        for ((phone, word) in listOf("yes" to "true", "no" to "false", "auto" to "auto")) {
            val adb = FakeAgentAdb("cmd uimode night " to done, "cmd uimode night" to "Night mode: $phone\n")
            val c = client(adb)
            val prev = c.call("set_device_setting", "name" to "dark_mode", "value" to "auto").ok().obj["previous"]!!.jsonPrimitive.content
            assertEquals(word, prev)
            c.call("set_device_setting", "name" to "dark_mode", "value" to prev).ok()
            assertEquals("cmd uimode night $phone$withExit", adb.commands.last())
            harness?.close()
        }
    }

    @Test
    fun errorTextIsNotAPreviousValue(): Unit = runBlocking {
        val adb = FakeAgentAdb(
            "settings get system font_scale" to "Error: no such key\n", "settings put system" to done,
            "settings get global" to "Exception occurred\n", "(settings put global" to done,
        )
        val c = client(adb)
        assertTrue("previous" !in c.call("set_device_setting", "name" to "font_scale", "value" to 1.3).ok().obj)
        assertTrue("previous" !in c.call("set_device_setting", "name" to "animation_scale", "value" to 1).ok().obj)
    }

    @Test
    fun aFailingFirstAnimationPutSurfaces(): Unit = runBlocking {
        val adb = FakeAgentAdb("settings get global" to "1.0\n", "(settings put global" to "Error: denied\n__svwr_exit=1\n")
        val e = client(adb).call("set_device_setting", "name" to "animation_scale", "value" to 0).error()
        assertTrue("Error: denied" in e, e)
        assertEquals(
            "(settings put global window_animation_scale 0 && settings put global transition_animation_scale 0 && " +
                "settings put global animator_duration_scale 0)$withExit",
            adb.commands.last(),
        )
    }

    @Test
    fun fontScaleReadsThenSets(): Unit = runBlocking {
        val adb = FakeAgentAdb("settings get system font_scale" to "1.0\n", "settings put system font_scale" to done)
        val r = client(adb).call("set_device_setting", "name" to "font_scale", "value" to 1.3).ok().obj
        assertEquals(listOf("settings get system font_scale", "settings put system font_scale 1.3$withExit"), adb.commands)
        assertEquals("1.0", r["previous"]!!.jsonPrimitive.content)
        assertEquals("1.3", r["now"]!!.jsonPrimitive.content)
    }

    @Test
    fun unsetPreviousIsLeftOut(): Unit = runBlocking {
        val adb = FakeAgentAdb("settings get system font_scale" to "null\n", "settings put system font_scale" to done)
        val r = client(adb).call("set_device_setting", "name" to "font_scale", "value" to "2").ok().obj
        assertTrue("previous" !in r, r.toString())
        assertEquals("settings put system font_scale 2.0$withExit", adb.commands.last())
    }

    @Test
    fun animationScaleSetsAllThreeKeys(): Unit = runBlocking {
        val adb = FakeAgentAdb(
            "settings get global window_animation_scale" to "1.0\n",
            "settings get global transition_animation_scale" to "1.0\n",
            "settings get global animator_duration_scale" to "1.0\n",
            "(settings put global" to done,
        )
        val r = client(adb).call("set_device_setting", "name" to "animation_scale", "value" to 0).ok().obj
        assertEquals(
            "(settings put global window_animation_scale 0 && settings put global transition_animation_scale 0 && " +
                "settings put global animator_duration_scale 0)$withExit",
            adb.commands.last(),
        )
        assertEquals(3, adb.commands.count { it.startsWith("settings get global") })
        assertEquals("1.0", r["previous"]!!.jsonPrimitive.content)
        assertEquals("0", r["now"]!!.jsonPrimitive.content)
    }

    @Test
    fun animationScaleAcceptsTheListedValuesOnly(): Unit = runBlocking {
        val adb = FakeAgentAdb("settings get" to "1.0\n", "(settings put global" to done)
        val c = client(adb)
        for (v in listOf("0.5", "1.5", "5", "10", "1.0")) c.call("set_device_setting", "name" to "animation_scale", "value" to v).ok()
        c.call("set_device_setting", "name" to "animation_scale", "value" to "3").error()
        assertTrue(adb.commands.last().startsWith("(settings put global window_animation_scale 1 &&"), adb.commands.last())
    }

    @Test
    fun stayAwakeReadsThenSets(): Unit = runBlocking {
        val adb = FakeAgentAdb("settings get global stay_on_while_plugged_in" to "7\n", "svc power stayon" to done)
        val r = client(adb).call("set_device_setting", "name" to "stay_awake", "value" to false).ok().obj
        assertEquals(listOf("settings get global stay_on_while_plugged_in", "svc power stayon false$withExit"), adb.commands)
        assertEquals("true", r["previous"]!!.jsonPrimitive.content)
        assertEquals("false", r["now"]!!.jsonPrimitive.content)
    }

    @Test
    fun showTapsReadsThenSets(): Unit = runBlocking {
        val adb = FakeAgentAdb("settings get system show_touches" to "0\n", "settings put system show_touches" to done)
        val r = client(adb).call("set_device_setting", "name" to "show_taps", "value" to true).ok().obj
        assertEquals(listOf("settings get system show_touches", "settings put system show_touches 1$withExit"), adb.commands)
        assertEquals("false", r["previous"]!!.jsonPrimitive.content)
        assertEquals("true", r["now"]!!.jsonPrimitive.content)
    }

    @Test
    fun localeNeedsTheSettingsApp(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val c = client(adb, mode = ChangeMode.Ask)
        val e = c.call("set_device_setting", "name" to "locale", "value" to "fr-CA").error()
        assertEquals("Changing the language needs the phone's Settings app.", e)
        assertTrue(adb.commands.isEmpty())
        assertEquals(null, h.controller.confirm)
        assertEquals("serial · language needs Settings", h.activity.events.value.last().summary)
    }

    @Test
    fun theSwitchNamesWhatCanChange() {
        // Language can't be changed from here, so the switch doesn't name it.
        assertEquals("Dark mode, font size, animations, stay awake, show taps", AgentSwitch.DeviceSettings.description)
    }

    @Test
    fun failedSetShowsTheOutput(): Unit = runBlocking {
        val adb = FakeAgentAdb("settings get system show_touches" to "0\n", "settings put" to "Error: denied\n__svwr_exit=255\n")
        val e = client(adb).call("set_device_setting", "name" to "show_taps", "value" to true).error()
        assertTrue("Error: denied" in e, e)
    }

    @Test
    fun badValuesAreRefused(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val c = client(adb, mode = ChangeMode.Ask)
        val bad = listOf(
            "font_scale" to "50", "font_scale" to "0.5", "font_scale" to "2.1", "font_scale" to "abc", "font_scale" to "NaN",
            "animation_scale" to "-1", "animation_scale" to "2.5", "animation_scale" to "1; reboot",
            "locale" to "en; reboot", "locale" to "e", "locale" to "en-", "locale" to "",
            "dark_mode" to "maybe", "dark_mode" to "yes", "stay_awake" to "1", "show_taps" to "yes",
        )
        for ((name, value) in bad) {
            val e = c.call("set_device_setting", "name" to name, "value" to value).error()
            assertTrue("value" in e, "$name=$value: $e")
        }
        c.call("set_device_setting", "name" to "dark_mode").error()
        assertTrue(adb.commands.isEmpty(), adb.commands.toString())
        assertEquals(null, h.controller.confirm)
    }

    @Test
    fun unknownNameListsTheNames(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val c = client(adb, mode = ChangeMode.Ask)
        for (args in listOf(arrayOf("name" to "brightness", "value" to "1"), arrayOf("value" to "1"))) {
            val e = c.call("set_device_setting", *args).error()
            for (n in listOf("dark_mode", "font_scale", "animation_scale", "locale", "stay_awake", "show_taps")) assertTrue(n in e, e)
        }
        assertTrue(adb.commands.isEmpty())
        assertEquals(null, h.controller.confirm)
    }

    @Test
    fun switchOffRefuses(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val c = client(adb, switchOn = false)
        val t = c.call("set_device_setting", "name" to "dark_mode", "value" to true).text
        assertEquals("\"Change device settings\" is Off in Scrcpy Vwr Settings › AI › Phone. Ask the user to set it to Ask or Allow.", t)
        assertTrue(adb.commands.isEmpty())
    }
}
