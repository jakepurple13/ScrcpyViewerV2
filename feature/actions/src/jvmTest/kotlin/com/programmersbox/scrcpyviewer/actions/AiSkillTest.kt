package com.programmersbox.scrcpyviewer.actions

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.cancel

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
        assertTrue("scrcpy-vwr-skill-version: 9" in frontmatter)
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
        listOf("**Off**, **Ask** or **Allow**", "Ask", "Allow", "mirror window", "Never install", "masked").forEach { assertTrue(it in section, it) }
    }

    @Test
    fun `phone tools section names every tool and shows recording around a test`() {
        val section = rendered.substringAfter("## Phone tools").substringBefore("\n## ")
        assertTrue(section != rendered, "section missing")
        listOf(
            "logcat_query", "logcat_wait_for", "bugreport_start", "bugreport_status", "bugreport_summary", "ui_tree",
            "list_apps", "app_info", "device_state", "list_actions", "screenshot", "recording_start", "recording_stop",
            "list_databases", "db_query", "list_dir", "pull_file", "check_accessibility", "performance_stats",
            "tap", "swipe", "type_text", "press_key", "launch_app", "stop_app", "clear_app_data", "set_permission", "open_link",
            "push_file", "set_device_setting", "run_action", "logcat_clear", "post_notification", "send_broadcast", "start_activity",
            "list_macros", "play_macro", "save_repro",
        ).forEach { assertTrue("`$it`" in section, it) }
        assertFalse("None of these tools change the phone" in section)
        assertTrue("### Change the phone" in section && "At **Ask**" in section && "ui_tree" in section.substringAfter("### Change the phone"))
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
    fun `emulator recipe names every tool and goes from list to stop`() {
        val section = rendered.substringAfter("### Emulators").substringBefore("\n### ")
        assertTrue(section != rendered, "section missing")
        listOf(
            "list_emulators", "list_android_versions", "create_emulator", "start_emulator", "stop_emulator", "delete_emulator",
        ).forEach { assertTrue("`$it`" in section, it) }
        listOf("See emulators", "Start and stop emulators", "Create emulators", "Delete emulators").forEach {
            assertTrue("**$it**" in section, it)
        }
        val recipe = section.substringAfter("To test on a new emulator:").substringBefore("The user has to act when:")
        var from = 0
        listOf("list_emulators", "create_emulator", "list_emulators", "start_emulator", "list_emulators", "start_session", "stop_emulator")
            .forEach { tool ->
                val at = recipe.indexOf("`$tool`", from)
                assertTrue(at >= 0, "$tool, in order")
                from = at + 1
            }
        val user = section.substringAfter("The user has to act when:")
        listOf("main window", "`licenseNeeded`", "install or update", "wiped", "Android version deleted").forEach { assertTrue(it in user, it) }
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

    private val skinInbox = Path.of("/tmp/data/skins-inbox")
    private val skinsDir = Path.of("/tmp/data/skins")
    private val skins = AiSkill.renderSkins(skinInbox, skinsDir)

    @Test
    fun skinsDocFillsEveryPlaceholder() {
        val placeholder = Regex("""\{\{[A-Z_]+}}""")
        assertFalse(placeholder.containsMatchIn(skins), "unfilled placeholder: ${placeholder.find(skins)?.value}")
        assertTrue(skinInbox.toString() in skins && skinsDir.toString() in skins)
    }

    @Test
    fun skinsDocListsEverySlotStateBorderPatternAndSample() {
        com.programmersbox.scrcpyviewer.skins.SkinSlot.entries.forEach { assertTrue("`${it.json}`" in skins, it.json) }
        com.programmersbox.scrcpyviewer.skins.SkinState.entries.forEach { assertTrue(it.json in skins, it.json) }
        com.programmersbox.scrcpyviewer.skins.BorderKind.entries.forEach { assertTrue("`${it.json}`" in skins, it.json) }
        com.programmersbox.scrcpyviewer.skins.PatternKind.entries.forEach { assertTrue("`${it.json}`" in skins, it.json) }
        com.programmersbox.scrcpyviewer.skins.MaterialBase.light.keys.forEach { assertTrue("`$it`" in skins, it) }
        com.programmersbox.scrcpyviewer.skins.BuiltinSkins.files.forEach { (_, p) -> assertTrue(p.second.name in skins, p.second.name) }
    }

    @Test
    fun skinsDocExamplesAreClean() {
        val blocks = Regex("```json\n(.*?)\n```", RegexOption.DOT_MATCHES_ALL).findAll(skins).map { it.groupValues[1] }.toList()
        assertTrue(blocks.isNotEmpty())
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Job())
        try {
            val repo = com.programmersbox.scrcpyviewer.skins.SkinRepository(
                java.nio.file.Files.createTempDirectory("skins-doc"), scope,
            ) { setOf("Trebuchet MS", "Impact") }.apply { start() }
            blocks.forEach { assertEquals(emptyList(), repo.check(it).problems, it.take(60)) }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun versionBumped() {
        assertEquals(9, AiSkill.VERSION)
    }

    @Test
    fun skinsDocHasImageSkinsSection() {
        assertTrue(Regex("(?m)^## .*Image skins").containsMatchIn(skins))
        listOf(
            "zip -r", "tar --format zip -c -f", "tar -a -c -f", "python3 -m zipfile -c", "rm -f", "PowerShell",
            "Rename-Item", "replaces the whole skin", "`<slug>/` in the skins folder", "outside the inbox and the skins folder",
            "wood@2x.png", "64 M pixels", "sections 2 and 7", ".vwrskin.tmp", "\"format\": 2", "\"slice\"", "\"pixelated\"", "\"repeat\"",
            "4096", "8 MB",
        ).forEach { assertTrue(it in skins, it) }
    }

    @Test
    fun imageExamplePacksClean() {
        val json = Regex("```json\n(.*?)\n```", RegexOption.DOT_MATCHES_ALL).findAll(skins).map { it.groupValues[1] }
            .first { "\"image\"" in it }
        val root = java.nio.file.Files.createTempDirectory("skin-doc-pack")
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Job())
        try {
            val folder = root.resolve("pack").also { java.nio.file.Files.createDirectories(it.resolve("images")) }
            java.nio.file.Files.writeString(folder.resolve("skin.json"), json)
            val paths = Regex("\"(images/[^\"]+)\"").findAll(json).map { it.groupValues[1] }.toSet()
            assertTrue(paths.isNotEmpty())
            paths.forEach { name ->
                val png = java.awt.image.BufferedImage(48, 48, java.awt.image.BufferedImage.TYPE_INT_RGB)
                for (y in 0 until 48) for (x in 0 until 48) png.setRGB(x, y, 0x808080)
                java.nio.file.Files.createDirectories(folder.resolve(name).parent)
                javax.imageio.ImageIO.write(png, "png", folder.resolve(name).toFile())
            }
            val zip = root.resolve("pack.vwrskin")
            java.util.zip.ZipOutputStream(java.nio.file.Files.newOutputStream(zip)).use { out ->
                java.nio.file.Files.walk(folder).filter { java.nio.file.Files.isRegularFile(it) }.forEach { f ->
                    out.putNextEntry(java.util.zip.ZipEntry(folder.relativize(f).toString().replace('\\', '/')))
                    out.write(java.nio.file.Files.readAllBytes(f))
                    out.closeEntry()
                }
            }
            val repo = com.programmersbox.scrcpyviewer.skins.SkinRepository(
                root.resolve("skins"), scope,
                { file, _ ->
                    val rgb = javax.imageio.ImageIO.read(file.toFile()).getRGB(24, 24)
                    0xFF000000L or (rgb.toLong() and 0xFFFFFF)
                },
            ) { setOf("Trebuchet MS", "Impact", "Georgia") }.apply { start() }
            assertEquals(emptyList(), repo.checkPackage(zip).problems)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun skillPointsToSkinsDoc() {
        assertTrue("Skins inbox: $skinInbox" in rendered)
        assertTrue("skins.md" in rendered)
    }

    @Test
    fun descriptionFitsAndMentionsLooks() {
        val description = rendered.substringAfter("---\n").substringBefore("\n---\n").lines()
            .first { it.startsWith("description: ") }.removePrefix("description: ")
        assertTrue(description.length <= 1024, "description is ${description.length} characters")
        assertTrue("vaporwave" in description)
        // A plain YAML scalar can't hold ": " or " #"; strict frontmatter parsers would drop the whole skill.
        assertFalse(": " in description, "YAML-breaking ': ' in the description")
        assertFalse(" #" in description, "YAML-breaking ' #' in the description")
    }
}
