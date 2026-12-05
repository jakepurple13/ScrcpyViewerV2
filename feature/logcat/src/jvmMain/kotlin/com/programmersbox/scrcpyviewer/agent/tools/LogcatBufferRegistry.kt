package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatController
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatItem
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatRun
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext

/**
 * The mirror windows' Logcat tabs by serial: what agents read before asking the phone. [ui] is the thread the tabs'
 * state is written on.
 */
class LogcatBufferRegistry(private val ui: CoroutineContext = Dispatchers.Main) : LogcatBuffers {
    private val controllers = ConcurrentHashMap<String, LogcatController>()

    fun register(serial: String, c: LogcatController) {
        controllers[serial] = c
    }

    /** Drops [c] only while it is still the one registered, so a newer window of the same phone stays. */
    fun unregister(serial: String, c: LogcatController) {
        controllers.remove(serial, c)
    }

    /** Lines only while the tab is streaming: a paused or left tab keeps frozen lines, so the phone is read instead. */
    override fun lines(serial: String): List<LogcatItem.Line>? =
        controllers[serial]?.takeIf { it.run == LogcatRun.Running }
            ?.items?.filterIsInstance<LogcatItem.Line>()?.takeIf { it.isNotEmpty() }

    /**
     * Empties the tab on the UI thread, only while it is streaming (the tab [lines] reads). Called once the phone's
     * buffer is empty too, so the tab says so.
     */
    override suspend fun clear(serial: String): Boolean {
        val c = controllers[serial] ?: return false
        return withContext(ui) {
            if (c.run != LogcatRun.Running) return@withContext false
            c.clear(deviceCleared = true)
            true
        }
    }
}

/** The lines of a phone's open mirror logcat; null when it has no mirror logcat with lines. */
fun interface LogcatBuffers {
    fun lines(serial: String): List<LogcatItem.Line>?

    /** Empties the phone's mirror Logcat tab while it is running; true when it did. */
    suspend fun clear(serial: String): Boolean = false
}
