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
        val governing = mapOf(
            "capture_status" to AgentSwitch.CaptureRead, "apps_seen" to AgentSwitch.CaptureRead,
            "list_requests" to AgentSwitch.CaptureRead, "get_request" to AgentSwitch.CaptureRead,
            "wait_for_request" to AgentSwitch.CaptureRead,
            "export_curl" to AgentSwitch.Export, "export_mosquitto_pub" to AgentSwitch.Export,
            "start_capture" to AgentSwitch.CaptureControl, "set_apps" to AgentSwitch.CaptureControl,
            "set_mode" to AgentSwitch.CaptureControl,
            "clear_capture" to AgentSwitch.ClearSave, "save_har" to AgentSwitch.ClearSave,
            "logcat_query" to AgentSwitch.LogcatRead, "logcat_wait_for" to AgentSwitch.LogcatRead,
            "bugreport_start" to AgentSwitch.BugReports, "bugreport_status" to AgentSwitch.BugReports,
            "bugreport_summary" to AgentSwitch.BugReports,
            "ui_tree" to AgentSwitch.ScreenLayout, "screenshot" to AgentSwitch.Screenshots,
            "recording_start" to AgentSwitch.ScreenRecording, "recording_stop" to AgentSwitch.ScreenRecording,
            "list_apps" to AgentSwitch.AppsList, "app_info" to AgentSwitch.AppsList,
            "list_databases" to AgentSwitch.AppDatabases, "db_query" to AgentSwitch.AppDatabases,
            "list_dir" to AgentSwitch.FilesPull, "pull_file" to AgentSwitch.FilesPull,
            "device_state" to AgentSwitch.DeviceState, "list_actions" to AgentSwitch.ActionsList,
            "tap" to AgentSwitch.Input, "swipe" to AgentSwitch.Input, "type_text" to AgentSwitch.Input,
            "press_key" to AgentSwitch.Input,
            "launch_app" to AgentSwitch.AppControl, "stop_app" to AgentSwitch.AppControl,
            "clear_app_data" to AgentSwitch.AppControl, "set_permission" to AgentSwitch.AppControl,
            "open_link" to AgentSwitch.AppControl, "push_file" to AgentSwitch.FilesPush,
            "post_notification" to AgentSwitch.PostNotifications, "send_broadcast" to AgentSwitch.SendBroadcasts,
            "start_activity" to AgentSwitch.StartActivities,
            "set_device_setting" to AgentSwitch.DeviceSettings, "run_action" to AgentSwitch.RunActions,
            "list_macros" to AgentSwitch.MacrosList, "play_macro" to AgentSwitch.MacrosPlay,
            "save_repro" to AgentSwitch.SaveRepros,
            "logcat_clear" to AgentSwitch.LogcatClear,
            "start_session" to AgentSwitch.Sessions, "stop_session" to AgentSwitch.Sessions,
            "set_network_conditions" to AgentSwitch.NetworkConditions, "clear_network_conditions" to AgentSwitch.NetworkConditions,
            "list_emulators" to AgentSwitch.EmulatorsList, "list_android_versions" to AgentSwitch.EmulatorsList,
            "create_emulator" to AgentSwitch.EmulatorsCreate, "delete_emulator" to AgentSwitch.EmulatorsDelete,
            "start_emulator" to AgentSwitch.EmulatorsRun, "stop_emulator" to AgentSwitch.EmulatorsRun,
            "check_accessibility" to AgentSwitch.CheckAccessibility, "performance_stats" to AgentSwitch.ReadPerformance,
        )
        // list_devices and stop_capture are never refused, so no switch governs them.
        val unswitched = setOf("list_devices", "stop_capture")
        tools.filter { it.name !in unswitched }.forEach { tool ->
            val switch = governing[tool.name] ?: error("${tool.name} has no governing switch in this test")
            assertTrue(
                tool.description.orEmpty().endsWith(AgentToolsImpl.switchLine(switch)),
                "${tool.name} must end with ${switch.title}'s line: ${tool.description}",
            )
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
