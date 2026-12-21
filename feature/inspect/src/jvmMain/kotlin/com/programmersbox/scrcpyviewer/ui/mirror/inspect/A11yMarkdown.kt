package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

/** A check as Markdown, for a QA ticket: app, device and time, then each issue with its fix. */
fun a11yMarkdown(run: A11yRun.Done, device: String, zone: ZoneId = ZoneId.systemDefault()): String = buildString {
    append("# Accessibility check: ").append(run.app).append('\n')
    append(device).append(" · ").append(STAMP.format(Instant.ofEpochMilli(run.at).atZone(zone))).append("\n\n")
    run.skipped.forEach { (kind, why) -> append('_').append(kind.chip).append(" not checked: ").append(why).append("._\n\n") }
    if (run.issues.isEmpty()) append("No issues found.\n")
    run.issues.forEachIndexed { i, issue ->
        append(i + 1).append(". **").append(issue.kind.title).append("** (").append(issue.severity.name).append("): ")
            .append(issue.detail).append('\n')
        append("   Fix: ").append(issue.fix).append('\n')
    }
}
