package com.programmersbox.scrcpyviewer.di

import com.programmersbox.scrcpyviewer.telemetry.CrashCapture
import java.nio.file.Path
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.koin.core.annotation.Provided

/** Where settings, presets and device options are stored. Given to Koin at start (tests use a temp dir). */
@Provided
class DataDir(val path: Path)

/**
 * The scope stores, the device tracker and mirror sessions run on; it lives as long as the app. A coroutine that
 * fails in it is reported as a crash ([CrashCapture.coroutineExceptionHandler]).
 */
class AppScope : CoroutineScope by CoroutineScope(SupervisorJob() + Dispatchers.Default + CrashCapture.coroutineExceptionHandler)
