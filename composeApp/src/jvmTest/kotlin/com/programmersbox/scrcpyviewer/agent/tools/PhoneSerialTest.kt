package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.BadArgs
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class PhoneSerialTest {
    private val harness = AgentHarness()

    @AfterTest
    fun tearDown() = harness.close()

    private fun phone(serial: String, state: DeviceState = DeviceState.Device) =
        Device(serial, state, state.name.lowercase(), "Pixel", "p", 1, false)

    @Test
    fun serialLeftOutWithTwoPhonesListsThem() {
        val e = assertFailsWith<BadArgs> { resolvePhoneSerial(null, emptySet(), listOf(phone("AAA"), phone("BBB"))) }
        assertTrue("AAA" in e.message.orEmpty() && "BBB" in e.message.orEmpty(), e.message)
    }

    @Test
    fun serialLeftOutUsesTheOnlyAttachedPhone() {
        assertEquals("AAA", resolvePhoneSerial(null, emptySet(), listOf(phone("AAA"))))
    }

    @Test
    fun serialLeftOutUsesTheOnlyMirroredPhone() {
        assertEquals("BBB", resolvePhoneSerial(null, setOf("BBB"), listOf(phone("AAA"), phone("BBB"))))
    }

    @Test
    fun serialLeftOutWithNoPhoneSaysSo() {
        val e = assertFailsWith<BadArgs> { resolvePhoneSerial(null, emptySet(), emptyList()) }
        assertTrue("No phone" in e.message.orEmpty(), e.message)
    }

    @Test
    fun unauthorizedPhoneIsExplained() {
        val devices = listOf(phone("AAA", DeviceState.Unauthorized))
        val named = assertFailsWith<BadArgs> { resolvePhoneSerial("AAA", emptySet(), devices) }
        assertTrue("AAA is unauthorized" in named.message.orEmpty(), named.message)
        // Also when it is the only mirrored phone.
        val mirrored = assertFailsWith<BadArgs> { resolvePhoneSerial(null, setOf("AAA"), devices) }
        assertTrue("is unauthorized" in mirrored.message.orEmpty(), mirrored.message)
    }

    @Test
    fun offlinePhoneIsExplained() {
        val e = assertFailsWith<BadArgs> { resolvePhoneSerial("AAA", emptySet(), listOf(phone("AAA", DeviceState.Offline))) }
        assertTrue("AAA is offline. Ask the user to unlock it" in e.message.orEmpty(), e.message)
    }

    @Test
    fun aSerialNotAttachedIsRefused() {
        val e = assertFailsWith<BadArgs> { resolvePhoneSerial("ZZZ", emptySet(), listOf(phone("AAA"))) }
        assertTrue("ZZZ isn't attached" in e.message.orEmpty(), e.message)
    }

    @Test
    fun everyToolDescriptionNamesItsSwitch(): Unit = runBlocking {
        val client = harness.connect(harness.start(), "claude-code")
        val tools = client.listTools().tools
        val lines = AgentSwitch.entries.map(AgentToolsImpl::switchLine)
        // list_devices and stop_capture are never refused, so no switch governs them.
        val unswitched = setOf("list_devices", "stop_capture")
        tools.filter { it.name !in unswitched }.forEach { tool ->
            assertTrue(lines.any { tool.description.orEmpty().endsWith(it) }, "${tool.name} names no switch: ${tool.description}")
        }
        assertTrue(tools.filter { it.name in unswitched }.none { "Switch:" in it.description.orEmpty() })
        assertTrue(
            tools.first { it.name == "set_mode" }.description.orEmpty()
                .endsWith("Switch: Start, stop and pick apps (Settings › AI › Network)."),
        )
        assertTrue(
            tools.first { it.name == "list_requests" }.description.orEmpty()
                .endsWith("Switch: Read captures (Settings › AI › Network)."),
        )
    }
}
