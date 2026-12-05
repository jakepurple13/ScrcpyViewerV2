package com.programmersbox.scrcpyviewer.ui.devices

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.RemoteInfo
import com.programmersbox.scrcpyviewer.adb.remoteInfo
import com.programmersbox.scrcpyviewer.remote.ParkReason
import com.programmersbox.scrcpyviewer.remote.Parked
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.rememberListDetailPanes
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The Devices screen's "Not connected (n)" section: which phones it holds, their lines, Connect and Forget. */
@OptIn(ExperimentalComposeUiApi::class)
class NotConnectedSectionTest {
    private val info = DeviceInfo("Pixel 8", "16", 36, "3A28")
    private val usb = Device("3A28", DeviceState.Device, "device", "Pixel_8", null, 1, false, info)
    private val now = 1_000_000_000L

    private fun placeholder(r: RemoteInfo) =
        Device("127.0.0.1:41000", DeviceState.Offline, "not reachable", null, null, null, true, null, remote = r)

    private fun parked(reason: ParkReason = ParkReason.Disconnected, failed: Boolean = false, since: Long = now - 5 * 60_000) =
        placeholder(remoteInfo(reachable = false).copy(parked = Parked(reason, since, failed)))

    @Test
    fun parkedRemoteOnlyMovesToSection() {
        val down = placeholder(remoteInfo(hardwareSerial = "OTHER", reachable = false))
        val off = Device(
            "127.0.0.1:41001", DeviceState.Offline, "not reachable", null, null, null, true, null,
            remote = remoteInfo(hardwareSerial = "OFF", reachable = false, enabled = false),
        )
        val (shown, section) = notConnected(linkDevices(listOf(parked(), down, off)))
        assertEquals(listOf("3A28", "OFF"), section.map { it.hardwareSerial })
        // A link that dropped by itself keeps redialing: it stays in the list.
        assertEquals(listOf("OTHER"), shown.map { it.hardwareSerial })
    }

    @Test
    fun deviceOnUsbStaysInListWhenRemoteParked() {
        val (shown, section) = notConnected(linkDevices(listOf(usb, parked())))
        assertTrue(section.isEmpty())
        assertEquals(listOf(usb.serial), shown.single().serials)
    }

    @Test
    fun lineTexts() {
        fun line(reason: ParkReason, failed: Boolean = false) =
            notConnectedLine(parked(reason, failed).remote!!, now)
        assertEquals("Turned off on the phone · 5 min ago", line(ParkReason.TurnedOffOnPhone))
        assertEquals("Session ended on the phone · 5 min ago", line(ParkReason.EndedOnPhone))
        assertEquals("Disconnected · 5 min ago", line(ParkReason.Disconnected))
        assertEquals(
            "Couldn't connect. Check that remote access is on on the phone, then Connect.",
            line(ParkReason.Disconnected, failed = true),
        )
        assertEquals("Remote access off", notConnectedLine(remoteInfo(reachable = false, enabled = false), now))
        // A stale park beside remote access turned off: off wins.
        val both = remoteInfo(reachable = false, enabled = false).copy(parked = Parked(ParkReason.EndedOnPhone, now))
        assertEquals("Remote access off", notConnectedLine(both, now))
    }

    // Scene tests.

