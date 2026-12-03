package com.programmersbox.scrcpyviewer.ui.traces.record

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.traces.record.TRACE_RECORD_MIN_SDK
import com.programmersbox.scrcpyviewer.traces.record.TraceBufferSizesMb
import com.programmersbox.scrcpyviewer.traces.record.TraceLength
import com.programmersbox.scrcpyviewer.traces.record.TracePreset
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordOptions
import com.programmersbox.scrcpyviewer.traces.record.TraceSource
import com.programmersbox.scrcpyviewer.traces.record.toggle
import com.programmersbox.scrcpyviewer.ui.common.mapState
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update

/** Why [device] can't record a trace (older than Android 9), or null when it can. */
fun phoneUnavailableReason(device: Device): String? {
    val sdk = device.info?.sdk ?: return null
    return if (sdk < TRACE_RECORD_MIN_SDK) "Needs Android 9 or newer" else null
}

/**
 * The record dialog's choices: the phone, then the options it records with. Starts at the choices saved when Record
 * was last pressed ([AppSettings] `lastTraceRecord`), and saves them again only on [remember].
 *
 * The phone is [initialSerial] (or the one last picked) while it is connected and can record; otherwise the first
 * listed phone that can. Phones older than Android 9 are listed ([phones]) but never picked.
 */
class RecordFormState(
    private val settings: AppSettings,
    devices: StateFlow<List<Device>>,
    initialSerial: String?,
) {
    private val _options = MutableStateFlow(settings.settings.value.lastTraceRecord ?: TraceRecordOptions())
    val options: StateFlow<TraceRecordOptions> = _options.asStateFlow()

    /** Connected phones, the ones too old to record included. */
    val phones: StateFlow<List<Device>> = devices.mapState { list -> list.filter { it.state == DeviceState.Device } }

    private val picked = MutableStateFlow(initialSerial)

    /** The phone the trace records on; null when no listed phone can record. */
    val serial: StateFlow<String?> = Combined(picked, phones) { pick, list ->
        val usable = list.filter { phoneUnavailableReason(it) == null }
        usable.firstOrNull { it.serial == pick }?.serial ?: usable.firstOrNull()?.serial
    }

    private val _enableTraced = MutableStateFlow(true)

    /** Android 9 only: turn on `traced` before recording (the dialog asks; on by default). */
    val enableTraced: StateFlow<Boolean> = _enableTraced.asStateFlow()

    /** The picked phone, or null. */
    fun phone(): Device? = serial.value?.let { s -> phones.value.firstOrNull { it.serial == s } }

    /** Picks the phone [serial]; ignored when it isn't listed or can't record. */
    fun pickPhone(serial: String) {
        val device = phones.value.firstOrNull { it.serial == serial } ?: return
        if (phoneUnavailableReason(device) == null) picked.value = serial
    }

    /** A preset sets its own sources; Custom keeps the ticked ones. App startup turns cold start on. */
    fun pickPreset(p: TracePreset) = set {
        when (p) {
            TracePreset.Custom -> it.copy(preset = p)
            TracePreset.AppStartup -> it.copy(preset = p, sources = p.sources, coldStart = if (it.preset == p) it.coldStart else true)
            else -> it.copy(preset = p, sources = p.sources)
        }
    }

    /** Ticks or unticks [s] by hand, which makes the preset Custom. */
    fun toggle(s: TraceSource) = set { it.toggle(s) }

    fun pickApp(pkg: String?) = set { it.copy(app = pkg?.takeIf { p -> p.isNotBlank() }) }

    fun setColdStart(on: Boolean) = set { it.copy(coldStart = on) }

    fun setLength(l: TraceLength) = set { it.copy(length = l) }

    fun setBuffer(mb: Int) {
        if (mb in TraceBufferSizesMb) set { it.copy(bufferMb = mb) }
    }

    fun setEnableTraced(on: Boolean) {
        _enableTraced.value = on
    }

    /** Saves the current choices as the next dialog's starting point. Called when Record is pressed. */
    fun remember() {
        val now = options.value
        settings.update { it.copy(lastTraceRecord = now) }
    }

    // Cold start is only an App startup option: any other preset drops it.
    private fun set(change: (TraceRecordOptions) -> TraceRecordOptions) = _options.update { old ->
        change(old).let { if (it.preset != TracePreset.AppStartup && it.coldStart) it.copy(coldStart = false) else it }
    }
}

/** [a] and [b] through [transform], current the moment either changes (no coroutine in between, like `mapState`). */
@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
private class Combined<A, B, R>(
    private val a: StateFlow<A>,
    private val b: StateFlow<B>,
    private val transform: (A, B) -> R,
) : StateFlow<R> {
    override val value: R get() = transform(a.value, b.value)

    override val replayCache: List<R> get() = listOf(value)

    override suspend fun collect(collector: FlowCollector<R>): Nothing {
        combine(a, b, transform).distinctUntilChanged().collect(collector)
        awaitCancellation()
    }
}
