package com.programmersbox.scrcpyviewer.ui.tray

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.bugreport.BugReportJob
import com.programmersbox.scrcpyviewer.bugreport.JobState
import com.programmersbox.scrcpyviewer.bugreport.ReportOrigin
import com.programmersbox.scrcpyviewer.bugreport.StartResult
import com.programmersbox.scrcpyviewer.state.Settings
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorRequests
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.ArrangeLayout
import com.programmersbox.scrcpyviewer.ui.navigation.MainWindowRequest
import com.programmersbox.scrcpyviewer.ui.navigation.MainWindowRequests
import com.programmersbox.scrcpyviewer.ui.navigation.TopLevelRoute
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals

class TrayCommandsTest {
    private val mirrorRequests = MirrorRequests()
    private val mainWindow = MainWindowRequests()
    private val calls = ArrayList<String>()
    private var mirrorable = true

    private val commands = TrayCommands(
        mirrorRequests = mirrorRequests,
        mainWindow = mainWindow,
        canMirror = { mirrorable },
        focus = { calls += "focus $it" },
        select = { calls += "select $it" },
        quit = { calls += "quit" },
        arrange = { calls += "arrange $it" },
        keepTiled = { calls += "keep tiled $it" },
        takeBugReport = { calls += "bug report $it" },
        useMaterialLook = { calls += "material look" },
    )

    /** The first value [flow] gets while [action] runs. */
    private fun <T> firstOf(flow: Flow<T>, action: () -> Unit): T = runBlocking {
        val first = async(start = CoroutineStart.UNDISPATCHED) { withTimeout(5_000) { flow.first() } }
        action()
        first.await()
    }

    @Test
    fun `mirror goes through MirrorRequests like the Devices Mirror button`() {
        assertEquals("a", firstOf(mirrorRequests) { commands.dispatch(TrayAction.Mirror, "a") })
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `mirror with invalid options selects the device and shows the Devices screen`() {
        mirrorable = false
        val request = firstOf(mainWindow.requests) { commands.dispatch(TrayAction.Mirror, "a") }
        assertEquals(MainWindowRequest(TopLevelRoute.Devices), request)
        assertEquals(listOf("select a"), calls)
    }

    @Test
    fun `useMaterialLook runs the handler`() {
        commands.dispatch(TrayAction.UseMaterialLook, null)
        assertEquals(listOf("material look"), calls)
    }

    @Test
    fun useMaterialLookKeepsCustomSkin() {
        val before = Settings(themeStyle = ThemeStyle.Custom.name, customSkin = "vaporwave")
        val after = before.withMaterialLook()
        assertEquals(ThemeStyle.Material.name, after.themeStyle)
        assertEquals("vaporwave", after.customSkin)
    }

    @Test
    fun `focus asks the mirror window forward`() {
        commands.dispatch(TrayAction.Focus, "a")
        assertEquals(listOf("focus a"), calls)
    }

    @Test
    fun `open brings the main window forward without changing screen`() {
        assertEquals(MainWindowRequest(null), firstOf(mainWindow.requests) { commands.dispatch(TrayAction.OpenMain, null) })
    }

    @Test
    fun `settings brings the main window forward on Settings`() {
        assertEquals(
            MainWindowRequest(TopLevelRoute.Settings),
            firstOf(mainWindow.requests) { commands.dispatch(TrayAction.Settings, null) },
        )
    }

    @Test
    fun `quit uses the shutdown path`() {
        commands.dispatch(TrayAction.Quit, null)
        assertEquals(listOf("quit"), calls)
    }

    @Test
    fun `device actions without a serial do nothing`() {
        commands.dispatch(TrayAction.Mirror, null)
        commands.dispatch(TrayAction.Focus, null)
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `take bug report goes to the tray's bug reports`() {
        commands.dispatch(TrayAction.TakeBugReport("a"), "a")
        assertEquals(listOf("bug report a"), calls)
    }

    @Test
    fun `tray bug reports show their failure until the next job`() = kotlinx.coroutines.test.runTest {
        val finished = kotlinx.coroutines.flow.MutableSharedFlow<BugReportJob>(extraBufferCapacity = 4)
        var result: StartResult = StartResult.Started
        val phone = Device("S", DeviceState.Device, "device", "Pixel", null, null, isTcp = false)
        val origins = mutableListOf<ReportOrigin>()
        val reports = TrayBugReports(start = { _, origin -> origins += origin; result }, finished = finished, scope = backgroundScope)
        testScheduler.runCurrent()
        reports.start(phone)
        assertEquals(listOf(ReportOrigin.Tray), origins)
        finished.emit(BugReportJob("S", "Pixel", JobState.Failed("Pixel disconnected. The bug report stopped."), ReportOrigin.Tray))
        testScheduler.runCurrent()
        assertEquals(mapOf("S" to "Pixel disconnected. The bug report stopped."), reports.failures.value)
        // A job started elsewhere leaves the row alone.
        finished.emit(BugReportJob("T", "Tab", JobState.Failed("x")))
        testScheduler.runCurrent()
        assertEquals(setOf("S"), reports.failures.value.keys)
        reports.start(phone)
        assertEquals(emptyMap(), reports.failures.value, "the next job clears it")
        // That tray job is cancelled (never emitted); a later job on S from the main window fails: not the row's.
        finished.emit(BugReportJob("S", "Pixel", JobState.Failed("later"), ReportOrigin.MainWindow))
        testScheduler.runCurrent()
        assertEquals(emptyMap(), reports.failures.value)
        result = StartResult.Refused("Bug reports need Android 7 or newer.")
        reports.start(phone)
        assertEquals(mapOf("S" to "Bug reports need Android 7 or newer."), reports.failures.value)
    }

    @Test
    fun `arrange entries go to the arranger`() {
        commands.dispatch(TrayAction.Arrange(ArrangeLayout.Focus), null)
        commands.dispatch(TrayAction.KeepTiled(true), null)
        commands.dispatch(TrayAction.KeepTiled(false), null)
        assertEquals(listOf("arrange Focus", "keep tiled true", "keep tiled false"), calls)
    }
}
