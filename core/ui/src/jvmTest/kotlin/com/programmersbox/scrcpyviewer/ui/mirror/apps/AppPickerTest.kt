package com.programmersbox.scrcpyviewer.ui.mirror.apps

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.capture.COMPANION_PACKAGE
import com.programmersbox.scrcpyviewer.capture.InstalledPackage
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.settings.click
import com.programmersbox.scrcpyviewer.ui.settings.helpScene
import com.programmersbox.scrcpyviewer.ui.settings.node
import com.programmersbox.scrcpyviewer.ui.settings.nodeContaining
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The shared app picker: its groups, search, disabled rows with a reason, the note, and its search motion. */
class AppPickerTest {
    private val notes = DeviceApp("com.example.notes", "Notes", false, "1", 1, debuggable = true)
    private val maps = DeviceApp("com.example.maps", "Maps", false, "1", 1)
    private val chrome = DeviceApp("com.android.chrome", "Chrome", true, "1", 1)
    private val launchable = listOf(notes, maps, chrome)

    /** The Galaxy A15's com.gabb.services: a debug build with no launcher activity, so the Apps tab never lists it. */
    private val installed = listOf(
        InstalledPackage(notes.packageName, listOf(10_001), system = false, debuggable = true),
        InstalledPackage(maps.packageName, listOf(10_003), system = false),
        InstalledPackage(chrome.packageName, listOf(10_002), system = true),
        InstalledPackage("com.gabb.services", listOf(10_301), system = false, debuggable = true),
        InstalledPackage("com.google.android.gms", listOf(10_233), system = true),
        InstalledPackage(COMPANION_PACKAGE, listOf(10_346), system = false),
    )

    @Test
    fun aNonLaunchableDebugBuildIsListedUnderDebugBuilds() {
        val sections = pickerSections(launchable, installed, "")
        val debug = sections.first { it.group == PickerGroup.Debug }.apps
        assertEquals(listOf("com.gabb.services", notes.packageName), debug.map { it.packageName })
        assertTrue(debug.first().debuggable, "the entry built from the package keeps its debug flag, so run-as opens it")
        assertEquals(listOf("com.google.android.gms"), sections.first { it.group == PickerGroup.Background }.apps.map { it.packageName })
    }

    @Test
    fun theInstalledListsDebugFlagMarksALaunchableAppTheAppsTabMissed() {
        val sections = pickerSections(listOf(maps.copy(packageName = "com.gabb.services", label = "Services")), installed, "")
        assertEquals("Services", sections.first { it.group == PickerGroup.Debug }.apps.single { it.packageName == "com.gabb.services" }.label)
    }

