package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.bugreport.ReportSection
import com.programmersbox.scrcpyviewer.bugreport.ReportSource
import com.programmersbox.scrcpyviewer.bugreport.sections.BluetoothInfo
import com.programmersbox.scrcpyviewer.bugreport.sections.CellInfo
import com.programmersbox.scrcpyviewer.bugreport.sections.RadiosData
import com.programmersbox.scrcpyviewer.bugreport.sections.WifiInfo
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.HiddenAddress
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.RadioFact
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.RadiosScreen
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.ShowAddresses
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.bluetoothFacts
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.cellSignalText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.serviceText
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.wifiFacts
import com.programmersbox.scrcpyviewer.ui.bugreport.sections.wifiSignalText
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Radios section inside a report window at 360, 520, 700 and 1000 dp, one scene per width (with a matching window
 * size), read off the semantics tree. The "Show addresses" switch's state lives in each scene, like a window's view
 * model. Motion is off: CI runners report reduce motion on.
 */
@OptIn(ExperimentalComposeUiApi::class)
class RadiosSceneTest {
    private val widths = listOf(360, 520, 700, 1000)

    private val bssid = "24:e5:0f:2a:6d:f4"
    private val mac = "42:96:96:99:65:ca"
    private val ip = "192.168.86.134"

    private val data = RadiosData(
        WifiInfo("NETGEAR70", bssid, mac, ip, -50, "Wi-Fi 5", 390, 390, 433, "COMPLETED"),
        CellInfo("Verizon Wireless", "IN_SERVICE", "IN_SERVICE", "LTE", -109, -93, 1),
        BluetoothInfo(true, "Galaxy A15 5G", listOf("Pixel Buds")),
    )

    private val sub = "Wi-Fi, cellular and Bluetooth at report time."

