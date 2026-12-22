package com.programmersbox.scrcpyviewer.repro.library

import com.programmersbox.scrcpyviewer.repro.open.ReproWindows
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.nio.file.Path

/**
 * Opens a repro picked (⋮ › Open repro…, the Repros tab's Open…) or dropped on the main window: one from elsewhere is
 * copied into the Repros folder first (the user's choice: "Copy in"), so it stays listed; then the list is read again
 * and the repro's window opens. [notify] says when a copy was made, or failed (the original opens then).
 */
class ReproOpener(
    private val library: ReproLibrary,
    private val windows: ReproWindows,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val import: (Path, Path) -> ImportedRepro = ::importRepro,
    private val notify: (String) -> Unit,
) {
    /** Returns at once (a drop calls it on the UI thread): a large repro copies on [io], then its window opens. */
    fun open(file: Path) {
        scope.launch(io) {
            val target = try {
                import(file, library.dir).also { if (it.copied) notify("Copied to Downloads › Scrcpy Vwr") }.file
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                notify("Couldn't copy it to Downloads › Scrcpy Vwr")
                file
            }
            library.refresh()
            windows.open(target)
        }
    }
}
