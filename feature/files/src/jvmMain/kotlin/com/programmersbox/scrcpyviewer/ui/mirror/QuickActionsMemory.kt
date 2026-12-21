package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.programmersbox.scrcpyviewer.ui.mirror.files.FilesLocation

/**
 * What the quick actions sheet remembers for the life of the app (not persisted), shared by every mirror window:
 * custom toggles without a read command (per device, per action), the last variable values (per device, action and
 * variable), the Files tab's folder (per device) and the last tab. Used on the UI thread.
 */
class QuickActionsMemory {
    private val toggles = HashMap<Pair<String, String>, Boolean>()
    private val values = HashMap<Triple<String, String, String>, String>()
    private val filesLocations = HashMap<String, FilesLocation>()
    var tab: SheetTab = SheetTab.Actions

    fun filesLocation(serial: String): FilesLocation? = filesLocations[serial]

    fun setFilesLocation(serial: String, location: FilesLocation) {
        filesLocations[serial] = location
    }

    fun toggle(serial: String, id: String): Boolean? = toggles[serial to id]

    fun setToggle(serial: String, id: String, on: Boolean) {
        toggles[serial to id] = on
    }

    fun value(serial: String, id: String, variable: String): String? = values[Triple(serial, id, variable)]

    fun setValues(serial: String, id: String, entered: Map<String, String>) {
        entered.forEach { (variable, value) -> values[Triple(serial, id, variable)] = value }
    }
}

/** The sheet's tabs, in the order the segmented control shows them. */
enum class SheetTab { Actions, Apps, Files, Database, Network, Logcat, Links, Macros, Shell, Inspect }
