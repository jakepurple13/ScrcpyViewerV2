package com.programmersbox.scrcpyviewer.repro.auto

import com.programmersbox.scrcpyviewer.state.ReproSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/** Says a repro was saved on its own; the app posts a notification with Open. */
fun interface ReproNotices {
    fun saved(file: Path, app: String)
}

/** How long the watch waits before starting again after its stream ended. */
private const val RETRY_MS = 5_000L

/** One auto-save per phone per this long; a crash loop makes one repro, not dozens. */
internal const val AUTO_SAVE_GAP_MS = 30_000L

/**
 * Saves a repro on its own when an app on a mirrored phone crashes or stops responding, while Settings › Repro
 * says so (off by default). [lines] streams a phone's crash and events buffers ([crashLines] in the app).
 */
class ReproAutoSave(
    private val saves: ReproSaves,
    private val settings: StateFlow<ReproSettings>,
    private val notices: ReproNotices,
    private val lines: (String) -> Flow<String>,
    private val clock: () -> Long = System::currentTimeMillis,
    private val retryMs: Long = RETRY_MS,
    /** Runs a save and its notice, so a save that finishes as the window closes still says so (the app's scope). */
    private val saveScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) {
    // Per phone: when its last auto-save started (a save in flight counts).
    private val last = ConcurrentHashMap<String, Long>()

    /** Watches [serial] for crashes until [scope] ends (the mirror window closes); only while the setting is on. */
    fun watch(serial: String, scope: CoroutineScope): Job = scope.launch {
        settings.map { it.autoSaveOnCrash }.distinctUntilChanged().collectLatest { on ->
            if (!on) return@collectLatest
            // The stream ends or fails when the connection drops (a Reconnect, a replug, an adb restart) while the
            // window stays: watch again, a few seconds apart so an offline phone isn't asked in a tight loop.
            while (true) {
                crashes(lines(serial)).catch { }.collect { crash -> onCrash(serial, crash) }
                delay(retryMs)
            }
        }
    }

    private fun onCrash(serial: String, crash: CrashSeen) {
        if (!saves.isOpen(serial)) return
        val now = clock()
        val prior = last[serial]
        if (prior != null && now - prior < AUTO_SAVE_GAP_MS) return
        last[serial] = now
        // Not in the window's scope: the window closing mid-write (the crash often takes the app down with it) must
        // not drop the notice for a repro that was written.
        saveScope.launch {
            val what = if (crash.kind == CrashKind.Anr) "stopped responding" else "crashed"
            val saved = try {
                saves.save(serial, "Saved on its own: ${crash.pkg} $what", include = null)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            saved?.let { notices.saved(it.file, crash.pkg) }
        }
    }
}
