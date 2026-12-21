package com.programmersbox.scrcpyviewer.ui.navigation

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import java.nio.file.Path

/** What Run on many runs on every picked phone. */
@Serializable
enum class RunMode { Shell, Adb, Install, Push, Action }

/**
 * Open Run on many with [serials] picked, on [mode] when not null, with [file] (an APK or a file to push) filled in,
 * and with [actionId]'s quick action (or macro) picked.
 */
data class RunManyRequest(val serials: List<String>, val mode: RunMode? = null, val file: Path? = null, val actionId: String? = null)

/** Requests from other screens to open Run on many. Consumed by the main window. Safe from any thread. */
class RunManyNavigation {
    private val _requests = MutableSharedFlow<RunManyRequest>(extraBufferCapacity = 8)
    val requests: SharedFlow<RunManyRequest> = _requests.asSharedFlow()

    fun open(serials: List<String>, mode: RunMode? = null, file: Path? = null, actionId: String? = null) {
        _requests.tryEmit(RunManyRequest(serials, mode, file, actionId))
    }

    private val _selectingCount = MutableStateFlow(0)

    /** How many phones the Devices screen has picked while it selects for Run on many (0 when not selecting). */
    val selectingCount: StateFlow<Int> = _selectingCount.asStateFlow()

    fun setSelectingCount(count: Int) {
        _selectingCount.value = count
    }
}
