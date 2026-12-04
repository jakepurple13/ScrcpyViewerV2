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
import com.programmersbox.scrcpyviewer.adb.remoteInfo
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.devices.info.DetailTab
import com.programmersbox.scrcpyviewer.ui.devices.info.DeviceInfoUiState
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

    private val remote = Device(
        "127.0.0.1:41000", DeviceState.Device, "device", "SM_A156U1", null, 9, true, info,
        remote = remoteInfo(hardwareSerial = "R5CX12GDWPZ"),
    )

    @Test
    fun remoteBadgeSlidesInAndOut() = onEdt {
        fun widths(motion: Boolean): List<Float> {
            var devices by mutableStateOf(listOf(usb))
            return scene({ devices }, motion = motion).use {
                devices = listOf(usb, remote)
                val grow = (1..40).map {
                    frame()
                    described("Remote").firstOrNull { it.positionInRoot.x < 400f }?.boundsInRoot?.width ?: 0f
                }
                devices = listOf(usb)
                val shrink = (1..40).map {
                    frame()
                    described("Remote").firstOrNull { it.positionInRoot.x < 400f }?.boundsInRoot?.width ?: 0f
                }
                grow + shrink
            }
        }
        val w = widths(motion = true)
        val full = w.take(40).last()
        assertTrue(full > 10f, "$w")
        assertTrue(w.take(40).any { it > 0.5f && it < full - 0.5f }, "grows over several frames: $w")
        assertTrue(w.drop(40).any { it > 0.5f && it < full - 0.5f }, "shrinks over several frames: $w")
        assertEquals(0f, w.last(), 0.5f, "gone: $w")
        val snapped = widths(motion = false)
        assertEquals(snapped[39], snapped[1], 0.5f, "lands at once without motion: $snapped")
    }

    @Test
    fun mirrorMenuListsAllLinksInOrder() = onEdt {
        val (texts) = menu(LinkedDevice(usb, wifi, remote), linkPreset = { if (it == remote.serial) "Remote (low data)" else null })
        assertEquals(
            listOf(
                "Mirror over USB", "double-click", "Mirror over Wi-Fi", "192.168.1.42:5555",
                "Mirror over Remote", "Direct link · Remote (low data)", "Disconnect Wi-Fi", "Disconnect remote",
                "Turn off remote access",
            ),
            texts,
        )
        assertEquals(listOf(remote.serial), menu(LinkedDevice(usb, wifi, remote), click = "Mirror over Remote").second)
    }

    @Test
    fun doubleClickUsesUsb() = onEdt {
        val (texts) = menu(LinkedDevice(usb, wifi, remote))
        assertEquals("Mirror over USB", texts[texts.indexOf("double-click") - 1], "$texts")
        // USB waiting for approval and Wi-Fi offline: double-click mirrors over Remote.
        val (fallback) = menu(LinkedDevice(usb.copy(state = DeviceState.Unauthorized), wifi.copy(state = DeviceState.Offline), remote))
        assertEquals("double-click", fallback[fallback.indexOf("Direct link") + 1], "$fallback")
    }

    @Test
    fun presetLineFollowsPrimary() = onEdt {
        scene({ listOf(usb, remote) }).use {
            val texts = detailTexts()
            assertTrue(texts.any { it == "Connected · USB + Remote" }, "$texts")
            assertTrue(texts.any { it == "Remote · direct" }, "$texts")
        }
    }

    /** The right-click menu of [link]: its texts, and what clicking [click] (if any) opened or disconnected. */
    private fun menu(
        link: LinkedDevice,
        click: String? = null,
        remoteLinks: Map<String, Boolean> = mapOf("R5CX12GDWPZ" to true),
        linkPreset: (String) -> String? = { null },
    ): Triple<List<String>, List<String>, List<String>> {
        val opened = mutableListOf<String>()
        val dropped = mutableListOf<String>()
        val state = DevicesUiState(devices = link.links, adbConnected = true)
        val actions = RowActions(
            onOpen = { opened += it }, onConnectWifi = {}, onDisconnect = { dropped += it }, canMirror = { true },
            remoteLinks = remoteLinks, linkPreset = linkPreset,
        )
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
        assertEquals(listOf("Mirror over USB", "double-click", "Mirror over Wi-Fi", "192.168.1.42:5555", "Disconnect Wi-Fi", "Turn off remote access"), texts)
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
        assertEquals(listOf("Mirror over USB", "Mirror over Wi-Fi", "192.168.1.42:5555", "double-click", "Disconnect Wi-Fi", "Turn off remote access"), texts)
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

    @Test
    fun `a wifi phone's info loading does not swap the detail pane`() = onEdt {
        var devices by mutableStateOf(listOf(wifi.copy(info = null)))
        val d = SceneDriver(ImageComposeScene(1280, 800, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    val state = DevicesUiState(devices = devices, adbConnected = true, selectedSerial = wifi.serial)
                    DevicesContent(state, {}, {}, {}, {}, { _, _ -> }, { _, _ -> }, {}, {}, {}, motion = true)
                }
            }
        })
        d.use {
            // The title itself crossfades to the loaded name; the pane around it must not swap (two panes at once).
            devices = listOf(wifi)
            repeat(30) {
                frame()
                val panes = all().count { n ->
                    n.positionInRoot.x > 400f && n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "Advanced options" }
                }
                assertEquals(1, panes, "one detail pane, no device-switch transition")
            }
        }
    }

    /** Calls from the detail pane's Mirror, its menu and the Wi-Fi button. */
    private class Calls {
        val mirrored = mutableListOf<String>()
        val over = mutableListOf<String>()
        val disconnected = mutableListOf<String>()
    }

    private fun detail(devices: () -> List<Device>, calls: Calls = Calls(), motion: Boolean = false, advanced: Boolean = false): SceneDriver =
        SceneDriver(ImageComposeScene(1280, 800, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    val list = devices()
                    val state = DevicesUiState(
                        devices = list, adbConnected = true, selectedSerial = linkOf(usb.serial, list)?.primary?.serial ?: list.first().serial,
                        canMirror = true, advanced = advanced,
                    )
                    DevicesContent(
                        state, {}, {}, {}, {}, { _, _ -> }, { _, _ -> }, {}, {}, { calls.mirrored += "main" },
                        onDisconnect = { calls.disconnected += it }, onMirrorOver = { calls.over += it }, motion = motion,
                    )
                }
            }
        })

    private fun SceneDriver.invoke(node: SemanticsNode) {
        node.config[SemanticsActions.OnClick].action?.invoke()
        frames(20)
    }

    private fun SemanticsNode.labelled(label: String): Boolean =
        config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
            config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label }

    /** The last clickable node labelled [label] itself or by one of its descendants. */
    private fun SceneDriver.clickable(label: String): SemanticsNode {
        fun SemanticsNode.has(label: String): Boolean = labelled(label) || children.any { it.has(label) }
        // Placed only: the toolbar's measuring copy of an item is never placed.
        return assertNotNull(
            all().lastOrNull { n -> SemanticsActions.OnClick in n.config && n.layoutInfo.isPlaced && n.has(label) },
            "no clickable $label",
        )
    }

    @Test
    fun `a phone on both links shows the arrow, a usb-only phone does not`() = onEdt {
        detail({ listOf(usb, wifi) }).use { assertTrue(described("Choose how to mirror").isNotEmpty()) }
        detail({ listOf(usb) }).use { assertTrue(described("Choose how to mirror").isEmpty()) }
    }

    @Test
    fun `the arrow opens USB cable and Wi-Fi, picking Wi-Fi mirrors over wifi once`() = onEdt {
        val calls = Calls()
        detail({ listOf(usb, wifi) }, calls).use {
            invoke(clickable("Choose how to mirror"))
            val texts = all().flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
            assertTrue("Mirror SM-A156U1 over" in texts && "USB cable" in texts && "192.168.1.42:5555" in texts, "$texts")
            invoke(clickable("Wi-Fi"))
            assertEquals(listOf(wifi.serial), calls.over)
            invoke(clickable("Mirror"))
            assertEquals(listOf("main"), calls.mirrored)
        }
    }

    @Test
    fun `the arrow menu disables a link that cannot mirror`() = onEdt {
        val calls = Calls()
        val unauthorized = usb.copy(state = DeviceState.Unauthorized)
        detail({ listOf(unauthorized, wifi) }, calls).use {
            invoke(clickable("Choose how to mirror"))
            val usbItem = clickable("USB cable")
            assertTrue(SemanticsProperties.Disabled in usbItem.config, "USB cable item is disabled")
            assertFalse(SemanticsProperties.Disabled in clickable("192.168.1.42:5555").config, "Wi-Fi item stays enabled")
        }
    }

    @Test
    fun `the detail pane's Wi-Fi button disconnects wifi on both links`() = onEdt {
        val calls = Calls()
        detail({ listOf(usb, wifi) }, calls).use {
            val texts = all().flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
            assertTrue("Disconnect Wi-Fi" in texts, "$texts")
            assertTrue("Unplug the cable and this device stays connected over Wi-Fi." in texts, "$texts")
            invoke(clickable("Disconnect Wi-Fi"))
            assertEquals(listOf(wifi.serial), calls.disconnected)
        }
    }

    /** The arrow's width each frame after Wi-Fi joins a USB phone. */
    private fun arrowWidths(motion: Boolean): List<Float> {
        var devices by mutableStateOf(listOf(usb))
        return detail({ devices }, motion = motion).use {
            devices = listOf(usb, wifi)
            (1..40).map {
                frame()
                described("Choose how to mirror").maxOfOrNull { it.boundsInRoot.width } ?: 0f
            }
        }
    }

    @Test
    fun `the arrow grows when wifi joins`() = onEdt {
        val widths = arrowWidths(motion = true)
        val final = widths.last()
        assertTrue(final > 10f, "$widths")
        assertTrue(widths.any { it > 0.5f && it < final - 0.5f }, "grows over several frames: $widths")
        val snapped = arrowWidths(motion = false)
        assertEquals(snapped.last(), snapped[1], 0.5f, "lands at once without motion: $snapped")
    }

    @Test
    fun `the advanced footer shows the arrow too`() = onEdt {
        val calls = Calls()
        detail({ listOf(usb, wifi) }, calls, advanced = true).use {
            invoke(clickable("Choose how to mirror"))
            invoke(clickable("Wi-Fi"))
            assertEquals(listOf(wifi.serial), calls.over)
        }
    }

    private fun SceneDriver.detailTexts() =
        all().filter { it.positionInRoot.x > 400f }.flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }

    @Test
    fun `the simple view says Connected · USB + Wi-Fi with both serials`() = onEdt {
        detail({ listOf(usb, wifi) }).use {
            val texts = detailTexts()
            assertTrue("Connected · USB + Wi-Fi" in texts && "R5CX12GDWPZ" in texts && "192.168.1.42:5555" in texts, "$texts")
        }
        detail({ listOf(usb) }).use {
            val texts = detailTexts()
            assertTrue("Connected · USB" in texts && "R5CX12GDWPZ" in texts, "$texts")
            assertFalse(texts.any { "192.168" in it }, "$texts")
        }
    }

    /** The Wi-Fi fact's width each frame after Wi-Fi leaves a phone on both links. */
    private fun wifiFactWidths(motion: Boolean): List<Float> {
        var devices by mutableStateOf(listOf(usb, wifi))
        return detail({ devices }, motion = motion).use {
            devices = listOf(usb)
            (1..40).map {
                frame()
                described("Wi-Fi link").filter { it.positionInRoot.x > 400f }.maxOfOrNull { it.boundsInRoot.width } ?: 0f
            }
        }
    }

    @Test
    fun `the wifi fact leaves when wifi disconnects`() = onEdt {
        val widths = wifiFactWidths(motion = true)
        val start = widths.first()
        assertTrue(start > 10f, "$widths")
        assertTrue(widths.any { it > 0.5f && it < start - 0.5f }, "shrinks over several frames: $widths")
        assertEquals(0f, widths.last(), 0.5f, "gone: $widths")
        val snapped = wifiFactWidths(motion = false)
        assertEquals(0f, snapped[1], 0.5f, "gone at once without motion: $snapped")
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

    /** The Info tab of the selected device; [info] is what the Info view model holds (keyed by adb serial). */
    private fun infoScene(devices: List<Device>, selected: String, info: DeviceInfoUiState): SceneDriver =
        SceneDriver(ImageComposeScene(1280, 800, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    val state = DevicesUiState(devices = devices, adbConnected = true, selectedSerial = selected)
                    DevicesContent(
                        state, {}, {}, {}, {}, { _, _ -> }, { _, _ -> }, {}, {}, {},
                        detailTab = DetailTab.Info, info = info, motion = false,
                    )
                }
            }
        })

    @Test
    fun `the info tab shows a wifi-only phone's info`() = onEdt {
        val info = DeviceInfoUiState(serial = wifi.serial, title = "Galaxy A15 5G")
        infoScene(listOf(wifi), wifi.serial, info).use {
            val texts = all().flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
            assertTrue("Galaxy A15 5G" in texts, "info title shown: $texts")
        }
    }
}
