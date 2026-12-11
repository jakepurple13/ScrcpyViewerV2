package com.programmersbox.scrcpyviewer.ui

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTransferAction
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.geometry.Offset
import com.programmersbox.scrcpyviewer.ui.bugreport.ReportZipDropTarget
import com.programmersbox.scrcpyviewer.ui.navigation.RunMode
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Where a file dropped on the Many screen goes, without the overlay's layout. */
@OptIn(ExperimentalComposeUiApi::class)
class RunManyDropTest {
    private val apk = Paths.get("/tmp/app-debug.apk").toAbsolutePath()
    private val drops = mutableListOf<Pair<RunMode, Path>>()
    private var active = true
    private var picked = 3
    private val drop = RunManyDrop(active = { active }, picked = { picked }) { m, f -> drops += m to f }

    private fun at(x: Float) = DragAndDropEvent(DragAndDropTransferAction.Copy, null, Offset(x, 10f))

    private fun files(vararg paths: Path): DragData = object : DragData.FilesList {
        override fun readFiles() = paths.map { it.toUri().toString() }
    }

    @Test
    fun filesKnownOnlyAtTheDropStillFillTheCommand() {
        // The platform tells the files only at the drop: the drag shows the report overlay, no Many overlay.
        var dropped = false
        val target = ReportZipDropTarget({}, {}, drop) { if (dropped) files(apk) else null }
        target.onEntered(at(50f))
        assertNull(drop.hint, "the Many overlay never showed")
        dropped = true
        assertTrue(target.onDrop(at(50f)), "the drop is taken")
        assertEquals(listOf(RunMode.Install to apk), drops)
    }

    @Test
    fun theOverlayCountsThePickedPhones() {
        assertTrue(drop.track(listOf(apk), Offset(50f, 10f)))
        assertEquals(RunManyDropHint(apk, RunMode.Install, 3), drop.hint)
        assertEquals("Drop to install on 3 phones", dropTitle(RunMode.Install, 3))
        assertEquals("Drop to push to 1 phone", dropTitle(RunMode.Push, 1))
        assertEquals("Drop to install", dropTitle(RunMode.Install, 0))
        assertEquals("Drop to push", dropTitle(RunMode.Push, 0))
        drop.clear()
        assertNull(drop.hint)
    }

    @Test
    fun otherFilesPush() {
        val txt = Paths.get("/tmp/notes.txt").toAbsolutePath()
        assertTrue(drop.drop(listOf(txt), null))
        assertEquals(listOf(RunMode.Push to txt), drops)
    }

    @Test
    fun nothingHappensOffTheManyScreen() {
        active = false
        assertFalse(drop.track(listOf(apk), Offset(50f, 10f)))
        assertNull(drop.hint)
        assertFalse(drop.drop(listOf(apk), Offset(50f, 10f)))
        assertTrue(drops.isEmpty())
    }
}
