package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import com.programmersbox.scrcpyviewer.inspect.Bounds
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

class A11yMarkdownTest {
    private val node = ScreenNode("android.widget.ImageButton", "p:id/x", null, null, Bounds(0, 0, 1, 1), "p", true, false, false, false, false, true, false, emptyList())
    private val at = Instant.parse("2026-12-21T09:41:00Z").toEpochMilli()

    @Test
    fun markdownLists() {
        val done = A11yRun.Done(
            listOf(
                A11yIssue(IssueKind.Labels, Severity.Error, node, "ImageButton #x has no content description.", "Add contentDescription = \"…\"."),
                A11yIssue(IssueKind.Targets, Severity.Warning, node, "#x is 1 × 1 dp. Minimum is 48 × 48 dp.", "Use Modifier.minimumInteractiveComponentSize()."),
            ),
            app = "com.trailhead", at = at,
        )
        assertEquals(
            """
            # Accessibility check: com.trailhead
            Pixel 8 · 2026-12-21 09:41

            1. **No label** (Error): ImageButton #x has no content description.
               Fix: Add contentDescription = "…".
            2. **Small touch target** (Warning): #x is 1 × 1 dp. Minimum is 48 × 48 dp.
               Fix: Use Modifier.minimumInteractiveComponentSize().

            """.trimIndent(),
            a11yMarkdown(done, "Pixel 8", ZoneOffset.UTC),
        )
    }

    @Test
    fun markdownSaysNoneFound() {
        assertEquals(
            "# Accessibility check: com.trailhead\nPixel 8 · 2026-12-21 09:41\n\nNo issues found.\n",
            a11yMarkdown(A11yRun.Done(emptyList(), "com.trailhead", at), "Pixel 8", ZoneOffset.UTC),
        )
    }

    @Test
    fun markdownSaysWhatWasNotChecked() {
        val done = A11yRun.Done(emptyList(), "com.trailhead", at, skipped = mapOf(IssueKind.Contrast to "no mirror frame"))
        assertEquals(
            "# Accessibility check: com.trailhead\nPixel 8 · 2026-12-21 09:41\n\n_Contrast not checked: no mirror frame._\n\nNo issues found.\n",
            a11yMarkdown(done, "Pixel 8", ZoneOffset.UTC),
        )
    }

    @Test
    fun markdownEscapesElementText() {
        val done = A11yRun.Done(
            listOf(A11yIssue(IssueKind.Contrast, Severity.Warning, node, "“*Sale* [50%] <b>_now_</b>\n`code` | a\\b”: #B5B3AA on #FBFAF6 is 2.0:1.", "Darken.")),
            app = "com.example", at = at,
        )
        val md = a11yMarkdown(done, "My_Phone", ZoneOffset.UTC)
        assertEquals(
            "1. **Low contrast** (Warning): “\\*Sale\\* \\[50%\\] \\<b\\>\\_now\\_\\</b\\> \\`code\\` \\| a\\\\b”: #B5B3AA on #FBFAF6 is 2.0:1.",
            md.lines().first { it.startsWith("1.") },
        )
        assertEquals("My\\_Phone · 2026-12-21 09:41", md.lines()[1])
    }

    @Test
    fun identicalIssuesGetOwnNumbers() {
        val issue = A11yIssue(IssueKind.Labels, Severity.Error, node, "same", "fix")
        val done = A11yRun.Done(listOf(issue, issue, issue), "p", at)
        assertEquals(listOf(1, 2, 3), numbered(done, null).map { it.first })
        assertEquals(listOf(2), numbered(done.copy(issues = listOf(issue.copy(kind = IssueKind.Targets), issue, issue.copy(kind = IssueKind.Targets))), IssueKind.Labels).map { it.first })
    }
}
