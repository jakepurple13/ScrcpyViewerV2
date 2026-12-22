package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/** A check as Markdown, for a QA ticket: app, device and time, then each issue with its fix. */
fun a11yMarkdown(run: A11yRun.Done, device: String, zone: ZoneId = ZoneId.systemDefault()): String = buildString {
    append("# Accessibility check: ").append(escapeMarkdown(run.app)).append('\n')
    append(escapeMarkdown(device)).append(" · ").append(STAMP.format(Instant.ofEpochMilli(run.at).atZone(zone))).append("\n\n")
    run.skipped.forEach { (kind, why) -> append('_').append(kind.chip).append(" not checked: ").append(why).append("._\n\n") }
    if (run.issues.isEmpty()) append("No issues found.\n")
    run.issues.forEachIndexed { i, issue ->
        append(i + 1).append(". **").append(issue.kind.title).append("** (").append(issue.severity.name).append("): ")
            .append(escapeMarkdown(issue.detail)).append('\n')
        append("   Fix: ").append(issue.fix).append('\n')
    }
}

private val MARKDOWN_SPECIAL = Regex("""[\\`*_\[\]<>|~]""")

/**
 * [text] as plain Markdown text: the characters Markdown reads as markup get a backslash, and a line break becomes a
 * space (it would end the list item). Element text comes from the app under test, so it can hold any of them.
 */
internal fun escapeMarkdown(text: String): String =
    text.replace(Regex("\\s*[\\r\\n]+\\s*"), " ").replace(MARKDOWN_SPECIAL) { "\\" + it.value }
