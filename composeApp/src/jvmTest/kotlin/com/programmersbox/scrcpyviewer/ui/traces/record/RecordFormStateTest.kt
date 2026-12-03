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
}
