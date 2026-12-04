package com.programmersbox.scrcpyviewer.ui.traces.record

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.traces.record.TraceLength
import com.programmersbox.scrcpyviewer.traces.record.TracePreset
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordOptions
import com.programmersbox.scrcpyviewer.traces.record.TraceSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecordFormStateTest {
    private val tmp: Path = createTempDirectory("record-form")
    private val settings = AppSettings(tmp.resolve("settings.json"))

    private fun phone(serial: String, sdk: Int, model: String = "Phone $serial") =
        Device(serial, DeviceState.Device, "device", model, null, 1, false, DeviceInfo(model, "x", sdk))

    private val a15 = phone("R5CX12GDWPZ", 36, "Galaxy A15")
    private val pixel = phone("39121FDJH004AB", 35, "Pixel 8 Pro")
    private val old = phone("OLD123", 27, "Nexus 5X")
    private val devices = MutableStateFlow(listOf(a15, pixel, old))

    @AfterTest
    fun tearDown() {
        tmp.toFile().deleteRecursively()
    }

    @Test
    fun remembersLastChoices() {
        val form = RecordFormState(settings, devices, null)
        assertEquals(TraceRecordOptions(), form.options.value, "defaults with nothing remembered")
        form.pickPreset(TracePreset.Memory)
        form.pickApp("com.example.shop")
        form.setLength(TraceLength.S30)
        form.setBuffer(256)
        assertNull(settings.settings.value.lastTraceRecord, "nothing saved before Record")
        form.remember()
        val saved = settings.settings.value.lastTraceRecord
        assertEquals(form.options.value, saved)

        // A new form (and a new settings read from the same file) starts at the saved choices.
        val again = RecordFormState(AppSettings(tmp.resolve("settings.json")), devices, null)
        assertEquals(TracePreset.Memory, again.options.value.preset)
        assertEquals(TracePreset.Memory.sources, again.options.value.sources)
        assertEquals("com.example.shop", again.options.value.app)
        assertEquals(TraceLength.S30, again.options.value.length)
        assertEquals(256, again.options.value.bufferMb)
    }

    /** A viewer tab's "Record again with …": the last choices with that source ticked, the first phone that can record. */
    @Test
    fun recordAgainTicksTheSource() {
        val form = RecordFormState(settings, devices, null)
        form.pickPreset(TracePreset.General)
        form.setLength(TraceLength.S30)
        form.remember()
        val host = RecordDialogHost(settings, devices)
        host.recordAgain(TraceSource.FrameTimeline)
        val opened = host.form!!.options.value
        assertEquals(TracePreset.Custom, opened.preset, "ticking by hand makes it Custom")
        assertEquals(TracePreset.General.sources + TraceSource.FrameTimeline, opened.sources)
        assertEquals(TraceLength.S30, opened.length, "the rest of the last choices kept")
        assertEquals(a15.serial, host.form!!.serial.value, "the first phone that can record")
        // A source already ticked stays ticked, and the preset stays.
        host.recordAgain(TraceSource.Logcat)
        assertEquals(TracePreset.General, host.form!!.options.value.preset)
        assertEquals(TracePreset.General.sources, host.form!!.options.value.sources)
        // Nothing remembered: the defaults plus the source.
        val fresh = RecordDialogHost(AppSettings(tmp.resolve("other.json")), devices)
        fresh.recordAgain(TraceSource.PowerRails)
        assertEquals(TracePreset.Scrolling.sources + TraceSource.PowerRails, fresh.form!!.options.value.sources)
    }

    @Test
    fun toggleMakesCustom() {
        val form = RecordFormState(settings, devices, null)
        form.toggle(TraceSource.PowerRails)
        assertEquals(TracePreset.Custom, form.options.value.preset)
        assertEquals(TracePreset.Scrolling.sources + TraceSource.PowerRails, form.options.value.sources)
        // Picking Custom keeps the ticked set; picking a preset sets its own.
        form.pickPreset(TracePreset.Custom)
        assertEquals(TracePreset.Scrolling.sources + TraceSource.PowerRails, form.options.value.sources)
        form.pickPreset(TracePreset.Battery)
        assertEquals(TracePreset.Battery.sources, form.options.value.sources)
        // Cold start belongs to App startup only.
        form.pickPreset(TracePreset.AppStartup)
        form.setColdStart(true)
        assertTrue(form.options.value.coldStart)
        form.toggle(TraceSource.Logcat)
        assertFalse(form.options.value.coldStart, "leaving App startup drops cold start")
    }

    @Test
    fun oldPhoneDisabled() {
        val form = RecordFormState(settings, devices, null)
        assertTrue(old in form.phones.value, "the old phone is listed")
        assertEquals("Needs Android 9 or newer", phoneUnavailableReason(old))
        assertNull(phoneUnavailableReason(a15))
        form.pickPhone(old.serial)
        assertEquals(a15.serial, form.serial.value, "the old phone can't be picked")
        // Picked first only when it can record, even when asked for.
        val asked = RecordFormState(settings, devices, old.serial)
        assertEquals(a15.serial, asked.serial.value)
        // Only an old phone: nothing picked.
        val onlyOld = RecordFormState(settings, MutableStateFlow(listOf(old)), null)
        assertNull(onlyOld.serial.value)
    }

    @Test
    fun initialSerialPicked() {
        val form = RecordFormState(settings, devices, pixel.serial)
        assertEquals(pixel.serial, form.serial.value)
        form.pickPhone(a15.serial)
        assertEquals(a15.serial, form.serial.value)
        // The picked phone unplugged: the first phone that can record takes its place.
        devices.value = listOf(pixel, old)
        assertEquals(pixel.serial, form.serial.value)
    }

    @Test
    fun enableTracedOnByDefault() {
        val form = RecordFormState(settings, devices, null)
        assertTrue(form.enableTraced.value)
        form.setEnableTraced(false)
        assertFalse(form.enableTraced.value)
    }

    @Test
    fun setOptionsRestoresAFailedJobsChoices() {
        val form = RecordFormState(settings, devices, null)
        val failed = TraceRecordOptions(TracePreset.AppStartup, app = "com.example.shop", coldStart = true, length = TraceLength.S30, bufferMb = 256)
        form.setOptions(failed)
        assertEquals(failed, form.options.value)
        assertNull(settings.settings.value.lastTraceRecord, "setting options saves nothing before Record")
        // The form's own rules still hold: cold start only with App startup, buffer only from the listed sizes.
        form.setOptions(TraceRecordOptions(TracePreset.Memory, coldStart = true, bufferMb = 100))
        assertFalse(form.options.value.coldStart)
        assertEquals(64, form.options.value.bufferMb)
        assertEquals(TracePreset.Memory, form.options.value.preset)
    }

    @Test
    fun dialogHostOpensForThePhoneWithOptions() {
        val host = RecordDialogHost(settings, devices)
        assertNull(host.form)
        host.open(pixel.serial)
        assertEquals(pixel.serial, host.form?.serial?.value)
        assertEquals(TraceRecordOptions(), host.form?.options?.value)
        val failed = TraceRecordOptions(TracePreset.Battery, length = TraceLength.M1)
        host.open(a15.serial, failed)
        assertEquals(a15.serial, host.form?.serial?.value)
        assertEquals(failed, host.form?.options?.value)
        host.close()
        assertNull(host.form)
        // No phone asked for: the first that can record.
        host.open(null)
        assertEquals(a15.serial, host.form?.serial?.value)
    }

    @Test
    fun failureSnackbarOffersTryAgain() = kotlinx.coroutines.runBlocking {
        val snackbar = androidx.compose.material3.SnackbarHostState()
        val failures = kotlinx.coroutines.flow.MutableSharedFlow<com.programmersbox.scrcpyviewer.traces.record.TraceRecordJob>(extraBufferCapacity = 4)
        val retried = mutableListOf<com.programmersbox.scrcpyviewer.traces.record.TraceRecordJob>()
        val options = TraceRecordOptions(TracePreset.Memory, length = TraceLength.S30)
        val job = com.programmersbox.scrcpyviewer.traces.record.TraceRecordJob(
            pixel.serial, "Pixel 8 Pro", options,
            com.programmersbox.scrcpyviewer.traces.record.RecordState.Failed("Pixel 8 Pro disconnected. The trace stopped."), 0,
        )
        val collector = launch(kotlinx.coroutines.Dispatchers.Default) { showRecordFailures(failures, snackbar) { retried += it } }
        kotlinx.coroutines.withTimeout(5_000) { while (failures.subscriptionCount.value == 0) kotlinx.coroutines.delay(10) }
        failures.emit(job)
        val shown = kotlinx.coroutines.withTimeout(5_000) {
            var data = snackbar.currentSnackbarData
            while (data == null) {
                kotlinx.coroutines.delay(10)
                data = snackbar.currentSnackbarData
            }
            data
        }
        assertEquals("Pixel 8 Pro disconnected. The trace stopped.", shown.visuals.message)
        assertEquals(TryAgainText, shown.visuals.actionLabel)
        shown.performAction()
        kotlinx.coroutines.withTimeout(5_000) { while (retried.isEmpty()) kotlinx.coroutines.delay(10) }
        assertEquals(listOf(job), retried)
        // Try again reopens the dialog for that phone with the failed job's choices.
        val host = RecordDialogHost(settings, devices)
        host.open(retried.single().serial, retried.single().options)
        assertEquals(pixel.serial, host.form?.serial?.value)
        assertEquals(options, host.form?.options?.value)
        collector.cancel()
    }
}
