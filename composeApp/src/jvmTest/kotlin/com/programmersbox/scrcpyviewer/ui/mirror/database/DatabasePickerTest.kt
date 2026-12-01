package com.programmersbox.scrcpyviewer.ui.mirror.database

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.programmersbox.scrcpyviewer.capture.COMPANION_PACKAGE
import com.programmersbox.scrcpyviewer.capture.InstalledPackage
import com.programmersbox.scrcpyviewer.database.AppDataAccess
import com.programmersbox.scrcpyviewer.database.RootState
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.mirror.apps.InstalledApps
import com.programmersbox.scrcpyviewer.ui.mirror.apps.PickerGroup
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.settings.click
import com.programmersbox.scrcpyviewer.ui.settings.node
import com.programmersbox.scrcpyviewer.ui.settings.nodeContaining
import com.programmersbox.scrcpyviewer.ui.settings.nodes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The Data tab's app picker: the shared all-apps picker, with rows the Data tab can't open shown disabled. */
class DatabasePickerTest {
    /** As the Galaxy A15 lists them: com.gabb.services is a debug build with no launcher, so the Apps tab never lists it. */
    private val installed = listOf(
        InstalledPackage(DEBUG_APP.packageName, listOf(10_001), system = false, debuggable = true),
        InstalledPackage(RELEASE_APP.packageName, listOf(10_002), system = true),
        InstalledPackage("com.gabb.services", listOf(10_301), system = false, debuggable = true),
        InstalledPackage("com.google.android.gms", listOf(10_233), system = true),
        InstalledPackage(COMPANION_PACKAGE, listOf(10_346), system = false),
    )
    private var fetches = 0

    private fun controller(root: RootState = RootState.None, probe: FakeProbe = FakeProbe(root)): DatabaseController {
        val temp = Files.createTempDirectory("dbpick")
        val device = FakeDevice(Files.createTempDirectory(temp, "fx"), "CREATE TABLE notes (id INTEGER PRIMARY KEY, title TEXT)")
        val shared = InstalledApps({ fetches++; installed }, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined)
        return DatabaseController(
            devices = device, probe = probe, apps = { listOf(DEBUG_APP, RELEASE_APP) }, tempRoot = temp.resolve("work"),
            parentScope = CoroutineScope(Dispatchers.Unconfined), notify = {}, launch = {}, io = Dispatchers.Unconfined,
            installedApps = shared,
        )
    }

    private val locked = "Release build. Android only shares app data for debug builds or on a rooted phone."

    @Test
    fun opensANonLaunchableDebugBuildThroughRunAs() {
        val c = controller()
        c.loadInstalled()
        assertEquals(1, fetches)
        val debug = c.pickerSections("").first { it.group == PickerGroup.Debug }.apps
        val services = debug.first { it.packageName == "com.gabb.services" }
        c.pick(services)
        assertEquals("com.gabb.services", c.app?.packageName)
        assertEquals(AppDataAccess.RunAs("com.gabb.services"), c.access)
        assertEquals("notes.db", c.db)
    }

    @Test
    fun releaseRowsAreDisabledWithTheReasonUntilThePhoneIsRooted() {
        val plain = controller(RootState.None)
        plain.loadInstalled()
        assertEquals(locked, plain.disabledReason(RELEASE_APP))
        assertNull(plain.disabledReason(DEBUG_APP))
        val rooted = controller(RootState.AdbRoot)
        rooted.loadInstalled()
        assertEquals(RootState.AdbRoot, rooted.root, "opening the picker detects root")
        assertNull(rooted.disabledReason(RELEASE_APP))
    }

    @Test
    fun theCompanionIsNeverListed() {
        val c = controller()
        c.loadInstalled()
        assertTrue(c.pickerSections("").flatMap { it.apps }.none { it.packageName == COMPANION_PACKAGE })
    }

    private fun SceneDriver.openPicker() {
        click("Choose an app")
        frames(40)
    }

