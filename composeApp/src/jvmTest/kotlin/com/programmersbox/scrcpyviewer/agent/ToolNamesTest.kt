package com.programmersbox.scrcpyviewer.agent

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ToolNamesTest {
    @Test
    fun `at most eight names, and more sessions of a counted name still get in`() {
        val names = ToolNames(max = 8) { emptySet() }
        repeat(8) { assertTrue(names.claim(Any(), "tool $it")) }
        assertFalse(names.claim(Any(), "tool 8"))
        assertTrue(names.claim(Any(), "tool 3"))
    }

    @Test
    fun `a name is freed when its sessions close and nothing else holds it`() {
        val elsewhere = mutableSetOf<String>()
        val names = ToolNames(max = 2) { elsewhere.toSet() }
        val a1 = Any()
        val a2 = Any()
        assertTrue(names.claim(a1, "a"))
        assertTrue(names.claim(a2, "a"))
        assertTrue(names.claim(Any(), "b"))
        assertFalse(names.claim(Any(), "c"))
        names.release(a1)
        assertFalse(names.claim(Any(), "c"), "a still has a session")
        // A watch list or grant keeps the name counted after its last session closed.
        elsewhere += "a"
        names.release(a2)
        assertFalse(names.claim(Any(), "c"))
        elsewhere -= "a"
        assertTrue(names.claim(Any(), "c"))
    }

    @Test
    fun `names held only elsewhere count too`() {
        val names = ToolNames(max = 2) { setOf("x", "y") }
        assertFalse(names.claim(Any(), "z"))
        assertTrue(names.claim(Any(), "x"))
    }

    @Test
    fun noRemoteAccessTools() {
        val banned = listOf("link", "relay", "forget", "remote")
        // open_link opens a URL on the phone; it has nothing to do with remote links.
        val allowed = setOf("open_link")
        val bad = AgentToolsImpl.TOOL_NAMES.filter { n -> n !in allowed && banned.any { n.contains(it, ignoreCase = true) } }
        assertTrue(bad.isEmpty(), "agents must not get remote-access tools: $bad")
    }

    @Test
    fun `the server instructions name every Phone tool and keep the adb line`() {
        val text = AgentServer.INSTRUCTIONS
        for (tool in listOf(
            "logcat_query", "logcat_wait_for", "bugreport_start", "bugreport_status", "bugreport_summary", "ui_tree",
            "list_apps", "app_info", "device_state", "list_actions", "screenshot", "recording_start", "recording_stop",
            "list_databases", "db_query", "list_dir", "pull_file",
        )) {
            assertTrue(tool in text, "instructions name $tool")
        }
        assertTrue("Use these tools rather than adb" in text)
        assertFalse("No Phone tool changes the phone" in text)
        for (tool in listOf(
            "tap", "swipe", "type_text", "press_key", "launch_app", "stop_app", "clear_app_data", "set_permission", "open_link",
            "push_file", "set_device_setting", "run_action", "logcat_clear",
        )) {
            assertTrue(Regex("\\b$tool\\b").containsMatchIn(text), "instructions name change tool $tool")
        }
        assertTrue("mirror window open" in text && "Ask me" in text && "Allow" in text && "a switch turned off refuses it" in text)
        assertTrue("don't retry for a minute" in text.substringAfter("Phone tools"), "the phone part repeats the no-retry rule")
        assertTrue("Data tab" in text && "Database tab" !in text)
        assertTrue("never asks first" in text, "recording is not gated")
        assertTrue("recording_stop after" in text)
        assertTrue("Downloads/Scrcpy Vwr/agent" in text)
    }

    @Test
    fun `the server instructions say to ask background or a window before start_session`() {
        val text = AgentServer.INSTRUCTIONS
        assertTrue(Regex("\\bstart_session\\b").containsMatchIn(text) && Regex("\\bstop_session\\b").containsMatchIn(text))
        assertTrue("\"background or a window?\"" in text)
        assertTrue(text.indexOf("\"background or a window?\"") < text.indexOf("start_session", text.indexOf("\"background or a window?\"")))
    }
}
