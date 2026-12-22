package com.programmersbox.scrcpyviewer.ui.mirror.inspect.live

import com.programmersbox.scrcpyviewer.inspect.live.CompanionLayoutStatus
import com.programmersbox.scrcpyviewer.inspect.live.CompanionSetup
import com.programmersbox.scrcpyviewer.inspect.live.LiveLayout
import com.programmersbox.scrcpyviewer.inspect.live.LiveState
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.ui.common.mapState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** One phone's live layout as Inspect sees it. */
interface LiveControl {
    val state: StateFlow<LiveState>
    fun changes(): Flow<Long>

    /** Probes unless one ran in the last 10 s; true when On. */
    suspend fun probeSoon(): Boolean

    /** Probes now (the waiting poll); true when On. */
    suspend fun probeNow(): Boolean
    suspend fun turnOn(): LiveState
    suspend fun turnOff()
    suspend fun openSettingsOnPhone()
    suspend fun companionStatus(): CompanionLayoutStatus
    suspend fun installCompanion(): Boolean

    /** "Turn off when this phone disconnects", app-wide. */
    val offOnDisconnect: StateFlow<Boolean>
    suspend fun setOffOnDisconnect(on: Boolean)

    /** True once the hint was dismissed for this phone, with either button. */
    val hintDismissed: StateFlow<Boolean>
    fun dismissHint()
}

/** [serial]'s [LiveControl] over the app's [LiveLayout], companion installer and settings. */
fun liveControl(serial: String, live: LiveLayout, companion: CompanionSetup, settings: AppSettings): LiveControl = object : LiveControl {
    override val state: StateFlow<LiveState> = live.states.mapState { it[serial] ?: LiveState.Off }
    override fun changes(): Flow<Long> = live.changes(serial)
    override suspend fun probeSoon() = live.probeSoon(serial)
    override suspend fun probeNow() = live.probe(serial)
    override suspend fun turnOn() = live.turnOn(serial)
    override suspend fun turnOff() = live.turnOff(serial)
    override suspend fun openSettingsOnPhone() = live.openSettingsOnPhone(serial)
    override suspend fun companionStatus() = companion.status(serial)
    override suspend fun installCompanion() = companion.install(serial)
    override val offOnDisconnect: StateFlow<Boolean> = settings.settings.mapState { it.liveLayoutOffOnDisconnect }

    override suspend fun setOffOnDisconnect(on: Boolean) {
        settings.update { it.copy(liveLayoutOffOnDisconnect = on) }
        live.sendOffOnDisconnect(serial)
    }

    override val hintDismissed: StateFlow<Boolean> = settings.settings.mapState { serial in it.liveLayoutHintDismissed }

    override fun dismissHint() = settings.update { it.copy(liveLayoutHintDismissed = it.liveLayoutHintDismissed + serial) }
}
