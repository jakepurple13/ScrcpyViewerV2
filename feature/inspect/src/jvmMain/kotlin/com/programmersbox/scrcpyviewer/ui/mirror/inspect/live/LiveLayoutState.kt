package com.programmersbox.scrcpyviewer.ui.mirror.inspect.live

import com.programmersbox.scrcpyviewer.inspect.live.CompanionLayoutStatus
import com.programmersbox.scrcpyviewer.inspect.live.LiveState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/** The waiting poll's gap: the phone is checked every second while the user turns the service on there. */
const val LIVE_WAIT_POLL_MS = 1_000L

/** The waiting poll gives up after 2 minutes and shows [LiveSheet.NoAnswer]. */
const val LIVE_WAIT_LIMIT_MS = 120_000L

/** The "Make it live" card's variants. */
sealed interface LiveSheet {
    data object Offer : LiveSheet
    data class NeedsCompanion(val outdated: Boolean, val installFailed: Boolean = false) : LiveSheet
    data object Blocked : LiveSheet
    data object Waiting : LiveSheet
    data object NoAnswer : LiveSheet
}

/** What the busy chip says while something runs. */
enum class LiveBusy(val label: String) {
    TurningOn("Turning on…"),
    Installing("Installing Scrcpy Vwr Capture…"),
    Updating("Updating Scrcpy Vwr Capture…"),
    Waiting("Waiting for the phone"),
}

/**
 * Inspect's live layout controls for one phone: the card, the busy chip, the Live menu and the hint. One job at a time
 * (turn on, install, wait); a second request while one runs is ignored.
 */
class LiveLayoutState(
    val control: LiveControl,
    private val scope: CoroutineScope,
    private val pollMs: Long = LIVE_WAIT_POLL_MS,
    private val waitLimitMs: Long = LIVE_WAIT_LIMIT_MS,
) {
    private val _sheet = MutableStateFlow<LiveSheet?>(null)
    val sheet: StateFlow<LiveSheet?> = _sheet.asStateFlow()
    private val _busy = MutableStateFlow<LiveBusy?>(null)

    /** What this window runs, or a turn on another window started for the same phone. */
    val busy: StateFlow<LiveBusy?> = combine(_busy, control.state) { mine, state ->
        mine ?: LiveBusy.TurningOn.takeIf { state is LiveState.TurningOn }
    }.stateIn(scope, SharingStarted.Eagerly, null)
    val menuOpen = MutableStateFlow(false)
    private val animatingFailure = MutableStateFlow(false)

    /** A snapshot read failed on a moving screen, the hint wasn't dismissed for this phone, and live layout is off. */
    val hintShown: StateFlow<Boolean> = combine(animatingFailure, control.hintDismissed, control.state) { failed, dismissed, state ->
        failed && !dismissed && state !is LiveState.On
    }.stateIn(scope, SharingStarted.Eagerly, false)

    private var job: Job? = null

    /** True while [job] is the waiting poll: reaching On ends only that, never a turn on or an install. */
    @Volatile private var waiting = false

    init {
        scope.launch {
            control.state.collect { s ->
                if (s is LiveState.On) {
                    // Cancelling a turn on would mark the phone Off in LiveLayout; it ends by itself now.
                    if (waiting) job?.cancel()
                    _sheet.value = null
                    _busy.value = null
                } else {
                    menuOpen.value = false
                }
            }
        }
        scope.launch {
            control.present.collect { present ->
                // The phone left adb: stop asking it; the card says it didn't answer, with Try again.
                if (!present && waiting) {
                    job?.cancel()
                    _sheet.value = LiveSheet.NoAnswer
                }
            }
        }
    }

    private fun run(block: suspend () -> Unit) {
        if (job?.isActive == true) return
        job = scope.launch {
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // adb failed (the phone left): nothing is running any more. The window's scope stays whole.
            } finally {
                waiting = false
                _busy.value = null
            }
        }
    }

    /** Layout turned on or the chip shown: finds a service turned on from the phone (rate-limited). */
    fun onShown() {
        scope.launch { runCatching { control.probeSoon() } }
    }

    fun openSheet() {
        scope.launch {
            val status = runCatching { control.companionStatus() }.getOrNull() ?: return@launch
            _sheet.value = when (status) {
                CompanionLayoutStatus.Missing -> LiveSheet.NeedsCompanion(outdated = false)
                CompanionLayoutStatus.Outdated -> LiveSheet.NeedsCompanion(outdated = true)
                CompanionLayoutStatus.Ready -> LiveSheet.Offer
            }
        }
    }

    /** Closes the card; whatever it started (a wait, an install, a turn on) stops with it, so it can't come back. */
    fun closeSheet() {
        job?.cancel()
        _sheet.value = null
    }

    fun turnOn() = run { turnOnSteps() }

    private suspend fun turnOnSteps() {
        _busy.value = LiveBusy.TurningOn
        when (control.turnOn()) {
            is LiveState.On -> _sheet.value = null
            LiveState.Blocked -> _sheet.value = LiveSheet.Blocked
            LiveState.NoCompanion -> _sheet.value = LiveSheet.NeedsCompanion(outdated = false)
            LiveState.Outdated -> _sheet.value = LiveSheet.NeedsCompanion(outdated = true)
            else -> Unit
        }
    }

    fun installAndTurnOn() = run {
        val outdated = (_sheet.value as? LiveSheet.NeedsCompanion)?.outdated == true
        _busy.value = if (outdated) LiveBusy.Updating else LiveBusy.Installing
        if (control.installCompanion()) turnOnSteps()
        else _sheet.value = LiveSheet.NeedsCompanion(outdated = outdated, installFailed = true)
    }

    /** Opens Accessibility settings on the phone, then checks every second for up to 2 minutes. */
    fun openSettingsAndWait() = run {
        control.openSettingsOnPhone()
        waiting = true
        _sheet.value = LiveSheet.Waiting
        _busy.value = LiveBusy.Waiting
        val on = withTimeoutOrNull(waitLimitMs) {
            while (true) {
                delay(pollMs)
                if (control.probeNow()) break
            }
            true
        } == true
        if (!on) _sheet.value = LiveSheet.NoAnswer
    }

    fun turnOff() {
        menuOpen.value = false
        scope.launch { runCatching { control.turnOff() } }
    }

    fun setOffOnDisconnect(on: Boolean) {
        scope.launch { runCatching { control.setOffOnDisconnect(on) } }
    }

    /** A snapshot read failed with [reason]: a screen that kept moving may show the hint. */
    fun onSnapshotFailed(reason: String) {
        if (isAnimatingFailure(reason)) animatingFailure.value = true
    }

    fun dismissHint() {
        animatingFailure.value = false
        control.dismissHint()
    }

    fun seeWhatItDoes() {
        dismissHint()
        openSheet()
    }
}

/** uiautomator's failure on a screen that never goes idle. */
internal fun isAnimatingFailure(reason: String): Boolean = reason.contains("idle state", ignoreCase = true)

/** How long ago a read was: just now, 1.4 s ago, 12 s ago, 3 min ago. */
internal fun ageText(ms: Long): String = when {
    ms < 1_000 -> "just now"
    ms < 10_000 -> String.format(Locale.ROOT, "%.1f s ago", ms / 1_000.0)
    ms < 60_000 -> "${ms / 1_000} s ago"
    else -> "${ms / 60_000} min ago"
}
