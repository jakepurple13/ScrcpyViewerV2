package com.programmersbox.scrcpyviewer.ui.mirror.inspect.live

import com.programmersbox.scrcpyviewer.inspect.live.CompanionLayoutStatus
import com.programmersbox.scrcpyviewer.inspect.live.LiveState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** One phone's live layout with settable answers and call counters. */
class FakeLiveControl : LiveControl {
    override val state = MutableStateFlow<LiveState>(LiveState.Off)
    val changeFlow = MutableSharedFlow<Long>(extraBufferCapacity = 16)
    var companion = CompanionLayoutStatus.Ready
    /** What turnOn ends in. */
    var turnOnResult: LiveState = LiveState.On(null, 0)
    /** When set, turnOn waits for it first. */
    var turnOnGate: CompletableDeferred<Unit>? = null
    var installResult = true
    var installGate: CompletableDeferred<Unit>? = null
    /** probeNow finds the service on from this call on (1-based); null never. */
    var onAtProbe: Int? = null
    var probeSoonFinds = false

    var turnOns = 0
    var turnOffs = 0
    var probes = 0
    var probeSoons = 0
    var installs = 0
    var settingsOpened = 0

    override fun changes(): Flow<Long> = changeFlow

    override suspend fun probeSoon(): Boolean {
        probeSoons++
        if (probeSoonFinds) state.value = LiveState.On(null, 0)
        return state.value is LiveState.On
    }

    override suspend fun probeNow(): Boolean {
        probes++
        onAtProbe?.let { if (probes >= it) state.value = LiveState.On(null, 0) }
        return state.value is LiveState.On
    }

    override suspend fun turnOn(): LiveState {
        turnOns++
        turnOnGate?.await()
        state.value = turnOnResult
        return turnOnResult
    }

    override suspend fun turnOff() {
        turnOffs++
        state.value = LiveState.Off
    }

    override suspend fun openSettingsOnPhone() {
        settingsOpened++
    }

    override suspend fun companionStatus() = companion

    override suspend fun installCompanion(): Boolean {
        installs++
        installGate?.await()
        return installResult
    }

    override val offOnDisconnect = MutableStateFlow(true)

    override suspend fun setOffOnDisconnect(on: Boolean) {
        offOnDisconnect.value = on
    }

    override val hintDismissed = MutableStateFlow(false)

    override fun dismissHint() {
        hintDismissed.value = true
    }
}
