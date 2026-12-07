package com.programmersbox.scrcpyviewer.actions

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AiSkillTest {
    private val inbox = Path.of("/tmp/data/actions-inbox")
    private val actionsFile = Path.of("/tmp/data/actions.json")
    private val rendered = AiSkill.render(inbox, actionsFile)

    @Test
    fun `render leaves no placeholders`() {
        // Literal `{{` stays: the skill documents it as the escape for a brace in commands.
        val placeholder = Regex("""\{\{[A-Z_]+}}""")
        assertFalse(placeholder.containsMatchIn(rendered), "unfilled placeholder: ${placeholder.find(rendered)?.value}")
    }

    @Test
    fun `render lists every icon in group order`() {
        val names = ActionIcons.groups.flatMap { it.icons }.map { it.name }
        assertTrue(names.joinToString(", ") in rendered)
    }

    @Test
    fun `frontmatter has name description and version`() {
        assertTrue(rendered.startsWith("---\nname: scrcpy-vwr-actions\n"))
        val frontmatter = rendered.substringAfter("---\n").substringBefore("\n---\n")
        assertTrue(frontmatter.lines().any { it.startsWith("description: ") })
        assertTrue("scrcpy-vwr-skill-version: 6" in frontmatter)
        assertTrue("network" in frontmatter.lines().first { it.startsWith("description: ") })
    }

    @Test
    fun `network section names every agent tool and the permission model`() {
        val section = rendered.substringAfter("## Debug network requests")
        assertTrue(section != rendered, "section missing")
        listOf(
            "list_devices", "capture_status", "apps_seen", "list_requests", "get_request", "wait_for_request",
            "export_curl", "export_mosquitto_pub", "start_capture", "stop_capture", "set_apps", "set_mode",
            "clear_capture", "save_har",
        ).forEach { assertTrue("`$it`" in section, it) }
        listOf("a switch turned off refuses them", "Ask me", "Allow", "mirror window", "Never install", "masked").forEach { assertTrue(it in section, it) }
    }

    @Test
    fun `phone tools section names every tool and shows recording around a test`() {
        val section = rendered.substringAfter("## Phone tools").substringBefore("\n## ")
        assertTrue(section != rendered, "section missing")
        listOf(
            "logcat_query", "logcat_wait_for", "bugreport_start", "bugreport_status", "bugreport_summary", "ui_tree",
            "list_apps", "app_info", "device_state", "list_actions", "screenshot", "recording_start", "recording_stop",
            "list_databases", "db_query", "list_dir", "pull_file",
            "tap", "swipe", "type_text", "press_key", "launch_app", "stop_app", "clear_app_data", "set_permission", "open_link",
            "push_file", "set_device_setting", "run_action", "logcat_clear",
        ).forEach { assertTrue("`$it`" in section, it) }
        assertFalse("None of these tools change the phone" in section)
        assertTrue("### Change the phone" in section && "Ask me" in section && "ui_tree" in section.substringAfter("### Change the phone"))
        assertTrue(section.indexOf("`recording_start`") < section.indexOf("`recording_stop`", section.indexOf("Record a test")))
        assertTrue("**Data** tab" in section)
    }

    @Test
    fun `phone tools section says to ask background or a window before start_session`() {
        val section = rendered.substringAfter("## Phone tools").substringBefore("\n## ")
        listOf("start_session", "stop_session").forEach { assertTrue("`$it`" in section, it) }
        val ask = section.indexOf("\"background or a window?\"")
        assertTrue(ask >= 0, "the question")
        assertTrue(ask < section.indexOf("`start_session`", ask), "ask first, then start_session")
    }

    @Test
    fun `render uses LF line endings`() {
        assertFalse('\r' in rendered)
    }

    @Test
    fun `installedVersion and installedInbox read back what render wrote`() {
        assertEquals(AiSkill.VERSION, AiSkill.installedVersion(rendered))
        assertEquals(inbox, AiSkill.installedInbox(rendered))
    }

    @Test
    fun `inbox marker line appears exactly once`() {
        assertEquals(1, rendered.lines().count { it.startsWith("Inbox folder: ") })
    }

    @Test
    fun `installedVersion and installedInbox are null for unrelated text`() {
        assertNull(AiSkill.installedVersion("---\nname: other\n---\n"))
        assertNull(AiSkill.installedInbox("---\nname: other\n---\n"))
    }

    @Test
    fun `paths with spaces are quoted in commands`() {
        val spaced = Path.of("/tmp/Jo Smith/actions-inbox")
        val text = AiSkill.render(spaced, Path.of("/tmp/Jo Smith/actions.json"))
        // Path.toString uses the OS separator (backslashes on Windows).
        assertTrue("\"$spaced\"" in text)
        assertEquals(spaced, AiSkill.installedInbox(text))
    }

    @Test
    fun `actions file path appears in the skill`() {
        assertTrue(actionsFile.toString() in rendered)
    }

    @Test
    fun `template loads from classpath`() {
        assertNotNull(AiSkill::class.java.getResource("/ai-skill/SKILL.md"))
    }
}
