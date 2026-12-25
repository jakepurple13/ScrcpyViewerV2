package com.programmersbox.scrcpyviewer.actions

import com.programmersbox.scrcpyviewer.skins.BorderKind
import com.programmersbox.scrcpyviewer.skins.BuiltinSkins
import com.programmersbox.scrcpyviewer.skins.MaterialBase
import com.programmersbox.scrcpyviewer.skins.PatternKind
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import java.nio.file.Path

/** The bundled AI skill (`ai-skill/SKILL.md`) that teaches AI coding CLIs to write actions into the inbox. */
object AiSkill {
    const val FOLDER = "scrcpy-vwr-actions"
    const val VERSION = 9

    private const val INBOX_MARKER = "Inbox folder: "
    private val versionLine = Regex("""^\s*scrcpy-vwr-skill-version:\s*(\d+)\s*$""", RegexOption.MULTILINE)

    private val template: String by lazy {
        val url = checkNotNull(AiSkill::class.java.getResource("/ai-skill/SKILL.md")) { "ai-skill/SKILL.md missing" }
        url.readText()
    }

    private val skinsTemplate: String by lazy {
        val url = checkNotNull(AiSkill::class.java.getResource("/ai-skill/skins.md")) { "ai-skill/skins.md missing" }
        url.readText()
    }

    /**
     * The skill text with this app's [inbox], [actionsFile], [skinInbox], skill version and icon names filled in.
     * [skinInbox] defaults to `skins-inbox` beside [inbox], where the app watches for skins.
     */
    // A Windows checkout (core.autocrlf) bundles the template with CRLF; the installed skill is always LF.
    fun render(inbox: Path, actionsFile: Path, skinInbox: Path = inbox.resolveSibling(SKIN_INBOX)): String = template
        .replace("\r\n", "\n")
        .replace("{{SKILL_VERSION}}", VERSION.toString())
        .replace("{{INBOX_DIR}}", inbox.toString())
        .replace("{{ACTIONS_FILE}}", actionsFile.toString())
        .replace("{{SKIN_INBOX_DIR}}", skinInbox.toString())
        .replace("{{ICONS}}", ActionIcons.groups.flatMap { it.icons }.joinToString(", ") { it.name })

    /**
     * `skins.md`, the skin format and how to make a look, with [skinInbox], [skinsDir] and the format's own lists
     * (parts and their states, border kinds, patterns, color roles, sample names) filled in from the code.
     */
    fun renderSkins(skinInbox: Path, skinsDir: Path): String = skinsTemplate
        .replace("\r\n", "\n")
        .replace("{{SKIN_INBOX_DIR}}", skinInbox.toString())
        .replace("{{SKINS_DIR}}", skinsDir.toString())
        .replace("{{BORDERS}}", BorderKind.entries.joinToString(", ") { "`${it.json}`" })
        .replace("{{PATTERNS}}", PatternKind.entries.joinToString(", ") { "`${it.json}`" })
        .replace("{{ROLES}}", MaterialBase.light.keys.joinToString(", ") { "`$it`" })
        .replace("{{SAMPLES}}", BuiltinSkins.files.joinToString(", ") { (_, p) -> p.second.name })
        .replace("{{SAMPLE_FONTS}}", BuiltinSkins.files.flatMap { (_, p) -> listOfNotNull(p.second.type.font, p.second.type.display) }
            .distinct().joinToString(", "))
        .replace("{{SLOTS}}", SkinSlot.entries.joinToString("\n") { slot ->
            val states = SkinState.entries.filter { it in slot.states }.joinToString(", ") { it.json }
            "- `${slot.json}`: ${states.ifEmpty { "none" }}"
        })

    /** Beside the actions inbox in the data dir. */
    const val SKIN_INBOX = "skins-inbox"
    const val SKINS = "skins"

    /** The skill version in an installed SKILL.md's frontmatter, or null when absent. */
    fun installedVersion(text: String): Int? =
        versionLine.find(frontmatter(text))?.groupValues?.get(1)?.toIntOrNull()

    /** The inbox path an installed SKILL.md was rendered with, or null when absent. */
    fun installedInbox(text: String): Path? = text.lineSequence()
        .firstOrNull { it.startsWith(INBOX_MARKER) }
        ?.removePrefix(INBOX_MARKER)
        ?.trimEnd()
        ?.takeIf { it.isNotEmpty() }
        ?.let { runCatching { Path.of(it) }.getOrNull() }

    private fun frontmatter(text: String): String {
        val normalized = text.replace("\r\n", "\n")
        if (!normalized.startsWith("---\n")) return ""
        return normalized.removePrefix("---\n").substringBefore("\n---", missingDelimiterValue = "")
    }
}
