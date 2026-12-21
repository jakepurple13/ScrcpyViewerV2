package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.capture.CompanionMismatch
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.settings.click
import com.programmersbox.scrcpyviewer.ui.settings.key
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The Network tab at 360, 520, 700 and 1000 dp windows: setup and watching keep their primary action inside the
 * window, no text is squeezed under 40 px, and a request opens over the list (with "Back to list") under 840 dp but
 * beside it at 1000. Motion is passed explicitly: CI runners report reduce motion on.
 */
/** A package the Apps tab never lists, on the shared uid 1000. */
private val SHARED = DeviceApp("com.android.keychain", "com.android.keychain", true, null, null)

class NetworkNarrowTest {
    private val windows = listOf(360, 520, 700, 1000)

    private fun SceneDriver.placed(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            if (!node.config.isClearingSemantics) node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.described(label: String) = config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true

    private fun SemanticsNode.displayed(width: Int): Boolean {
        val laid = Rect(positionInRoot, size.toSize())
        return laid.width > 0f && laid.height > 0f && boundsInRoot.width > 0f && boundsInRoot.height > 0f &&
            laid.left >= -0.5f && laid.right <= width + 0.5f
    }

    private fun SceneDriver.shown(label: String, width: Int) =
        placed().any { (label in it.texts() || it.described(label)) && it.displayed(width) }

    private fun SceneDriver.assertShown(label: String, width: Int, where: String) =
        assertTrue(shown(label, width), "$where: \"$label\" is displayed inside $width (texts ${placed().flatMap { it.texts() }.distinct().take(40)})")

    private fun SceneDriver.assertNoShortTexts(where: String) {
        val squeezed = placed().filter { node ->
            if (node.size.width !in 1..39 || node.size.height <= 0 || node.texts().none { it.length > 3 }) return@filter false
            val layouts = mutableListOf<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            layouts.isEmpty() || layouts.any { l -> l.lineCount > 1 || (0 until l.lineCount).any(l::isLineEllipsized) }
        }
        assertTrue(squeezed.isEmpty(), "$where: texts squeezed under 40 px: ${squeezed.map { it.texts() to it.size.width }}")
    }

    private fun SceneDriver.settle(rig: NetRig) = repeat(4) {
        rig.advance()
        frames(40)
    }

    @Test
    fun `setup keeps Start watching inside the window at every width`() {
        for (w in windows) onEdt {
            val r = NetRig()
            try {
                r.controller.refreshCompanion()
                val d = netScene(r, w)
                d.settle(r)
                d.assertShown("Start watching", w, "setup at $w")
                d.assertShown("Uninstall", w, "setup at $w")
                d.assertNoShortTexts("setup at $w")
                d.scene.close()
            } finally {
                r.close()
            }
        }
    }

    @Test
    fun `the update-the-companion banner keeps Reinstall inside the window at every width`() {
        for (w in windows) onEdt {
            val r = NetRig().watching()
            try {
                r.capture.companionMismatch.value = CompanionMismatch.Older
                r.capture.refused.value = 12
                val d = netScene(r, w)
                d.settle(r)
                d.assertShown("Update the companion", w, "banner at $w")
                d.assertShown("Reinstall", w, "banner at $w")
                r.capture.companionMismatch.value = CompanionMismatch.Newer
                d.settle(r)
                d.assertShown("Update Scrcpy Vwr", w, "newer banner at $w")
                d.assertShown("Reinstall", w, "newer banner at $w")
                d.assertNoShortTexts("newer banner at $w")
                r.capture.companionMismatch.value = CompanionMismatch.Unknown
                d.settle(r)
                d.assertShown("Reinstall the capture app", w, "unmatched banner at $w")
                d.assertShown("Reinstall", w, "unmatched banner at $w")
                d.assertNoShortTexts("unmatched banner at $w")
                d.assertShown("12 connections from other apps refused", w, "footer at $w")
                d.assertNoShortTexts("banner at $w")
                d.scene.close()
            } finally {
                r.close()
            }
        }
    }

    @Test
    fun `the private dns note fits at every width`() {
        for (w in windows) onEdt {
            val r = NetRig().watching()
            try {
                r.capture.privateDns.value = "strict:dns.google"
                val d = netScene(r, w)
                d.settle(r)
                d.assertShown(PRIVATE_DNS_NOTE, w, "note at $w")
                d.assertShown("Save all as HAR", w, "toolbar under the note at $w")
                d.assertNoShortTexts("note at $w")
                r.capture.privateDns.value = "automatic"
                d.settle(r)
                assertTrue(!d.shown(PRIVATE_DNS_NOTE, w), "no note for Automatic at $w")
                d.scene.close()
            } finally {
                r.close()
            }
        }
    }

    @Test
    fun `a request pushes over the list under 840 dp and sits beside it at 1000`() {
        for (w in windows) onEdt {
            val r = NetRig().watching()
            try {
                val d = netScene(r, w)
                d.settle(r)
                d.assertShown("Save all as HAR", w, "list at $w")
                d.assertShown("/v1/notes?folder=all&limit=50", w, "list at $w")
                d.assertNoShortTexts("list at $w")
                d.click("/v1/notes?folder=all&limit=50")
                d.settle(r)
                d.assertShown("Copy as cURL", w, "detail at $w")
                d.assertNoShortTexts("detail at $w")
                if (w < 840) {
                    d.assertShown("Back to list", w, "detail at $w")
                    assertTrue(!d.shown("Save all as HAR", w) || d.shown("Back to list", w), "detail at $w covers the list")
                    d.key(Key.Escape)
                    d.settle(r)
                    assertTrue(!d.shown("Back to list", w), "Esc goes back at $w")
                    d.assertShown("/v1/notes?folder=all&limit=50", w, "back at $w")
                } else {
                    assertTrue(!d.shown("Back to list", w), "two panes have no Back at $w")
                    d.assertShown("/v2/socket?device=a15", w, "list beside the detail at $w")
                }
                d.scene.close()
            } finally {
                r.close()
            }
        }
    }

    @Test
    fun `the app picker's groups and the shared-uid note stay inside the window at every width`() {
        for (w in windows) onEdt {
            val r = pickerRig().watching(emptyList())
            try {
                r.controller.sheet.app = SHARED
                val d = netScene(r, w)
                d.settle(r)
                d.assertShown("Shares its network ID with 2 other apps; their traffic shows too.", w, "note at $w")
                d.click("com.android.keychain")
                d.settle(r)
                d.assertShown("Search apps", w, "picker at $w")
                d.assertShown("DEBUG BUILDS", w, "picker at $w")
                d.assertShown("SYSTEM APPS", w, "picker at $w")
                d.assertNoShortTexts("picker at $w")
                d.scene.close()
            } finally {
                r.close()
            }
        }
    }

    @Test
    fun `All apps keeps the app filter, its checklist and the kinds inside the window at every width`() {
        for (w in windows) onEdt {
            val r = NetRig().watching()
            try {
                r.controller.requestMode(com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode.All)
                r.controller.confirmWholePhone()
                r.advance()
                r.capture.onExchange(exchange(20, 10_002, url = "https://news.example.com/item?id=1"))
                r.advance()
                r.controller.sheet.appFilter = setOf(CHROME.packageName, NOTES.packageName)
                val d = netScene(r, w)
                d.settle(r)
                d.assertShown("Whole phone", w, "bar at $w")
                d.assertShown("Apps", w, "filter at $w")
                d.assertShown("Remove Chrome", w, "chips at $w")
                d.assertShown("Save all as HAR", w, "bar at $w")
                d.assertShown("Chrome", w, "App column at $w")
                if (w >= 460) d.assertShown("APP", w, "App column at $w")
                if (w >= 640) d.assertShown("MQTT", w, "kind chips at $w") else d.assertShown("All", w, "kind menu at $w")
                d.assertNoShortTexts("All apps at $w")
                d.click("Apps")
                d.settle(r)
                d.assertShown("Select all", w, "checklist at $w")
                d.assertShown("SYSTEM AND BACKGROUND", w, "checklist at $w")
                d.assertNoShortTexts("checklist at $w")
                d.scene.close()
            } finally {
                r.close()
            }
        }
    }

    @Test
    fun `the conditions button, picker and strip fit at every width`() {
        for (w in windows) onEdt {
            val r = NetRig().watching()
            try {
                r.controller.setCondition(
                    com.programmersbox.scrcpyviewer.capture.NetworkCondition.of(com.programmersbox.scrcpyviewer.capture.ConditionPreset.Slow3G),
                )
                val d = netScene(r, w)
                d.settle(r)
                d.assertShown("Network conditions: Slow 3G", w, "button at $w")
                d.assertShown("Turn off", w, "strip at $w")
                d.assertShown("Change", w, "strip at $w")
                d.assertNoShortTexts("strip at $w")
                d.click("Change")
                d.settle(r)
                d.assertShown("Done", w, "picker at $w")
                d.assertShown("Normal", w, "picker at $w")
                d.assertShown("Slow 3G", w, "picker at $w")
                assertTrue(
                    d.placed().any { it.config.contains(SemanticsProperties.HorizontalScrollAxisRange) },
                    "the tiles scroll sideways at $w",
                )
                d.assertNoShortTexts("picker at $w")
                d.key(Key.Escape)
                d.settle(r)
                assertTrue(!d.shown("Done", w), "Esc closes the picker at $w")
                d.scene.close()
            } finally {
                r.close()
            }
        }
    }
}
