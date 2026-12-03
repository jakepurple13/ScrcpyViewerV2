package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.database.SuStyle
import com.programmersbox.scrcpyviewer.ui.mirror.database.DatabaseController
import java.util.concurrent.ConcurrentHashMap

/**
 * The mirror windows' Database tabs by serial. Agents run `su` on a phone only after the user granted root in its tab:
 * then `su` won't show the root manager's prompt again.
 */
class DatabaseRootRegistry {
    private val controllers = ConcurrentHashMap<String, DatabaseController>()

    fun register(serial: String, c: DatabaseController) {
        controllers[serial] = c
    }

    /** Drops [c] only while it is still the one registered, so a newer window of the same phone stays. */
    fun unregister(serial: String, c: DatabaseController) {
        controllers.remove(serial, c)
    }

    /** How `su` takes a command on [serial] when its Database tab holds granted root; else null. */
    fun granted(serial: String): SuStyle? = controllers[serial]?.grantedSu
}
