package com.programmersbox.scrcpyviewer.ui.settings

import com.programmersbox.scrcpyviewer.actions.AiSkillInstaller
import com.programmersbox.scrcpyviewer.agent.AgentAccess
import com.programmersbox.scrcpyviewer.presets.PresetStore
import com.programmersbox.scrcpyviewer.skins.ClashChoice
import com.programmersbox.scrcpyviewer.skins.editor.SkinEditorWindows
import com.programmersbox.scrcpyviewer.skins.winamp.TestWinampSkin
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.telemetry.Telemetry
import com.programmersbox.scrcpyviewer.ui.bugreport.FakeTraceTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WinampImportTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val dir = Files.createTempDirectory("winamp-import-vm")
    private val settings = AppSettings(dir.resolve("settings.json"))
    private val repo = testSkins(scope, dir.resolve("skins"))
    private val editors = SkinEditorWindows()

    private fun vm() = SettingsViewModel(
        settings, PresetStore(dir.resolve("presets.json"), scope),
        object : SettingsAdb {
            override fun bundledAdb(): Path = dir.resolve("adb")
            override suspend fun version(path: Path): String? = null
            override fun restartTracker() = Unit
        },
        AiSkillInstaller(dir.resolve("home"), dir.resolve("inbox"), dir.resolve("actions.json")),
        Telemetry.Noop, AgentAccess.None, FakeTraceTool(), repo, NoSettingsDialogs, editors, scope,
    ).also {
        repo.rescan()
        waitFor { it.state.value.skins.isNotEmpty() && it.state.value.aiSkill.isNotEmpty() }
    }

    private fun waitFor(what: () -> Boolean) = runBlocking { withTimeout(10_000) { while (!what()) delay(10) } }

    private fun wsz(name: String = "Neon"): Path =
        Files.createDirectories(dir.resolve("in")).resolve("$name.wsz").also { it.writeBytes(TestWinampSkin.skinZip()) }

    private fun SettingsViewModel.dialog() = state.value.skinDialog

    private fun SettingsViewModel.summary(): SkinDialog.Winamp {
        waitFor { (dialog() as? SkinDialog.Winamp)?.result != null }
        return dialog() as SkinDialog.Winamp
    }

    private fun userEntries() = repo.entries.value.filter { !it.id.isBuiltin }

    @Test
    fun importShowsSummaryWithoutPicking() {
        val vm = vm()
        val before = settings.settings.value.customSkin
        vm.importSkin(wsz())
        val d = vm.summary()
        assertEquals("Neon.wsz", d.fileName)
        assertTrue(d.result!!.rows.isNotEmpty())
        assertEquals(before, settings.settings.value.customSkin)
    }

    @Test
    fun useItPicks() {
        val vm = vm()
        vm.importSkin(wsz())
        val id = vm.summary().result!!.id
        vm.useImportedSkin()
        waitFor { settings.settings.value.customSkin == id.value }
        assertNull(vm.dialog())
    }

    @Test
    fun openInEditorDoesNotPick() {
        val vm = vm()
        val before = settings.settings.value.customSkin
        vm.importSkin(wsz())
        val id = vm.summary().result!!.id
        vm.openImportedSkin()
        assertEquals(listOf(id), editors.open.value.map { it.id })
        assertEquals(before, settings.settings.value.customSkin)
        assertNull(vm.dialog())
    }

    @Test
    fun closeKeepsSkin() {
        val vm = vm()
        val before = settings.settings.value.customSkin
        vm.importSkin(wsz())
        val id = vm.summary().result!!.id
        vm.closeImport()
        assertNull(vm.dialog())
        assertTrue(repo.entries.value.any { it.id == id })
        assertEquals(before, settings.settings.value.customSkin)
    }

    @Test
    fun clashThenSummary() {
        val vm = vm()
        vm.importSkin(wsz())
        vm.summary()
        vm.closeImport()
        vm.importSkin(wsz())
        waitFor { vm.dialog() is SkinDialog.Clash }
        vm.resolveClash(ClashChoice.KeepBoth)
        assertNotNull(vm.summary().result)
        assertEquals(2, userEntries().size)
    }

    @Test
    fun jsonImportUnchanged() {
        val vm = vm()
        val json = Files.createDirectories(dir.resolve("in")).resolve("Plain.json").also { it.writeText("""{"format":1,"name":"Plain"}""") }
        vm.importSkin(json)
        waitFor { userEntries().isNotEmpty() && settings.settings.value.customSkin == userEntries().single().id.value }
        assertEquals(userEntries().single().id.value, settings.settings.value.customSkin)
        assertNull(vm.dialog())
    }

    /** Holds the repository's scan lock, so an import blocks (dialog up, conversion done) until [release]. */
    private inner class Hold {
        private val release = java.util.concurrent.CountDownLatch(1)
        private val held = java.util.concurrent.CountDownLatch(1)
        private val thread = Thread {
            val lock = com.programmersbox.scrcpyviewer.skins.SkinRepository::class.java.getDeclaredField("scanLock")
                .apply { isAccessible = true }.get(repo)
            synchronized(lock) { held.countDown(); release.await() }
        }.apply { isDaemon = true; start(); held.await() }
        fun release() { release.countDown(); thread.join(10_000) }
    }

    @Test
    fun dismissWhileConvertingStaysClosed() {
        val vm = vm()
        val before = settings.settings.value.customSkin
        val hold = Hold()
        vm.importSkin(wsz())
        waitFor { vm.dialog() is SkinDialog.Winamp }
        vm.dismissSkinDialog()
        hold.release()
        waitFor { userEntries().size == 1 }
        // Give the import's result a chance to land before checking nothing reopened.
        runBlocking { repeat(20) { delay(10) } }
        assertNull(vm.dialog())
        assertEquals(before, settings.settings.value.customSkin)
    }

    @Test
    fun clashAfterDismissStillAsks() {
        val vm = vm()
        vm.importSkin(wsz())
        vm.summary()
        vm.closeImport()
        val hold = Hold()
        vm.importSkin(wsz())
        waitFor { vm.dialog() is SkinDialog.Winamp }
        vm.dismissSkinDialog()
        hold.release()
        waitFor { vm.dialog() is SkinDialog.Clash }
    }

    @Test
    fun secondImportIgnoredWhileConverting() {
        val vm = vm()
        val hold = Hold()
        vm.importSkin(wsz("One"))
        waitFor { vm.dialog() is SkinDialog.Winamp }
        vm.importSkin(wsz("Two"))
        hold.release()
        assertEquals("One.wsz", vm.summary().fileName)
        runBlocking { repeat(20) { delay(10) } }
        assertEquals(1, userEntries().size)
    }
}