    private fun SceneDriver.all(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) {
            out += n
            n.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.has(label: String): Boolean =
        label in texts() || config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
            children.any { it.has(label) }

    private fun SceneDriver.texts() = all().flatMap { it.texts() }

    private fun SceneDriver.clickable(label: String): SemanticsNode =
        assertNotNull(all().lastOrNull { SemanticsActions.OnClick in it.config && it.has(label) }, "no $label to click in ${texts()}")

    private fun SceneDriver.click(label: String) {
        clickable(label).config[SemanticsActions.OnClick].action?.invoke()
        frames(60)
    }

    private class Calls {
        val connected = mutableListOf<String>()
        val forgotten = mutableListOf<String>()
    }

    private fun scene(links: () -> List<LinkedDevice>, calls: Calls, motion: Boolean = false): SceneDriver =
        SceneDriver(ImageComposeScene(400, 500, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides !motion) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                        Column {
                            NotConnectedSection(
                                links(), onConnect = { calls.connected += it }, onForget = { calls.forgotten += it },
                                motion = motion, now = { now },
                            )
                        }
                    }
                }
            }
        })

    @Test
    fun startsCollapsedAndExpandsOnClick() = onEdt {
        val links = linkDevices(listOf(parked()))
        for (motion in listOf(false, true)) {
            val d = scene({ links }, Calls(), motion)
            try {
                d.frames(10)
                assertTrue("Not connected (1)" in d.texts(), "${d.texts()}")
                assertFalse("Pixel 8" in d.texts(), "collapsed: no entries")
                d.click("Not connected (1)")
                assertTrue("Pixel 8" in d.texts(), "expanded: ${d.texts()}")
                assertTrue("Disconnected · 5 min ago" in d.texts())
                assertTrue("Connect" in d.texts())
            } finally {
                d.scene.close()
            }
        }
    }

    @Test
    fun hiddenWhenEmpty() = onEdt {
        val d = scene({ emptyList() }, Calls())
        try {
            d.frames(10)
            assertFalse(d.texts().any { it.startsWith("Not connected") }, "${d.texts()}")
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun connectShowsConnectingUntilTheParkChanges() = onEdt {
        var links by mutableStateOf(linkDevices(listOf(parked())))
        val calls = Calls()
        val d = scene({ links }, calls)
        try {
            d.frames(10)
            d.click("Not connected (1)")
            d.click("Connect")
            assertEquals(listOf("3A28"), calls.connected)
            assertTrue("Connecting…" in d.texts(), "${d.texts()}")
            assertTrue(SemanticsProperties.Disabled in d.clickable("Connecting…").config, "disabled while connecting")
            // The dial failed: the park now says so, and Connect is back.
            links = linkDevices(listOf(parked(failed = true)))
            d.frames(60)
            assertTrue("Connect" in d.texts(), "${d.texts()}")
            assertFalse("Connecting…" in d.texts())
            assertTrue("Couldn't connect. Check that remote access is on on the phone, then Connect." in d.texts())
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun forgetAsksFirst() = onEdt {
        val calls = Calls()
        val d = scene({ linkDevices(listOf(parked())) }, calls)
        try {
            d.frames(10)
            d.click("Not connected (1)")
            d.click("Forget")
            assertTrue("Forget Pixel 8?" in d.texts(), "${d.texts()}")
            assertTrue("You'll need to link it again to connect." in d.texts())
            assertTrue(calls.forgotten.isEmpty(), "nothing forgotten before the confirmation")
            val confirm = assertNotNull(
                d.all().lastOrNull { SemanticsActions.OnClick in it.config && it.children.any { c -> "Forget" in c.texts() } },
            )
            confirm.config[SemanticsActions.OnClick].action?.invoke()
            d.frames(30)
            assertEquals(listOf("3A28"), calls.forgotten)
            assertFalse("Forget Pixel 8?" in d.texts(), "dialog closed")
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun emptyListWithParkedDeviceExplainsWhere() = onEdt {
        // The only phone is parked: the list says where it went, not "No devices", and the section stays below.
        val state = DevicesUiState(devices = listOf(parked()), adbConnected = true)
        val d = SceneDriver(ImageComposeScene(1000, 700, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Surface(Modifier.fillMaxSize()) {
                        DevicesContent(
                            state, onSelect = {}, onOpen = {}, onQuery = {}, onGroup = {}, onToggle = { _, _ -> }, onValue = { _, _ -> },
                            onSave = {}, onSaveAsNew = {}, onMirror = {}, panes = rememberListDetailPanes(), motion = false,
                        )
                    }
                }
            }
        })
        try {
            d.frames(60)
            val texts = d.texts()
            assertTrue("No connected devices. Your linked devices are under Not connected." in texts, "$texts")
            assertFalse(texts.any { it.startsWith("No devices.") }, "$texts")
            assertTrue("Not connected (1)" in texts, "$texts")
        } finally {
            d.scene.close()
        }
    }
}
