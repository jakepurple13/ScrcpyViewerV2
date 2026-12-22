package com.programmersbox.scrcpyviewer.repro.auto

import com.programmersbox.scrcpyviewer.repro.ReproKeepers
import com.programmersbox.scrcpyviewer.repro.ReproPart
import com.programmersbox.scrcpyviewer.repro.ui.ReproSaveState
import com.programmersbox.scrcpyviewer.state.ReproSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReproSavesTest {
    private val settings = MutableStateFlow(ReproSettings(hideTypedText = false, bugReport = true))
    private val keepers = ReproKeepers(settings, CoroutineScope(Dispatchers.Unconfined))
    private val requests = mutableListOf<ReproRequest>()
    private val saves = ReproSaves(keepers, settings, captures = null) { r ->
        requests += r
        SavedRepro(Path.of("/r/a.vwrrepro"), r.ticked, emptyMap(), 10)
    }

    @Test
    fun typedTextHiddenForAgents() = runBlocking {
        keepers.open("S", { "Pixel 8" }) { null }
        saves.save("S", null, null, hideTypedText = true)
        assertTrue(requests.single().settings.hideTypedText)
    }

    @Test
    fun theDefaultIsTheSheetsTicksWithoutTheBugReport() = runBlocking {
        val keeper = keepers.open("S", { "Pixel 8" }) { null }
        saves.save("S", "n", null)
        val sheet = ReproSaveState(keeper.snapshot(), settings.value, networkCapturing = false).ticked()
        assertTrue(ReproPart.BugReport in sheet)
        assertEquals(sheet - ReproPart.BugReport, requests.single().ticked)
    }

    @Test
    fun includeIsLimitedToWhatIsOnAndNeverABugReport() = runBlocking {
        settings.value = settings.value.copy(layout = false)
        keepers.open("S", { "Pixel 8" }) { null }
        saves.save("S", null, setOf(ReproPart.Logcat, ReproPart.Layout, ReproPart.BugReport))
        assertEquals(setOf(ReproPart.Logcat), requests.single().ticked)
    }

    @Test
    fun noWindowGivesNull() = runBlocking {
        assertFalse(saves.isOpen("S"))
        assertNull(saves.save("S", null, null))
    }
}