    private fun scene(width: Int, radios: RadiosData?, block: SceneDriver.() -> Unit) = onEdt {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, 700)
        }
        val d = SceneDriver(ImageComposeScene(width, 700, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                    Surface {
                        Box(Modifier.width(width.dp).height(700.dp)) {
                            var show by remember { mutableStateOf(false) }
                            ReportWindowContent(
                                source = ReportSource.FromDevice,
                                fileName = "bugreport.zip",
                                selected = ReportSection.Radios,
                                onSelect = {},
                                badges = emptyMap(),
                                counts = emptyMap(),
                                search = "",
                                onSearch = {},
                                onEnter = {},
                                menu = emptyList(),
                            ) { RadiosScreen(radios, show, { show = it }) }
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

    /** Every node in the tree, placed or not (probe copies included): nothing hidden may be anywhere. */
    private fun SceneDriver.allTexts(): List<String> {
        val out = mutableListOf<String>()
        fun walk(node: SemanticsNode) {
            out += node.texts()
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.let { out += it }
            node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.bounds() = Rect(positionInRoot, size.toSize())

    /** The section's own nodes: right of the sidebar, from the sub line's left edge on (sidebar names collide). */
    private fun SceneDriver.content(): List<SemanticsNode> {
        val left = nodes().single { n -> n.texts().any { it == sub } }.bounds().left
        return nodes().filter { it.bounds().left >= left - 0.5f }
    }

    private fun SceneDriver.text(label: String) = content().filter { n -> n.texts().any { it == label } }

    private fun SceneDriver.toggle() {
        val switch = content().single { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }
        switch.config[SemanticsActions.OnClick].action?.invoke()
        frames(30)
    }

    private fun SceneDriver.switchState() =
        content().single { it.config.getOrNull(SemanticsProperties.ToggleableState) != null }
            .config[SemanticsProperties.ToggleableState]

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
    fun cardsAt360To1000() {
        for (w in widths) scene(w, data) {
            for (label in listOf(
                "Wi-Fi", "Connected", "Network", "NETGEAR70", "Signal", "−50 dBm · excellent", "Standard", "Wi-Fi 5",
                "Link speed", "390 Mbps", "Upload / download", "390 / 433 Mbps",
                "Cellular", "Carrier", "Verizon Wireless", "Voice", "In service", "Network type", "LTE",
                "−109 dBm RSRP · 1 of 4 bars",
                "Bluetooth", "On", "Name", "Galaxy A15 5G", "Paired devices", "Pixel Buds", ShowAddresses,
            )) {
                assertTrue(text(label).isNotEmpty(), "$w: \"$label\" shown")
            }
            assertTextsFit(w)
        }
    }

    @Test
    fun addressesHiddenByDefault() {
        for (w in widths) scene(w, data) {
            assertEquals(ToggleableState.Off, switchState())
            assertEquals(3, text(HiddenAddress).size, "$w: BSSID, MAC and IP read Hidden")
            val all = allTexts().joinToString("\n")
            for (secret in listOf(bssid, mac, ip)) assertTrue(secret !in all, "$w: $secret nowhere in semantics")
        }
    }

    @Test
    fun toggleShowsThenNewWindowHidesAgain() {
        scene(1000, data) {
            toggle()
            assertEquals(ToggleableState.On, switchState())
            for (secret in listOf(bssid, mac, ip)) assertTrue(text(secret).isNotEmpty(), "$secret shown after the switch")
            assertTrue(text(HiddenAddress).isEmpty())
            toggle()
            assertEquals(3, text(HiddenAddress).size, "hidden again when turned off")
        }
        // A new window starts hidden.
        scene(1000, data) {
            assertEquals(ToggleableState.Off, switchState())
            assertTrue(allTexts().none { it == ip })
        }
    }

    @Test
    fun cardsOneColumnUnder700() {
        scene(520, data) {
            val lefts = listOf("Wi-Fi", "Cellular", "Bluetooth").map { text(it).single().bounds().left }
            assertEquals(1, lefts.distinct().size, "one column: $lefts")
        }
        scene(1000, data) {
            val tops = listOf("Wi-Fi", "Cellular", "Bluetooth").map { text(it).single().bounds().top }
            assertEquals(1, tops.distinct().size, "side by side: $tops")
        }
    }

    @Test
    fun noSwitchWithoutAddressesAndMissingRadios() {
        val partial = RadiosData(null, CellInfo("T-Mobile", null, null, null, null, null, null), BluetoothInfo(false, "Phone", emptyList()))
        scene(520, partial) {
            assertTrue(text(ShowAddresses).isEmpty(), "no switch without an address")
            assertTrue(text("Not in this report").isNotEmpty(), "Wi-Fi card says not in report")
            assertTrue(text("Not reported").isNotEmpty(), "cell signal not reported")
            assertTrue(text("Off").isNotEmpty())
            assertTrue(text("Listed when on").isNotEmpty())
        }
    }

    @Test
    fun notInReport() {
        scene(520, null) { assertTrue(nodes().any { n -> n.texts().any { it == "Not in this report" } }) }
    }

    @Test
    fun factText() {
        assertEquals("−50 dBm · excellent", wifiSignalText(-50))
        assertEquals("−81 dBm · poor", wifiSignalText(-81))
        assertEquals("Out of service", serviceText("OUT_OF_SERVICE"))
        assertEquals("Emergency calls only", serviceText("EMERGENCY_ONLY"))
        val none = CellInfo(null, null, null, null, null, null, null)
        assertEquals("Not reported", cellSignalText(none))
        assertEquals("−93 dBm RSSI", cellSignalText(none.copy(rssi = -93)))
        val hidden = wifiFacts(data.wifi!!, show = false)
        assertEquals(listOf(HiddenAddress, HiddenAddress, HiddenAddress), hidden.filter { it.address }.map { it.value })
        assertTrue(hidden.none { it.value == bssid || it.value == mac || it.value == ip })
        assertEquals(RadioFact("IP address", ip, address = true), wifiFacts(data.wifi!!, show = true).last())
        assertEquals("None", bluetoothFacts(BluetoothInfo(true, null, emptyList())).single().value)
    }
}
