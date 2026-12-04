package com.programmersbox.scrcpyviewer.ui.mirror.network

import com.programmersbox.scrcpyviewer.agent.DeviceWindow
import com.programmersbox.scrcpyviewer.agent.DeviceWindows
import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Every live [NetworkController], by device serial: each registers when its mirror window builds it and unregisters
 * on [NetworkController.close]. Lets the app (quit, and later a local automation server) reach capture without the
 * UI. [scope] lives as long as the app; stops run on it, so they finish even after a window's scope is cancelled.
 */
class CaptureRegistry(val scope: CoroutineScope) : DeviceWindows {
    private val _controllers = MutableStateFlow<Map<String, NetworkController>>(emptyMap())
    val controllers: StateFlow<Map<String, NetworkController>> = _controllers.asStateFlow()

    internal fun register(controller: NetworkController) {
        _controllers.update { it + (controller.serial to controller) }
        openedListeners.forEach { listener -> scope.launch { listener(controller) } }
    }

    private val openedListeners = CopyOnWriteArrayList<suspend (DeviceWindow) -> Unit>()

    /** Calls [listener] (on [scope]) with each mirror window's controller as it registers. */
    override fun onOpened(listener: suspend (DeviceWindow) -> Unit) {
        openedListeners += listener
    }

    private val closedListeners = CopyOnWriteArrayList<(String) -> Unit>()

    /** Calls [listener] with the serial each time a mirror window's controller closes (agent bookkeeping ends). */
    override fun onClosed(listener: (serial: String) -> Unit) {
        closedListeners += listener
    }

    /** Removes [controller], unless another one has registered for its serial since. */
    internal fun unregister(controller: NetworkController) {
        var removed = false
        _controllers.update {
            removed = it[controller.serial] === controller
            if (removed) it - controller.serial else it
        }
        if (removed) closedListeners.forEach { it(controller.serial) }
    }

    /** [serial]'s controller, or null when no mirror window has it open. */
    fun controller(serial: String): NetworkController? = _controllers.value[serial]

    override fun window(serial: String): DeviceWindow? = controller(serial)

    /** The AI tools any open mirror window holds ([NetworkController.agentToolsInUse]). */
    fun agentToolsInUse(): Set<String> = _controllers.value.values.flatMapTo(HashSet()) { it.agentToolsInUse() }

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
