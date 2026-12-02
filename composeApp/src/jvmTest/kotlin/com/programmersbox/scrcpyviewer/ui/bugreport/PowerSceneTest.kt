package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.ReportSource
import com.programmersbox.scrcpyviewer.bugreport.sections.Charger
import com.programmersbox.scrcpyviewer.bugreport.sections.PowerData
import com.programmersbox.scrcpyviewer.bugreport.sections.WakeSource
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.PowerScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.chargerText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.dozeText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.powerFacts
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.screenText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.wakeupsText
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Power & Doze section inside a report window at 360, 520, 700 and 1000 dp, one scene per width (with a matching
 * window size), read off the semantics tree. Motion is off: CI runners report reduce motion on.
 */
@OptIn(ExperimentalComposeUiApi::class)
class PowerSceneTest {
    private val widths = listOf(360, 520, 700, 1000)

    // The NUU report's numbers.
    private val nuu = PowerData(
        Charger.Usb, 500, 5000, 4413, "Good", "Li-ion", 32.7, 74, "Awake", "ACTIVE", "ACTIVE", 0, 128,
        listOf(
            WakeSource("WLAN timeout", 44348, 15457972),
            WakeSource("WLAN main_thread", 34072, 128569),
            WakeSource("WLAN hif_thread", 30095, 374912),
            WakeSource("NETLINK", 7415, null),
        ),
        deepEnabled = false,
        lightEnabled = false,
    )

    // The Galaxy A15's: no charger limits, no kernel wake sources.
    private val a15 = PowerData(
        Charger.Usb, null, null, 4336, "Good", "Li-ion", 32.0, 90, "Awake", "ACTIVE", "ACTIVE", 0, 267, emptyList(),
        deepEnabled = true,
        lightEnabled = true,
    )

    private val sub = "Charging and sleep state at report time."