    @Test
    fun `the picker lists every package and disables what it can't open`() = onEdt {
        val c = controller()
        val d = dataScene(c)
        d.openPicker()
        assertEquals(1, fetches, "opening the picker reads the installed packages")
        for (h in listOf("DEBUG BUILDS", "APPS", "SYSTEM APPS", "BACKGROUND AND SYSTEM SERVICES")) {
            if (h != "APPS") assertNotNull(d.node(h), h)
        }
        val chrome = assertNotNull(d.node("Chrome"))
        assertTrue(chrome.config.contains(SemanticsProperties.Disabled))
        assertEquals(locked, chrome.config.getOrNull(SemanticsProperties.StateDescription))
        assertTrue(d.nodes().count { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "DEBUG" } == true } >= 2)
        assertNull(d.nodeContaining(COMPANION_PACKAGE))
        d.click("com.gabb.services")
        d.frames(30)
        assertEquals("com.gabb.services", c.app?.packageName)
        assertEquals(AppDataAccess.RunAs("com.gabb.services"), c.access)
        d.scene.close()
    }

    @Test
    fun `release rows stay neutral until root detection answers`() = onEdt {
        // M18: while root is Unknown a release row showed locked, then flipped to ROOT once detection answered.
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val c = controller(RootState.AdbRoot, FakeProbe(RootState.AdbRoot, gate = gate))
        val d = dataScene(c)
        d.openPicker()
        assertEquals(RootState.Unknown, c.root)
        assertNull(c.disabledReason(RELEASE_APP), "no locked reason while root is unknown")
        val chrome = assertNotNull(d.node("Chrome"))
        assertFalse(chrome.config.contains(SemanticsProperties.Disabled), "not greyed while root is unknown")
        assertNull(d.node("ROOT"))
        gate.complete(Unit)
        d.frames(30)
        assertEquals(RootState.AdbRoot, c.root)
        assertNotNull(d.node("ROOT"), "the badge arrives once root is known")
        d.scene.close()
    }

    @Test
    fun `on a rooted phone release rows open and show ROOT`() = onEdt {
        val c = controller(RootState.AdbRoot)
        val d = dataScene(c)
        d.openPicker()
        val chrome = assertNotNull(d.node("Chrome"))
        assertFalse(chrome.config.contains(SemanticsProperties.Disabled))
        assertNotNull(d.node("ROOT"))
        d.click("Chrome")
        d.frames(30)
        assertEquals(AppDataAccess.AdbRoot(RELEASE_APP.packageName), c.access)
        d.scene.close()
    }

    @Test
    fun `the open picker fits the window at every width`() {
        for (w in listOf(360, 520, 700, 1000)) onEdt {
            val c = controller()
            val d = dataScene(c, width = w, height = 600)
            d.openPicker()
            val search = assertNotNull(d.node("Search apps"), "search at $w")
            assertTrue(search.boundsInRoot.left >= 0f && search.boundsInRoot.right <= w, "search inside the window at $w")
            val row = assertNotNull(d.node("com.gabb.services"), "row at $w")
            assertTrue(row.boundsInRoot.left >= 0f && row.boundsInRoot.right <= w, "row inside the window at $w: ${row.boundsInRoot}")
            assertTrue(row.boundsInRoot.bottom <= 600f)
            // A short text under 40 px is squeezed only when it wraps or ellipsizes (a DEBUG badge is just small).
            val squeezed = d.nodes().filter { n ->
                if (n.size.width !in 1..39 || n.config.getOrNull(SemanticsProperties.Text).orEmpty().none { it.text.length > 3 }) return@filter false
                val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                n.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                layouts.isEmpty() || layouts.any { l -> l.lineCount > 1 || (0 until l.lineCount).any(l::isLineEllipsized) }
            }
            assertTrue(squeezed.isEmpty(), "no text under 40 px at $w: ${squeezed.map { it.config.getOrNull(SemanticsProperties.Text) }}")
            d.scene.close()
        }
    }
}
