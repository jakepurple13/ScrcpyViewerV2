package com.programmersbox.scrcpyviewer.ui.devices

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A phone on USB and Wi-Fi shown as one row: its link badges, its right-click menu, double-click, the split Mirror
 * button and the details facts. Motion is passed explicitly: CI runners report reduce motion on.
 */
@OptIn(ExperimentalComposeUiApi::class)
class MergedDevicesTest {
    private val info = DeviceInfo("SM-A156U1", "15", 35, "R5CX12GDWPZ")
    private val usb = Device("R5CX12GDWPZ", DeviceState.Device, "device", "SM_A156U1", null, 1, false, info)
    private val wifi = Device("192.168.1.42:5555", DeviceState.Device, "device", "SM_A156U1", null, 2, true, info)
    private val mdns = Device("adb-R5CX12GDWPZ-abc._adb-tls-connect._tcp", DeviceState.Device, "device", "SM_A156U1", null, 3, true, info)

    private fun SceneDriver.all(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) {
            out += n
            n.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out
    }

    /** Texts of the device list (left of the detail pane). */
    private fun SceneDriver.listTexts() =
        all().filter { it.positionInRoot.x < 400f }.flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }

    private fun SceneDriver.described(label: String) =
        all().filter { n -> n.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true }

    private fun scene(
        devices: () -> List<Device>,
        selected: String? = usb.serial,
        motion: Boolean = false,
        onOpen: (String) -> Unit = {},
    ): SceneDriver = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) {
        ScrcpyViewerTheme(ThemeMode.Light) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                val state = DevicesUiState(devices = devices(), adbConnected = true, selectedSerial = selected)
                DevicesContent(state, {}, onOpen, {}, {}, { _, _ -> }, { _, _ -> }, {}, {}, {}, motion = motion)
            }
        }
    })

    private fun <T> SceneDriver.use(block: SceneDriver.() -> T): T = try {
        frames(90)
        block()
    } finally {
        scene.close()
    }

    @Test
    fun `a phone on both links shows the IP badge`() = onEdt {
        scene({ listOf(usb, wifi) }).use {
            val texts = listTexts()
            assertTrue("192.168.1.42" in texts, "$texts")
            assertFalse(texts.any { it.startsWith("Wi-Fi ·") }, "$texts")
            assertTrue(described("USB").any { it.positionInRoot.x < 400f }, "a USB badge")
        }
    }

    @Test
    fun `a usb-only phone keeps its USB chip`() = onEdt {
        scene({ listOf(usb) }).use {
            val texts = listTexts()
            assertTrue("USB" in texts, "$texts")
            assertFalse(texts.any { "192.168" in it }, "$texts")
        }
    }

    @Test
    fun `an mDNS wifi link shows Wi-Fi with no address`() = onEdt {
        scene({ listOf(usb, mdns) }).use {
            assertTrue("Wi-Fi" in listTexts(), "${listTexts()}")
        }
    }

    /** The right-click menu of [link]: its texts, and what clicking [click] (if any) opened or disconnected. */
    private fun menu(link: LinkedDevice, click: String? = null): Triple<List<String>, List<String>, List<String>> {
        val opened = mutableListOf<String>()
        val dropped = mutableListOf<String>()
        val state = DevicesUiState(devices = listOfNotNull(link.usb, link.wifi), adbConnected = true)
        val actions = RowActions(onOpen = { opened += it }, onConnectWifi = {}, onDisconnect = { dropped += it }, canMirror = { true })
        val d = SceneDriver(ImageComposeScene(400, 300, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface(Modifier.fillMaxSize()) { Column { DeviceMenu(link, state, actions, onDismiss = {}) } }
            }
        })
        return try {
            d.frames(3)
            val texts = d.all().flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
            if (click != null) {
                val item = assertNotNull(
                    d.all().lastOrNull { n ->
                        SemanticsActions.OnClick in n.config &&
                            n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == click }
                    } ?: d.all().firstOrNull { n ->
                        SemanticsActions.OnClick in n.config && n.children.any { c ->
                            c.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == click }
                        }
                    },
                    "no $click item",
                )
                item.config[SemanticsActions.OnClick].action?.invoke()
                d.frames(3)
            }
            Triple(texts, opened, dropped)
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `a phone on both links offers both mirrors`() = onEdt {
        val (texts) = menu(LinkedDevice(usb, wifi))
        assertEquals(listOf("Mirror over USB", "double-click", "Mirror over Wi-Fi", "192.168.1.42:5555", "Disconnect Wi-Fi"), texts)
    }

    @Test
    fun `picking Mirror over Wi-Fi opens the wifi serial`() = onEdt {
        assertEquals(listOf(wifi.serial), menu(LinkedDevice(usb, wifi), click = "Mirror over Wi-Fi").second)
        assertEquals(listOf(usb.serial), menu(LinkedDevice(usb, wifi), click = "Mirror over USB").second)
        assertEquals(listOf(wifi.serial), menu(LinkedDevice(usb, wifi), click = "Disconnect Wi-Fi").third)
    }

    @Test
    fun `with usb unauthorized double-click marks the wifi item`() = onEdt {
        val (texts) = menu(LinkedDevice(usb.copy(state = DeviceState.Unauthorized), wifi))
        assertEquals(listOf("Mirror over USB", "Mirror over Wi-Fi", "192.168.1.42:5555", "double-click", "Disconnect Wi-Fi"), texts)
    }

    @Test
    fun `pulling the cable does not swap the detail pane`() = onEdt {
        var devices by mutableStateOf(listOf(usb, wifi))
        var selected by mutableStateOf(usb.serial)
        val d = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    val state = DevicesUiState(devices = devices, adbConnected = true, selectedSerial = selected)
                    DevicesContent(state, {}, {}, {}, {}, { _, _ -> }, { _, _ -> }, {}, {}, {}, motion = true)
                }
            }
        })
        d.use {
            devices = listOf(wifi)
            selected = wifi.serial
            repeat(30) {
                frame()
                val titles = all().count { n ->
                    n.positionInRoot.x > 400f && n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "SM-A156U1" }
                }
                assertEquals(1, titles, "one detail title, no device-switch transition")
            }
        }
    }

    /** The Wi-Fi badge's width each frame after Wi-Fi joins a USB phone. */
    private fun badgeWidths(motion: Boolean): List<Float> {
        var devices by mutableStateOf(listOf(usb))
        return scene({ devices }, motion = motion).use {
            devices = listOf(usb, wifi)
            (1..40).map {
                frame()
                described("Wi-Fi 192.168.1.42").firstOrNull()?.boundsInRoot?.width ?: 0f
            }
        }
    }

    @Test
    fun `the wifi badge grows in when wifi joins`() = onEdt {
        val widths = badgeWidths(motion = true)
        val final = widths.last()
        assertTrue(final > 10f, "$widths")
        assertTrue(widths.any { it > 0.5f && it < final - 0.5f }, "grows over several frames: $widths")
        val snapped = badgeWidths(motion = false)
        assertEquals(snapped.last(), snapped[1], 0.5f, "lands at once without motion: $snapped")
    }
}
