package com.programmersbox.scrcpyviewer.ui.mirror.logcat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.programmersbox.scrcpyviewer.state.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach

/** The soft wrap switch that the live Logcat tab, a bug report's Logcat and its Kernel log all share. */
interface LogcatWrap {
    val wrap: Boolean
    fun toggle()
}

/** Wrap kept in memory only: the default for previews and tests. */
class MemoryLogcatWrap(initial: Boolean = false) : LogcatWrap {
    override var wrap by mutableStateOf(initial)
    override fun toggle() {
        wrap = !wrap
    }
}

/**
 * Wrap saved as [com.programmersbox.scrcpyviewer.state.Settings.logcatWrap]. [wrap] is Compose state that follows
 * `settings.settings`, so every reader sees a change made by any other at once. Call [close] to stop following.
 */
class SettingsLogcatWrap(private val settings: AppSettings) : LogcatWrap {
    private var current by mutableStateOf(settings.settings.value.logcatWrap)

    // Unconfined: the state is written on the thread that updates the settings, so it is never a frame behind.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    init {
        settings.settings.map { it.logcatWrap }
            .onEach { current = it }
            .launchIn(scope)
    }

    override val wrap: Boolean get() = current

    override fun toggle() = settings.update { it.copy(logcatWrap = !it.logcatWrap) }

    fun close() = scope.cancel()
}

/** Provided by every AppWindow from the app's one [SettingsLogcatWrap]; a scene without a window provides its own. */
val LocalLogcatWrap = staticCompositionLocalOf<LogcatWrap> { error("LocalLogcatWrap not provided") }
