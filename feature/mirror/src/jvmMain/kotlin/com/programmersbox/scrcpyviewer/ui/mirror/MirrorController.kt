package com.programmersbox.scrcpyviewer.ui.mirror

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.media.RecordResult
import com.programmersbox.scrcpyviewer.options.OptionValues
import com.programmersbox.scrcpyviewer.scrcpy.DeviceMessage
import com.programmersbox.scrcpyviewer.scrcpy.ScrcpySession
import com.programmersbox.scrcpyviewer.scrcpy.SessionStatus
import com.programmersbox.scrcpyviewer.telemetry.Telemetry
import com.programmersbox.scrcpyviewer.telemetry.TelemetryEvent
import com.programmersbox.scrcpyviewer.telemetry.connectionOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * How a recording of [serial]'s session ended. [windowClosed]: the user's recording stopped because the mirror window
 * showing it closed while its session went back to the background, so no window shows the result.
 */
data class RecordingEvent(val serial: String, val result: RecordResult, val windowClosed: Boolean = false)

/**
 * The open mirror sessions, one per serial. Sessions run on [scope] (the app graph scope), so they outlive any
 * window composition; closing a window calls [close], and closing the app calls [closeAll].
 *
 * [reconnectable] holds the serials whose session is Disconnected (or Failed) while [devices] lists the serial
 * in the `device` state again, which enables the window's Reconnect button.
 *
 * A [DeviceMessage.Clipboard] from a device is passed to [setClipboard] unless the session has
 * `no-clipboard-autosync` or [clipboardMuted] says so for its serial at the time (a window following another one: the
 * leader's paste lands on its device, and the computer clipboard is the leader's to sync).
 *
 * Every session's [ScrcpySession.recordingResults] is relayed to [recordingResults] for as long as the session
 * lives, so a recording that ends after its window closed (or across a Reconnect) is still reported.
 *
 * A session opened with `window = false` runs in the [background]: no mirror window shows it, and phone audio never
 * plays on the computer. It ends when it disconnects or its device goes away; [showWindow] gives it a window.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MirrorController(
    private val scope: CoroutineScope,
    val devices: StateFlow<List<Device>>,
    private val optionsFor: (serial: String) -> OptionValues,
    private val newSession: (serial: String, values: OptionValues) -> ScrcpySession,
    private val setClipboard: (String) -> Unit = {},
    private val clipboardMuted: (serial: String) -> Boolean = { false },
    /** Gets `mirror_started` as each session starts, and `first_frame_time` once it shows a frame. */
    private val telemetry: Telemetry = Telemetry.Noop,
    /** [serial]'s options start from a preset. */
    private val usesPreset: (serial: String) -> Boolean = { false },
    /** `Settings.advancedDeviceOptions`. */
    private val advancedOptions: () -> Boolean = { false },
) {
    private val lock = Any()
    private val _open = MutableStateFlow<Map<String, ScrcpySession>>(emptyMap())
    val open: StateFlow<Map<String, ScrcpySession>> = _open.asStateFlow()

    private val _background = MutableStateFlow<Set<String>>(emptySet())
    /** The serials in [open] whose session runs with no mirror window. */
    val background: StateFlow<Set<String>> = _background.asStateFlow()

    private val _changes = MutableStateFlow(0L)
    /**
     * Bumped on every change to [open] or [background] (under [lock]). Follow this, not those two: a StateFlow collector
     * skips a value equal to the last one it saw, so one that missed a brief change (background {} to {s} and back
     * on close, reopen, Show window) never hears it was undone.
     */
    val changes: StateFlow<Long> = _changes.asStateFlow()

    private fun changed() = _changes.update { it + 1 }

    /** Serials whose window, about to compose for a session that ran in the background, should come to the front. */
    private val frontPending = HashSet<String>()

    private val _shownFromBackground = MutableStateFlow<Set<String>>(emptySet())

    /**
     * Serials whose window came from the background ([showWindow]): closing that window ([closeWindow]) puts the
     * session back there (the tray popup says Hide window for it). Cleared when the session ends.
     */
    val shownFromBackground: StateFlow<Set<String>> = _shownFromBackground.asStateFlow()

    /** The recordings agents started ([startAgentRecording]), until they end: a window closing leaves them running. */
    private val agentRecordings = ConcurrentHashMap.newKeySet<Path>()

    /** The user's recordings [closeWindow] stopped, until their result is relayed ([RecordingEvent.windowClosed]). */
    private val stoppedWithWindow = ConcurrentHashMap.newKeySet<Path>()

    /** Each background session's [endInBackground] watcher, while it runs. */
    private val backgroundWatchers = HashMap<ScrcpySession, Job>()

    private val clipboardJobs = HashMap<ScrcpySession, Job>()
    private val closing = ArrayList<Job>()

    private val _focusRequests = MutableSharedFlow<String>(extraBufferCapacity = 16)
    /** A serial whose window should come to the front (mirror requested while it is already open). */
    val focusRequests: SharedFlow<String> = _focusRequests.asSharedFlow()

    private val _screenshotRequests = MutableSharedFlow<String>(extraBufferCapacity = 16)
    /** A serial whose window should take a screenshot now, without coming to the front (asked from outside the window). */
    val screenshotRequests: SharedFlow<String> = _screenshotRequests.asSharedFlow()

    private val _closeRequests = MutableSharedFlow<String>(extraBufferCapacity = 16)
    /**
     * A serial whose window should close the way its own close button does (unsaved marks prompt, GIF exports
     * cancelled, close animation), asked from outside the window.
     */
    val closeRequests: SharedFlow<String> = _closeRequests.asSharedFlow()

    private val _recordingResults = MutableSharedFlow<RecordingEvent>(extraBufferCapacity = 64)
    /** How each recording of every session ended. */
    val recordingResults: SharedFlow<RecordingEvent> = _recordingResults.asSharedFlow()

    private val statuses = open.flatMapLatest { map ->
        if (map.isEmpty()) flowOf(emptyMap())
        else combine(map.map { (serial, s) -> s.status.map { serial to it } }) { it.toMap() }
    }

    val reconnectable: StateFlow<Set<String>> = combine(statuses, devices) { st, list ->
        val ready = list.filter { it.state == DeviceState.Device }.map { it.serial }.toSet()
        st.filter { (serial, status) -> serial in ready && (status == SessionStatus.Disconnected || status == SessionStatus.Failed) }
            .keys
    }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    /**
     * Opens a session for [serial] with its current working options, or focuses its window if it is open. With
     * [window] false the session runs in the [background]; an open session is left as it is. With [window] true a
     * background session gets its window. With [front] a new window comes to the front as it composes, even when the
     * app isn't the active one (an agent opened it).
     */
    fun open(serial: String, window: Boolean = true, front: Boolean = false) {
        synchronized(lock) {
            if (serial in _open.value) {
                if (!window) return
                if (serial in _background.value) giveWindow(serial) else _focusRequests.tryEmit(serial)
                return
            }
            start(serial, background = !window)
            if (window && front) frontPending += serial
        }
    }

    /**
     * Gives [serial]'s background session a mirror window, keeping the session, and brings that window to the front.
     * A session with a window has it focused instead. Opens nothing when no session runs.
     */
    fun showWindow(serial: String) {
        synchronized(lock) {
            if (serial in _background.value) giveWindow(serial) else focus(serial)
        }
    }

    /**
     * True once after [showWindow] (or [open] with a window) gave [serial]'s background session its window: the new
     * window reads it as it composes and comes to the front. A [focusRequests] emit would be lost, since nothing
     * collects it before the window exists.
     */
    fun takeFrontRequest(serial: String): Boolean = synchronized(lock) { frontPending.remove(serial) }

    /** Caller holds [lock]. The front request is set before the window can compose. */
    private fun giveWindow(serial: String) {
        frontPending += serial
        _shownFromBackground.update { it + serial }
        _background.update { it - serial }
        changed()
    }

    /** Asks [serial]'s mirror window to come to the front. Does nothing (opens nothing) when it is not open. */
    fun focus(serial: String) {
        if (serial in _open.value) _focusRequests.tryEmit(serial)
    }

    /** Asks [serial]'s mirror window to take a screenshot. Does nothing (opens nothing) when it is not open. */
    fun requestScreenshot(serial: String) {
        if (serial in _open.value) _screenshotRequests.tryEmit(serial)
    }

    /** Asks [serial]'s mirror window to close through its own close path. Does nothing when it is not open. */
    fun requestClose(serial: String) {
        if (serial in _open.value) _closeRequests.tryEmit(serial)
    }

    /**
     * The user closed [serial]'s mirror window. A window shown from the background ([showWindow]) goes away and the
     * session goes back to the [background], running on (same session, an agent's control and recording kept);
     * any other window [close]s with its session.
     */
    fun closeWindow(serial: String) {
        val backgrounded = synchronized(lock) {
            val session = _open.value[serial]
            if (session != null && serial in _shownFromBackground.value && serial !in _background.value) {
                _shownFromBackground.update { it - serial }
                frontPending -= serial
                _background.update { it + serial }
                changed()
                // Its watcher may have ended while the window showed (a disconnect shows the scrim there).
                endInBackground(serial, session)
                session
            } else {
                null
            }
        } ?: return close(serial)
        // The user's own recording was the window's: it stops and saves as a window closing would. An agent's runs on.
        val file = backgrounded.recording.value?.file ?: return
        if (file in agentRecordings) return
        stoppedWithWindow.add(file)
        backgrounded.stopRecording()
    }

    /**
     * Starts an agent's screen recording of [serial]'s session into [file] (format by its extension). A window shown
     * from the background that closes leaves it running ([closeWindow]). Throws as [ScrcpySession.startRecording].
     */
    fun startAgentRecording(serial: String, file: Path) {
        val session = checkNotNull(_open.value[serial]) { "No session is open for $serial" }
        agentRecordings.add(file)
        try {
            session.startRecording(file, file.fileName.toString().substringAfterLast('.'))
        } catch (e: Exception) {
            agentRecordings.remove(file)
            throw e
        }
    }

    /** Closes [serial]'s window and session. */
    fun close(serial: String) {
        val session = synchronized(lock) {
            val s = _open.value[serial] ?: return
            _open.update { it - serial }
            _background.update { it - serial }
            changed()
            frontPending -= serial
            _shownFromBackground.update { it - serial }
            s
        }
        shutDown(session)
    }

    /**
     * Replaces a disconnected session with a new one, keeping the window (or keeping it in the background). No-op
     * unless [serial] is reconnectable.
     */
    fun reconnect(serial: String) {
        val old = synchronized(lock) {
            if (serial !in reconnectable.value) return
            val old = _open.value[serial] ?: return
            start(serial, background = serial in _background.value)
            old
        }
        shutDown(old)
    }

    /** Closes every session and waits for their teardown (server stopped, tunnel removed). */
    suspend fun closeAll() {
        val sessions = synchronized(lock) {
            val all = _open.value.values.toList()
            _open.value = emptyMap()
            _background.value = emptySet()
            changed()
            frontPending.clear()
            _shownFromBackground.value = emptySet()
            all
        }
        sessions.forEach(::shutDown)
        val pending = synchronized(lock) { closing.toList() }
        pending.joinAll()
    }

    /** Caller holds [lock]. A [background] session never plays phone audio on the computer. */
    private fun start(serial: String, background: Boolean) {
        val startedNanos = System.nanoTime()
        val values = optionsFor(serial).let {
            if (background) OptionValues(it.entries + ("no-audio-playback" to null)) else it
        }
        val session = newSession(serial, values)
        // In the background before it is open: Main.kt never sees it open without it, so never composes a window.
        if (background) _background.update { it + serial }
        _open.update { it + (serial to session) }
        changed()
        if (background) endInBackground(serial, session)
        val connection = connectionOf(serial, isTcp = devices.value.firstOrNull { it.serial == serial }?.isTcp == true)
        telemetry.track(
            TelemetryEvent.MirrorStarted(
                connection = connection,
                usedPreset = usesPreset(serial),
                advancedOptions = advancedOptions(),
                optionCount = values.entries.size,
                audio = "no-audio" !in values.entries,
            ),
        )
        // Ends at the first frame, or when the session ends without one.
        scope.launch {
            val shown = merge(
                session.frames.filterNotNull().map { true },
                session.status.filter { it == SessionStatus.Disconnected || it == SessionStatus.Failed }.map { false },
            ).first()
            if (shown) {
                telemetry.track(TelemetryEvent.FirstFrameTime((System.nanoTime() - startedNanos) / 1_000_000, connection))
            }
        }
        // Ends when the session's teardown completes its result channel.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            session.recordingResults.collect { result ->
                val file = result.file
                if (file != null) agentRecordings.remove(file)
                val withWindow = file != null && stoppedWithWindow.remove(file)
                _recordingResults.tryEmit(RecordingEvent(serial, result, windowClosed = withWindow))
            }
        }
        if ("no-clipboard-autosync" !in values.entries) {
            // UNDISPATCHED: subscribed before this returns, so no early clipboard message is missed.
            clipboardJobs[session] = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                session.deviceMessages.collect { msg ->
                    if (msg is DeviceMessage.Clipboard && !clipboardMuted(serial)) runCatching { setClipboard(msg.text) }
                }
            }
        }
    }

    /**
     * Closes [session] when it disconnects or [serial]'s device goes away, unless by then it has a window (which
     * shows the Disconnected scrim and Reconnect) or was replaced. One watcher per session at a time. Caller holds
     * [lock].
     */
    private fun endInBackground(serial: String, session: ScrcpySession) {
        if (backgroundWatchers[session]?.isActive == true) return
        // Present at start, or seen later: its leaving the list is the device going away.
        val seen = AtomicBoolean(devices.value.any { it.serial == serial })
        backgroundWatchers[session] = scope.launch {
            merge(
                session.status.filter { it == SessionStatus.Disconnected || it == SessionStatus.Failed }.map { },
                devices.map { list -> list.any { it.serial == serial } }
                    .filter { present -> if (present) { seen.set(true); false } else seen.get() }
                    .map { },
            ).first()
            val ended = synchronized(lock) {
                (serial in _background.value && _open.value[serial] === session).also {
                    if (it) {
                        _open.update { m -> m - serial }
                        _background.update { b -> b - serial }
                        changed()
                        _shownFromBackground.update { it - serial }
                    }
                }
            }
            if (ended) shutDown(session)
        }
    }

    private fun shutDown(session: ScrcpySession) {
        synchronized(lock) {
            clipboardJobs.remove(session)?.cancel()
            backgroundWatchers.remove(session)?.cancel()
            // Nothing shows the session now (its window closed, or the reconnected session replaced it): the last
            // frame the Disconnected scrim kept can go.
            val job = scope.launch {
                try {
                    session.close()
                } finally {
                    session.releaseLastFrame()
                }
            }
            closing += job
            job.invokeOnCompletion { synchronized(lock) { closing -= job } }
        }
    }
}
