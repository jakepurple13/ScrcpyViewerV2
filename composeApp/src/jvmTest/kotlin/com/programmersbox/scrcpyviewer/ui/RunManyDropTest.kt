package com.programmersbox.scrcpyviewer.ui

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTransferAction
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.ui.bugreport.ReportZipDropTarget
import com.programmersbox.scrcpyviewer.ui.devices.linkDevices
import com.programmersbox.scrcpyviewer.ui.navigation.RunMode
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Where a file dropped on Devices or Run on many goes, without the overlay's layout. */
@OptIn(ExperimentalComposeUiApi::class)
class RunManyDropTest {
    private val phones = linkDevices(listOf(Device("R1", DeviceState.Device, "device", null, null, null, false)))
    private val apk = Paths.get("/tmp/app-debug.apk").toAbsolutePath()
    private val drops = mutableListOf<Triple<DropZone, RunMode, Path>>()
    private var ticked = 0
    private val drop = RunManyDrop(active = { true }, selected = { ticked }, phones = { phones }) { z, m, f -> drops += Triple(z, m, f) }

    private fun at(x: Float) = DragAndDropEvent(DragAndDropTransferAction.Copy, null, Offset(x, 10f))

    private fun files(vararg paths: Path): DragData = object : DragData.FilesList {
        override fun readFiles() = paths.map { it.toUri().toString() }
    }

    @Test
    fun filesKnownOnlyAtTheDropStillOpenRunOnMany() {
        // The platform tells the files only at the drop: the drag shows the report overlay, no zones are laid out.
        var dropped = false
        val target = ReportZipDropTarget({}, {}, drop) { if (dropped) files(apk) else null }
        target.onEntered(at(50f))
        assertNull(drop.hint, "the Run on many overlay never showed")
        dropped = true
        assertTrue(target.onDrop(at(50f)), "the drop is taken")
        assertEquals(listOf(Triple(DropZone.All, RunMode.Install, apk)), drops, "all connected, as nothing is ticked")

        // With phones ticked in Devices, the same drop goes to them.
        ticked = 1
        dropped = false
        target.onEntered(at(50f))
        dropped = true
        assertTrue(target.onDrop(at(50f)))
        assertEquals(DropZone.Selected, drops.last().first)
    }

    @Test
    fun zonesAreForgottenWhenTheOverlayHides() {
        assertTrue(drop.track(listOf(apk), Offset(50f, 10f)))
        drop.placeZone(DropZone.All, Rect(0f, 0f, 100f, 100f))
        drop.placeZone(DropZone.Selected, Rect(200f, 0f, 300f, 100f))
        drop.track(listOf(apk), Offset(50f, 10f))
        assertEquals(DropZone.All, drop.hint?.hover, "the zone under the pointer")
        drop.clear()
        assertTrue(drop.zones.isEmpty(), "cleared with the overlay")
        // A late layout pass of the hiding overlay doesn't bring them back.
        drop.placeZone(DropZone.All, Rect(0f, 0f, 100f, 100f))
        assertTrue(drop.zones.isEmpty())
    }

    @Test
    fun aDropOutsideTheShownZonesDoesNothing() {
        drop.track(listOf(apk), Offset(50f, 10f))
        drop.placeZone(DropZone.All, Rect(0f, 0f, 100f, 100f))
        assertFalse(drop.drop(listOf(apk), Offset(500f, 500f)))
        assertTrue(drops.isEmpty())
        assertTrue(drop.zones.isEmpty())
    }
}
