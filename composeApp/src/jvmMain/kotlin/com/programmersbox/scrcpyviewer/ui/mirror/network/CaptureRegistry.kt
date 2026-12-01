package com.programmersbox.scrcpyviewer.ui.mirror.network

import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Every live [NetworkController], by device serial: each registers when its mirror window builds it and unregisters
 * on [NetworkController.close]. Lets the app (quit, and later a local automation server) reach capture without the
 * UI. [scope] lives as long as the app; stops run on it, so they finish even after a window's scope is cancelled.
 */
class CaptureRegistry(val scope: CoroutineScope) {
    private val _controllers = MutableStateFlow<Map<String, NetworkController>>(emptyMap())
    val controllers: StateFlow<Map<String, NetworkController>> = _controllers.asStateFlow()

    internal fun register(controller: NetworkController) {
        _controllers.update { it + (controller.serial to controller) }
    }

    /** Removes [controller], unless another one has registered for its serial since. */
    internal fun unregister(controller: NetworkController) {
        _controllers.update { if (it[controller.serial] === controller) it - controller.serial else it }
    }

    /** [serial]'s controller, or null when no mirror window has it open. */
    fun controller(serial: String): NetworkController? = _controllers.value[serial]

    /** [serial]'s capture mode, or null when no mirror window has it open. */
    fun mode(serial: String): CaptureMode? = _controllers.value[serial]?.mode

    /** The apps with stored exchanges on [serial] ([NetworkController.appsSeen]), or null when none is open. */
    fun appsSeen(serial: String): List<AppSeen>? = _controllers.value[serial]?.appsSeen()

    /**
     * Stops every capture (app quit), waiting at most [timeoutMs]. A phone that doesn't answer never holds the exit:
     * its stop carries on in the background, and the companion's watchdog ends capture on the phone.
     */
    suspend fun stopAll(timeoutMs: Long) {
        val all = _controllers.value.values.toList()
        if (all.isEmpty()) return
        val stops = all.map { scope.async { it.stopFor(StopReason.AppQuit) } }
        if (withTimeoutOrNull(timeoutMs) { stops.awaitAll() } == null) {
            log.log(System.Logger.Level.WARNING, "Network capture still stopping after $timeoutMs ms, exiting anyway")
        }
    }

    private companion object {
        val log: System.Logger = System.getLogger("scrcpyviewer.CaptureRegistry")
    }
}
