package com.programmersbox.scrcpyviewer.ui.mirror.network

import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.capture.COMPANION_PACKAGE
import com.programmersbox.scrcpyviewer.capture.InstalledPackage
import com.programmersbox.scrcpyviewer.ui.mirror.apps.PickerSection
import com.programmersbox.scrcpyviewer.ui.mirror.apps.pickerSections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The Network app picker's groups: every installed package, launchable ones labelled from the Apps tab. */
class NetworkAppPickerTest {
    private val debug = DeviceApp("com.programmersbox.mangaworld.debug", "Manga World Debug", false, "1.0", 1, debuggable = true)
    private val user = DeviceApp("com.gabb.messenger.android.parent", "Messenger", false, "2.0", 2)
    private val settings = DeviceApp("com.android.settings", "Settings", true, "14", 34)
    private val companion = DeviceApp(COMPANION_PACKAGE, "Scrcpy Vwr Companion", false, "1", 1)

    private val installed = listOf(
        InstalledPackage(debug.packageName, listOf(10330), system = false),
        InstalledPackage(user.packageName, listOf(10294), system = false),
        InstalledPackage(settings.packageName, listOf(1000), system = true),
        InstalledPackage("android", listOf(1000), system = true),
        InstalledPackage("com.google.android.gms", listOf(10233), system = true),
        InstalledPackage(COMPANION_PACKAGE, listOf(10346), system = false),
    )

    private fun List<PickerSection>.shape() = map { s -> s.group.title to s.apps.map { it.packageName } }

    @Test
    fun everyInstalledPackageIsListedInFourGroupsInOrder() {
        val sections = pickerSections(listOf(debug, user, settings, companion), installed, "")
        assertEquals(
            listOf(
                "Debug builds" to listOf(debug.packageName),
                "Apps" to listOf(user.packageName),
                "System apps" to listOf(settings.packageName),
                "Background and system services" to listOf("android", "com.google.android.gms"),
            ),
            sections.shape(),
        )
    }

    @Test
    fun launchableAppsKeepTheirLabelsAndUnknownOnesShowThePackageName() {
        val sections = pickerSections(listOf(debug, user, settings), installed, "")
        val all = sections.flatMap { it.apps }.associateBy { it.packageName }
        assertEquals(user, all[user.packageName])
        assertEquals("com.google.android.gms", all.getValue("com.google.android.gms").label)
        assertTrue(all.getValue("com.google.android.gms").system)
    }

    @Test
    fun theCompanionIsNeverListed() {
        val sections = pickerSections(listOf(companion, user), installed, "")
        assertTrue(sections.flatMap { it.apps }.none { it.packageName == COMPANION_PACKAGE })
        assertTrue(pickerSections(listOf(companion), null, "").isEmpty())
    }

    @Test
    fun searchFiltersEveryGroupByLabelOrPackage() {
        val launchable = listOf(debug, user, settings)
        assertEquals(listOf("Apps" to listOf(user.packageName)), pickerSections(launchable, installed, "messeng").shape())
        assertEquals(
            listOf("Background and system services" to listOf("com.google.android.gms")),
            pickerSections(launchable, installed, " GMS ").shape(),
        )
        assertTrue(pickerSections(launchable, installed, "nothing like it").isEmpty())
    }

    @Test
    fun withoutTheInstalledListOnlyTheAppsTabListShows() {
        assertEquals(
            listOf("Debug builds" to listOf(debug.packageName), "Apps" to listOf(user.packageName), "System apps" to listOf(settings.packageName)),
            pickerSections(listOf(debug, user, settings), null, "").shape(),
        )
    }

    @Test
    fun beforeTheAppsTabListsThemPackagesGroupBySystemFlag() {
        assertEquals(
            listOf(
                "Apps" to listOf(user.packageName, debug.packageName),
                "System apps" to listOf("android", settings.packageName, "com.google.android.gms"),
            ),
            pickerSections(null, installed, "").shape(),
        )
    }
}
