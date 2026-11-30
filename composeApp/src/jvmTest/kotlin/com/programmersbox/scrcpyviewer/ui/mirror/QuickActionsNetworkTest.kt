package com.programmersbox.scrcpyviewer.ui.mirror

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.capture.SessionState
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import com.programmersbox.scrcpyviewer.telemetry.TelemetryEvent
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetRig
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The sheet tells the Network controller when its tab shows, reports the tab like the others and shows the live dot. */
class QuickActionsNetworkTest {
    private val rig = NetRig()
    private val telemetry = FakeTelemetry()
    private val adb = object : AdbClient(adbPath = { error("no real adb in tests") }) {
        override suspend fun shell(serial: String, cmd: String): String = ""
    }
    private val qa = QuickActions(
        DeviceQuickActions(adb, "SER"), rig.scope, serial = "SER", network = rig.controller, telemetry = telemetry,
    ) {}

    @AfterTest
    fun tearDown() = rig.close()

    @Test
    fun `with auto-start on, opening the Network tab starts capture and leaving it stops it`() {
        rig.controller.sheet.app = com.programmersbox.scrcpyviewer.ui.mirror.network.NOTES
        rig.controller.autoStart = true
        qa.toggleSheet()
        rig.advance()
        assertTrue(rig.capture.starts.isEmpty(), "the Actions tab doesn't start it")
        qa.onEvent(QuickActionEvent.SelectTab(SheetTab.Network))
        rig.advance()
        assertEquals(1, rig.capture.starts.size)
        assertTrue(qa.uiState.networkLive, "the segment shows the live dot")
        qa.onEvent(QuickActionEvent.SelectTab(SheetTab.Logcat))
        rig.advance()
        assertEquals(1, rig.capture.stops)
        assertFalse(qa.uiState.networkLive)
        assertTrue(rig.controller.session is SessionState.Off)
    }

    @Test
    fun `with auto-start off, switching tabs never starts or stops capture`() {
        qa.toggleSheet()
        qa.onEvent(QuickActionEvent.SelectTab(SheetTab.Network))
        rig.advance()
        assertTrue(rig.capture.starts.isEmpty())
        rig.controller.start()
        rig.advance()
        qa.onEvent(QuickActionEvent.SelectTab(SheetTab.Apps))
        qa.close()
        rig.advance()
        assertEquals(0, rig.capture.stops, "capture outlives the tab")
    }

    @Test
    fun `opening the Network tab is reported like the other tabs`() {
        qa.onEvent(QuickActionEvent.SelectTab(SheetTab.Network))
        assertEquals(listOf("network"), telemetry.events.filterIsInstance<TelemetryEvent.SheetTabOpened>().map { it.tab })
    }

    @Test
    fun `the Network tab keeps its own width`() {
        assertEquals(QUICK_ACTIONS_NETWORK_WIDTH, SheetWidths()[SheetTab.Network])
        assertEquals(SheetWidths(network = 700.androidxDp), SheetWidths().with(SheetTab.Network, 700.androidxDp))
        assertEquals(QUICK_ACTIONS_NETWORK_WIDTH, SheetWidths.fromSettings(280, 400, 480, 440, network = 100).network)
    }

    private val Int.androidxDp get() = androidx.compose.ui.unit.Dp(toFloat())

    @Test
    fun `the Network segment shows the window icon while a window is out`() {
        assertFalse(qa.uiState.networkPopped)
        val w = rig.controller.popOut()
        assertTrue(qa.uiState.networkPopped)
        rig.controller.closeWindow(w.id)
        assertFalse(qa.uiState.networkPopped)
    }
}