    private fun scene(width: Int, data: PowerData?, block: SceneDriver.() -> Unit) = onEdt {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, 700)
        }
        val d = SceneDriver(ImageComposeScene(width, 700, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                    Surface {
                        Box(Modifier.width(width.dp).height(700.dp)) {
                            ReportWindowContent(
                                source = ReportSource.FromDevice,
                                fileName = "bugreport.zip",
                                selected = ReportSection.Power,
                                onSelect = {},
                                badges = emptyMap(),
                                counts = emptyMap(),
                                search = "",
                                onSearch = {},
                                onEnter = {},
                                menu = emptyList(),
                            ) { PowerScreen(data) }
                        }
                    }
                }
            }
        })
        try {
            d.frames(120)
            d.block()
        } finally {
            d.scene.close()
        }
    }

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.bounds() = Rect(positionInRoot, size.toSize())

    /** The section's own nodes: right of the sidebar, from the sub line's left edge on (sidebar names collide). */
    private fun SceneDriver.content(): List<SemanticsNode> {
        val left = nodes().single { n -> n.texts().any { it == sub } }.bounds().left
        return nodes().filter { it.bounds().left >= left - 0.5f }
    }

    private fun SceneDriver.text(label: String) = content().filter { n -> n.texts().any { it == label } }
    private fun SemanticsNode.layout(): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        config[SemanticsActions.GetTextLayoutResult].action?.invoke(out)
        return out.single()
    }

    /** Every visible text of six or more characters is inside the window and at least 40 px wide, or shown whole. */
    private fun SceneDriver.assertTextsFit(w: Int) {
        for (n in nodes()) {
            val t = n.texts().firstOrNull() ?: continue
            val b = n.bounds()
            if (t.length < 6 || b.top > 700 || b.bottom < 0) continue
            assertTrue(b.left >= -0.5f && b.right <= w + 0.5f, "$w: \"$t\" inside the window ($b)")
            if (b.width >= 40f) continue
            val layout = n.layout()
            val natural = layout.multiParagraph.intrinsics.maxIntrinsicWidth
            assertTrue(
                layout.lineCount == 1 && !layout.isLineEllipsized(0) && b.width >= natural - 0.5f,
                "$w: \"$t\" not squeezed (${b.width} px, needs $natural)",
            )
        }
    }

    @Test
    fun factsAndWakeCardAt360To1000() {
        for (w in widths) scene(w, nuu) {
            for (label in listOf(
                "Charger", "USB · 500 mA max · 5 V", "Battery voltage", "4.413 V", "Health", "Good · Li-ion",
                "Temperature", "32.7 °C", "Screen", "On · awake", "Doze", "Doze turned off",
                "Wake locks held now", "Scheduled jobs", "128",
                "What woke the CPU most", "Kernel wakeups since boot", "WLAN timeout", "44,348", "NETLINK", "7,415",
            )) {
                assertTrue(text(label).isNotEmpty(), "$w: \"$label\" shown")
            }
            assertTextsFit(w)
        }
    }

    @Test
    fun wakeSourcesMostFirst() {
        scene(1000, nuu) {
            val tops = listOf("44,348", "34,072", "30,095", "7,415").map { text(it).single().bounds().top }
            assertEquals(tops.sorted(), tops)
        }
    }

    @Test
    fun noWakeCardWithoutWakeSources() {
        for (w in widths) scene(w, a15) {
            assertTrue(text("USB").isNotEmpty(), "$w: charger without limits reads USB")
            assertTrue(text("Scheduled jobs").isNotEmpty())
            assertTrue(text("What woke the CPU most").isEmpty(), "$w: no wake-source card")
            assertTextsFit(w)
        }
    }

    @Test
    fun notInReport() {
        scene(520, null) { assertTrue(nodes().any { n -> n.texts().any { it == "Not in this report" } }) }
    }

    @Test
    fun factText() {
        assertEquals("USB · 500 mA max · 5 V", chargerText(nuu))
        assertEquals("USB", chargerText(a15), "Samsung's 0 limits are left out")
        assertEquals("AC · 9 V", chargerText(nuu.copy(charger = Charger.Ac, maxCurrentMa = null, maxVoltageMv = 9000)))
        assertEquals("Not plugged in", chargerText(nuu.copy(charger = Charger.None)))
        assertEquals(null, chargerText(nuu.copy(charger = null)))
        assertEquals("On · awake", screenText("Awake"))
        assertEquals("Off · dozing", screenText("Dozing"))
        assertEquals("44,348", wakeupsText(44348))
        val none = PowerData(null, null, null, null, null, null, null, null, null, null, null, null, 7, emptyList())
        assertEquals(listOf("Scheduled jobs" to "7"), powerFacts(none), "only the facts the report has")
        assertEquals("Health" to "Li-ion", powerFacts(none.copy(technology = "Li-ion")).first(), "technology without health")
    }

    @Test
    fun dozeStates() {
        assertEquals("Not dozing (deep and light active)", dozeText("ACTIVE", "ACTIVE"))
        assertEquals("Deep idle", dozeText("IDLE", "OVERRIDE"))
        assertEquals("Deep idle · maintenance window", dozeText("IDLE_MAINTENANCE", "OVERRIDE"))
        assertEquals("Light idle", dozeText("INACTIVE", "IDLE"))
        assertEquals("Light idle · maintenance window", dozeText("ACTIVE", "IDLE_MAINTENANCE"))
        assertEquals("Not dozing (deep idle pending, light inactive)", dozeText("IDLE_PENDING", "INACTIVE"))
        assertEquals("Not dozing (deep sensing)", dozeText("SENSING", null))
        assertEquals(null, dozeText(null, null))
    }

    @Test
    fun dozeTurnedOff() {
        // NUU: mLightEnabled=false  mDeepEnabled=false, states still ACTIVE.
        assertEquals("Doze turned off", dozeText("ACTIVE", "ACTIVE", deepEnabled = false, lightEnabled = false))
        assertEquals("Deep Doze off · light idle", dozeText("ACTIVE", "IDLE", deepEnabled = false, lightEnabled = true))
        assertEquals("Deep Doze off · light active", dozeText("ACTIVE", "ACTIVE", deepEnabled = false))
        assertEquals(
            "Light Doze off · deep idle · maintenance window",
            dozeText("IDLE_MAINTENANCE", "ACTIVE", deepEnabled = true, lightEnabled = false),
        )
        assertEquals("Deep Doze off", dozeText(null, null, deepEnabled = false))
        // A15: both on, so the states as before.
        assertEquals(
            "Not dozing (deep and light active)",
            dozeText("ACTIVE", "ACTIVE", deepEnabled = true, lightEnabled = true),
        )
        assertEquals("Doze" to "Not dozing (deep and light active)", powerFacts(a15).first { it.first == "Doze" })
        assertEquals("Doze" to "Doze turned off", powerFacts(nuu).first { it.first == "Doze" })
    }
}
