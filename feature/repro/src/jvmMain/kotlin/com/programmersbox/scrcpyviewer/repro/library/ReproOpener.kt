package com.programmersbox.scrcpyviewer.repro.library

import com.programmersbox.scrcpyviewer.repro.open.ReproWindows
import java.nio.file.Path

/**
 * Opens a repro picked (⋮ › Open repro…, the Repros tab's Open…) or dropped on the main window: one from elsewhere is
 * copied into the Repros folder first (the user's choice: "Copy in"), so it stays listed; then the list is read again
 * and the repro's window opens. [notify] says when a copy was made, or failed (the original opens then).
 */
class ReproOpener(
    private val library: ReproLibrary,
    private val windows: ReproWindows,
    private val notify: (String) -> Unit,
) {
    fun open(file: Path) {
        val target = try {
            importRepro(file, library.dir).also { if (it.copied) notify("Copied to Downloads › Scrcpy Vwr") }.file
        } catch (_: Exception) {
            notify("Couldn't copy it to Downloads › Scrcpy Vwr")
            file
        }
        library.refresh()
        windows.open(target)
    }
}