    private fun scene(
        query: MutableState<String>,
        motion: Boolean = false,
        selected: DeviceApp? = null,
        reason: (DeviceApp) -> String? = { null },
        note: MutableState<String?> = mutableStateOf(null),
        picked: MutableList<DeviceApp> = mutableListOf(),
    ): SceneDriver = helpScene(700, 700) {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(700, 700)
        }
        CompositionLocalProvider(LocalReduceMotion provides !motion, LocalWindowInfo provides info) {
            Column {
                Box {
                    AppPicker(
                        selected = selected, launchable = launchable, installed = installed, loading = false, motion = motion,
                        onOpen = {}, onPick = { picked += it }, query = query, disabledReason = reason,
                        badge = { if (it.debuggable) Text("DEBUG") },
                    )
                }
                PickerNote(note.value, motion)
            }
        }
    }.also { it.frames(30) }

    private fun SceneDriver.open() {
        click("Pick an app")
        frames(40)
    }

    @Test
    fun opensWithFourGroupsAndSearchesAcrossThem() = onEdt {
        val query = mutableStateOf("")
        val d = scene(query)
        d.open()
        for (h in listOf("DEBUG BUILDS", "APPS", "SYSTEM APPS", "BACKGROUND AND SYSTEM SERVICES")) assertNotNull(d.node(h), h)
        assertNull(d.nodeContaining(COMPANION_PACKAGE), "the companion is never listed")
        query.value = "gms"
        d.frames(40)
        assertNotNull(d.node("com.google.android.gms"))
        assertNull(d.node("DEBUG BUILDS"), "a group with no match leaves")
        d.scene.close()
    }

    @Test
    fun aDisabledRowSaysWhyAndCannotBePicked() = onEdt {
        val query = mutableStateOf("")
        val picked = mutableListOf<DeviceApp>()
        val why = "Release build. Android only shares app data for debug builds or on a rooted phone."
        val d = scene(query, reason = { if (it.debuggable) null else why }, picked = picked)
        d.open()
        val chromeRow = assertNotNull(d.node("Chrome"))
        assertTrue(chromeRow.config.contains(SemanticsProperties.Disabled), "a release build is disabled")
        assertEquals(why, chromeRow.config.getOrNull(SemanticsProperties.StateDescription))
        d.click("Chrome")
        assertTrue(picked.isEmpty(), "a disabled row picks nothing")
        // Hovering it shows the reason (TooltipArea waits in real time).
        val at = chromeRow.boundsInRoot.center
        d.scene.sendPointerEvent(PointerEventType.Move, at, type = PointerType.Mouse)
        d.frames(2)
        d.scene.sendPointerEvent(PointerEventType.Move, at.copy(x = at.x + 1f), type = PointerType.Mouse)
        val until = System.currentTimeMillis() + 10_000
        while (d.node(why) == null && System.currentTimeMillis() < until) {
            Thread.sleep(50)
            d.frames(1)
        }
        assertNotNull(d.node(why), "the tooltip shows the reason")
        val notesRow = assertNotNull(d.node("Notes"))
        assertFalse(notesRow.config.contains(SemanticsProperties.Disabled))
        assertNotNull(d.node("DEBUG"), "the badge slot shows")
        d.click("com.gabb.services")
        assertEquals(listOf("com.gabb.services"), picked.map { it.packageName }, "a package the Apps tab doesn't list can be picked")
        d.scene.close()
    }

    @Test
    fun theNoteFoldsInUnderThePicker() = onEdt {
        val note = mutableStateOf<String?>(null)
        val d = scene(mutableStateOf(""), note = note, motion = true)
        assertNull(d.nodeContaining("Shares"))
        note.value = "Shares its network ID with 2 other apps; their traffic shows too."
        Snapshot.sendApplyNotifications()
        d.frames(60)
        assertNotNull(d.node("Shares its network ID with 2 other apps; their traffic shows too."))
        note.value = null
        Snapshot.sendApplyNotifications()
        d.frames(60)
        assertNull(d.nodeContaining("Shares"))
        d.scene.close()
    }

    @Test
    fun searchGlidesStayingRowsWithMotionAndSnapsWithout() {
        for (motion in listOf(true, false)) onEdt {
            val query = mutableStateOf("")
            val d = scene(query, motion = motion)
            d.open()
            val before = assertNotNull(d.node("Chrome")).positionInRoot.y
            query.value = "chrome"
            Snapshot.sendApplyNotifications()
            d.frames(3)
            val mid = assertNotNull(d.node("Chrome")).positionInRoot.y
            d.frames(60)
            val settled = assertNotNull(d.node("Chrome")).positionInRoot.y
            assertTrue(settled < before, "Chrome moves up once the groups above it leave: $before then $settled")
            if (motion) {
                assertTrue(mid < before && mid > settled, "strictly between old and new: $before, $mid, $settled")
            } else {
                assertEquals(settled, mid, "without motion it snaps")
            }
            d.scene.close()
        }
    }

    @Test
    fun installedAppsLoadsOnceAtATimeAndTellsItsListeners() = runBlocking {
        var fetches = 0
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val apps = InstalledApps({ fetches++; gate.await(); installed }, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined)
        val heard = mutableListOf<Int>()
        apps.onLoaded { heard += it.size }
        apps.load()
        assertTrue(apps.loading)
        apps.load()
        assertEquals(1, fetches)
        gate.complete(Unit)
        assertFalse(apps.loading)
        assertEquals(installed, apps.list)
        assertEquals(listOf(installed.size), heard)
    }
}
