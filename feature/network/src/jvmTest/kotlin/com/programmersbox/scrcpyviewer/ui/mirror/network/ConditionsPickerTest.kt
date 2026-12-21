package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.programmersbox.scrcpyviewer.capture.ConditionPreset
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.capture.Kind
import com.programmersbox.scrcpyviewer.capture.NetworkCondition
import com.programmersbox.scrcpyviewer.capture.Timing
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.settings.click
import com.programmersbox.scrcpyviewer.ui.settings.node
import com.programmersbox.scrcpyviewer.ui.settings.nodeContaining
import com.programmersbox.scrcpyviewer.ui.settings.nodes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConditionsPickerTest {
    private fun SceneDriver.settle(rig: NetRig) = repeat(3) {
        rig.advance()
        frames(10)
    }

    private fun withRig(rig: NetRig, block: (NetRig) -> Unit) = try {
        block(rig)
    } finally {
        rig.close()
    }

    /** The clickable node labelled [text] (a tile or button merges its texts). */
    private fun SceneDriver.clickNode(text: String) = click(assertNotNull(node(text), "no $text").boundsInRoot.center)

    @Test
    fun buttonOpensPickerAndPickingSets() = onEdt {
        withRig(NetRig().watching()) { r ->
            val d = netScene(r, 1000)
            d.settle(r)
            assertNull(d.node("Fast 3G"), "the picker starts closed")
            d.clickNode("Conditions")
            d.settle(r)
            for (t in listOf("Normal", "Slow 3G", "Fast 3G", "Lossy Wi-Fi", "Offline", "Custom")) assertNotNull(d.node(t), "tile $t")
            d.clickNode("Slow 3G")
            d.settle(r)
            assertEquals(ConditionPreset.Slow3G, r.controller.conditionState.value.condition.preset)
            d.clickNode("Done")
            d.settle(r)
            assertNull(d.node("Fast 3G"), "Done closes the picker")
            assertNotNull(d.node("Slow 3G"), "the button and the strip name the condition")
            assertNotNull(d.node("Turn off"))
            d.clickNode("Turn off")
            d.settle(r)
            assertTrue(r.controller.conditionState.value.condition.isNormal)
            assertNull(d.node("Turn off"), "the strip leaves")
            assertNotNull(d.node("Conditions"))
            d.scene.close()
        }
    }

    @Test
    fun customShowsSliders() = onEdt {
        withRig(NetRig().watching()) { r ->
            val d = netScene(r, 1000)
            d.settle(r)
            d.clickNode("Conditions")
            d.settle(r)
            assertNull(d.node("Latency"))
            d.clickNode("Custom")
            d.settle(r)
            for (t in listOf("Latency", "Download", "Upload", "Loss", "250 ms", "1 Mbps", "500 kbps", "2%")) assertNotNull(d.node(t), t)
            d.scene.close()
        }
    }

    @Test
    fun offlineShowsScopeAndUsbNote() = onEdt {
        withRig(NetRig(onUsb = { false }, radios = com.programmersbox.scrcpyviewer.capture.FakeRadios()).watching()) { r ->
            val d = netScene(r, 1000)
            d.settle(r)
            d.clickNode("Conditions")
            d.settle(r)
            d.clickNode("Offline")
            d.settle(r)
            assertNotNull(d.node("Captured apps"))
            val whole = assertNotNull(d.nodes().firstOrNull { n ->
                n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Whole phone" } == true &&
                    n.config.getOrNull(SemanticsProperties.Role) != null
            }, "the Whole phone choice")
            assertTrue(whole.config.contains(SemanticsProperties.Disabled), "Whole phone is off without USB")
            assertNotNull(d.node("Needs USB: turning off Wi-Fi would disconnect this phone."))
            d.scene.close()
        }
    }

    @Test
    fun stripSaysAppliesWhileCapturing() = onEdt {
        withRig(NetRig().watching()) { r ->
            r.controller.stop()
            r.advance()
            r.controller.setCondition(NetworkCondition.of(ConditionPreset.Slow3G))
            val d = netScene(r, 1000)
            d.settle(r)
            assertNotNull(d.nodeContaining("Applies while capturing"))
            d.scene.close()
        }
    }

    private fun ex(id: Long, start: Long, total: Long, added: Long?) = Exchange(
        id = id, uid = NOTES_UID, method = "GET", url = "https://a.example/$id", host = "a.example", status = 200,
        kind = Kind.Http, requestHeaders = emptyList(), responseHeaders = emptyList(), requestBody = null,
        responseBody = null, wsMessages = emptyList(), startedAt = start, timing = Timing(1, 1, 1, total, added),
        bytesUp = 100, bytesDown = 1000, error = null,
    )

    @Test
    fun loadEstimateText() {
        val shaped = listOf(ex(1, 10_000, 1_500, 1_200), ex(2, 11_000, 2_300, 1_500))
        val e = assertNotNull(loadEstimate(shaped, "Notes", NetworkCondition.of(ConditionPreset.Slow3G)))
        assertEquals(600, e.normalMs)
        assertEquals(3_300, e.shapedMs)
        assertEquals("Notes loads in 3.3 s · 5.5× slower", e.text())
        assertNull(loadEstimate(emptyList(), "Notes", NetworkCondition.of(ConditionPreset.Slow3G)))
        assertEquals("Shows once the app makes requests.", loadEstimateLine(null))
        // Only the 30 s ending at the newest request count.
        val old = ex(0, -40_000, 100, null)
        assertEquals(3_300, loadEstimate(listOf(old) + shaped, "Notes", NetworkCondition.of(ConditionPreset.Slow3G))!!.shapedMs)
        // Requests made at Normal predict what the condition would add.
        val plain = listOf(ex(1, 10_000, 300, null), ex(2, 10_100, 500, null))
        val predicted = loadEstimate(plain, "Notes", NetworkCondition.of(ConditionPreset.Slow3G))!!
        assertEquals(600, predicted.normalMs)
        assertTrue(predicted.shapedMs > predicted.normalMs, "$predicted")
    }

    /** The Conditions button's width in px. */
    private fun SceneDriver.buttonWidth(): Float = assertNotNull(
        nodes().firstOrNull { n ->
            n.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.startsWith("Network conditions:") } == true
        },
        "no Conditions button",
    ).boundsInRoot.width

    @Test
    fun buttonRollsToTheNewConditionAndItsWidthGlides() = onEdt {
        withRig(NetRig()) { r ->
            val state = androidx.compose.runtime.mutableStateOf(com.programmersbox.scrcpyviewer.capture.ConditionState(NetworkCondition.Normal))
            val d = netScene(r, 700, motion = true) {
                ConditionsButton(state.value, open = false, compact = false, onClick = {})
            }
            d.frames(60)
            val before = d.buttonWidth()
            state.value = com.programmersbox.scrcpyviewer.capture.ConditionState(NetworkCondition.of(ConditionPreset.Offline))
            d.frames(4)
            val mid = d.buttonWidth()
            assertNotNull(d.node("Conditions"), "the old face is still leaving")
            assertNotNull(d.node("Offline"), "the new face is arriving")
            d.frames(90)
            val after = d.buttonWidth()
            // Offline is far narrower than Conditions in every font (Lossy Wi-Fi came within 2 px on Linux's DejaVu).
            assertTrue(after < before - 10, "Offline is narrower than Conditions: $before -> $after")
            assertTrue(mid < before && mid > after, "mid-change width $mid is between $before and $after")
            assertNull(d.node("Conditions"), "the old face is gone once settled")
            d.scene.close()
        }
    }

    @Test
    fun underReduceMotionTheButtonSnapsToTheNewWidth() = onEdt {
        withRig(NetRig()) { r ->
            val state = androidx.compose.runtime.mutableStateOf(com.programmersbox.scrcpyviewer.capture.ConditionState(NetworkCondition.Normal))
            val d = netScene(r, 700, motion = false) {
                ConditionsButton(state.value, open = false, compact = false, onClick = {})
            }
            d.frames(60)
            state.value = com.programmersbox.scrcpyviewer.capture.ConditionState(NetworkCondition.of(ConditionPreset.LossyWifi))
            d.frames(2)
            val early = d.buttonWidth()
            d.frames(60)
            assertEquals(d.buttonWidth(), early, "the width snaps under reduce motion")
            d.scene.close()
        }
    }
}
