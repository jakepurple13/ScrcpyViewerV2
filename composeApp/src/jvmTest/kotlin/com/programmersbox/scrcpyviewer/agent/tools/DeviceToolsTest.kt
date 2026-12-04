package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.error
import com.programmersbox.scrcpyviewer.agent.obj
import com.programmersbox.scrcpyviewer.agent.ok
import com.programmersbox.scrcpyviewer.agent.withSwitch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeviceToolsTest {
    private var harness: AgentHarness? = null

    @AfterTest
    fun tearDown() {
        harness?.close()
    }

    private val device = Device("serial", DeviceState.Device, "device", "Pixel", "p", 1, false)
    private val out = checkNotNull(javaClass.getResource("/agent/device_state.txt")).readText()

    private fun harness(adb: FakeAgentAdb, settings: AgentSettings? = null) = AgentHarness(
        PhoneDeps(adb, { listOf(device) }, null, { Path.of("") }, { Path.of("") }, { emptyList() }, LogcatBuffers { null }),
        settings,
    ).also { harness = it }

    @Test
    fun deviceStateParsesTheFixture() {
        val s = parseDeviceState(out)
        assertEquals(100, s.battery)
        assertEquals(true, s.charging)
        assertEquals("wifi", s.network)
        assertEquals("en-US", s.locale)
        assertEquals(true, s.darkMode)
        assertEquals(1.0f, s.fontScale)
        assertEquals(listOf(1.0f, 1.0f, 1.0f), s.animationScales)
        assertEquals("1080x2340", s.screen)
        assertEquals(450, s.density)
        assertEquals("16", s.android)
        assertEquals(36, s.sdk)
    }

    @Test
    fun overridesWinAndNetworkKinds() {
        val s = parseDeviceState(
            "--- wm_size\nPhysical size: 1080x2340\nOverride size: 720x1560\n" +
                "--- wm_density\nPhysical density: 450\nOverride density: 300\n" +
                "--- locale\n\n--- product_locale\nfr-FR\n--- font_scale\nnull\n--- night\nNight mode: no\n" +
                "--- network\nActive default network: 5\n  NetworkAgentInfo{network{5}  handle{1}  ni{MOBILE CONNECTED extra: x}\n",
        )
        assertEquals("720x1560", s.screen)
        assertEquals(300, s.density)
        assertEquals("fr-FR", s.locale)
        assertNull(s.fontScale)
        assertEquals(false, s.darkMode)
        assertEquals("mobile", s.network)
        assertEquals("none", parseDeviceState("--- network\nActive default network: none\n").network)
    }

    @Test
    fun unknownValuesStayNull() {
        val s = parseDeviceState("--- battery\n--- night\n--- font_scale\n--- window_anim\nnull\n--- network\n--- sdk\n")
        assertNull(s.battery)
        assertNull(s.charging)
        assertNull(s.network)
        assertNull(s.locale)
        assertNull(s.darkMode)
        assertNull(s.fontScale)
        assertEquals(listOf(null, null, null), s.animationScales)
        assertNull(s.screen)
        assertNull(s.density)
        assertNull(s.android)
        assertNull(s.sdk)
        assertEquals(parseDeviceState(""), s)
    }

    @Test
    fun deviceStateRunsOneShellCall(): Unit = runBlocking {
        val adb = FakeAgentAdb("echo '--- battery'" to out)
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("device_state", "serial" to "serial").ok().obj
        assertEquals("100", r["battery"]!!.jsonPrimitive.content)
        assertEquals("wifi", r["network"]!!.jsonPrimitive.content)
        assertEquals("serial · 100%", h.activity.events.value.single().summary)
        val command = adb.commands.single()
        for (part in listOf("dumpsys battery", "cmd uimode night", "wm size", "wm density", "ro.build.version.sdk", "dumpsys connectivity")) {
            assertTrue(part in command, "$part in $command")
        }
    }

    @Test
    fun switchOffRefuses(): Unit = runBlocking {
        val base = AgentSettings(enabled = true, key = "k")
        val h = harness(FakeAgentAdb(), base.withSwitch(AgentSwitch.DeviceState, false))
        val client = h.connect(h.start(), "claude-code")
        val msg = "\"Read device state\" is off in Scrcpy Vwr Settings › AI › Phone. Ask the user to turn it on."
        assertEquals(msg, client.call("device_state", "serial" to "serial").error())
    }
}
