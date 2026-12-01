package com.programmersbox.scrcpyviewer.ui.mirror.logcat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember

/**
 * Scenes have no AppWindow, so a scene that renders a logcat view provides its own wrap switch (never shared between
 * tests: [LocalLogcatWrap] has no default).
 */
@Composable
fun WithLogcatWrap(wrap: LogcatWrap = remember { MemoryLogcatWrap() }, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalLogcatWrap provides wrap, content = content)
