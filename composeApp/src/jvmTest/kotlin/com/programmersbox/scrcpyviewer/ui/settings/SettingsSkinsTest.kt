package com.programmersbox.scrcpyviewer.ui.settings

import com.programmersbox.scrcpyviewer.skins.editor.SkinEditorWindows
import com.programmersbox.scrcpyviewer.actions.AiSkillInstaller
import com.programmersbox.scrcpyviewer.agent.AgentAccess
import com.programmersbox.scrcpyviewer.presets.PresetStore
import com.programmersbox.scrcpyviewer.skins.BuiltinSkins
import com.programmersbox.scrcpyviewer.skins.ClashChoice
import com.programmersbox.scrcpyviewer.skins.SkinId
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.telemetry.Telemetry
import com.programmersbox.scrcpyviewer.ui.bugreport.FakeTraceTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.name
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SettingsSkinsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val dir = Files.createTempDirectory("settings-skins-vm")
    private val skinsDir = dir.resolve("skins")
    private val settings = AppSettings(dir.resolve("settings.json"))
    private val repo = testSkins(scope, skinsDir)
    private val editors = SkinEditorWindows()
    private var importChoice: Path? = null
    private var exportChoice: Path? = null
    private val dialogs = object : SettingsFileDialogs by NoSettingsDialogs {
        override suspend fun chooseSkinFile() = importChoice
        override suspend fun chooseSkinExport(suggestedName: String, extension: String) = exportChoice
    }

    private fun vm() = SettingsViewModel(
        settings, PresetStore(dir.resolve("presets.json"), scope),
        object : SettingsAdb {
            override fun bundledAdb(): Path = dir.resolve("adb")
            override suspend fun version(path: Path): String? = null
            override fun restartTracker() = Unit
        },
        AiSkillInstaller(dir.resolve("home"), dir.resolve("inbox"), dir.resolve("actions.json")),
        Telemetry.Noop, AgentAccess.None, FakeTraceTool(), repo, dialogs, editors, scope,
    ).also {
        repo.rescan()
        // The view model loads some state on IO threads at start; wait for it so later reads are stable.
        waitFor { it.state.value.skins.isNotEmpty() && it.state.value.aiSkill.isNotEmpty() }
    }

    private fun waitFor(what: () -> Boolean) = runBlocking {
        withTimeout(10_000) { while (!what()) delay(10) }
    }

    private fun skinFile(name: String, text: String = """{"format":1,"name":"$name"}"""): Path =
        Files.createDirectories(dir.resolve("in")).resolve("$name.json").also { it.writeText(text) }

    private fun userEntries() = repo.entries.value.filter { !it.id.isBuiltin }

    @Test
    fun pickSkinSetsCustomSkin() {
        val vm = vm()
        vm.pickSkin(BuiltinSkins.ids[1])
        assertEquals(BuiltinSkins.ids[1].value, settings.settings.value.customSkin)
    }

    @Test
    fun newSkinCreatesFileAndPicksIt() {
        val vm = vm()
        vm.newSkin("Pixel Noir", "Equalizer")
        waitFor { settings.settings.value.customSkin == "pixel-noir.json" }
        val text = skinsDir.resolve("pixel-noir.json").toFile().readText()
        assertTrue(Regex(""""extends"\s*:\s*"Equalizer"""").containsMatchIn(text), text)
    }

    private fun packageWith(name: String, skipped: List<String>): Path {
        val out = Files.createDirectories(dir.resolve("in")).resolve("$name.vwrskin")
        java.util.zip.ZipOutputStream(Files.newOutputStream(out)).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("skin.json")); z.write("""{"format":2,"name":"$name"}""".toByteArray()); z.closeEntry()
            for (f in skipped) { z.putNextEntry(java.util.zip.ZipEntry(f)); z.write(byteArrayOf(1)); z.closeEntry() }
        }
        return out
    }

    private fun collectMessages(vm: SettingsViewModel): MutableList<String> =
        mutableListOf<String>().also { got -> scope.launch { vm.messages.collect { got += it } } }

    @Test
    fun importedPackageSaysWhatItSkipped() {
        val vm = vm()
        val got = collectMessages(vm)
        vm.importSkin(packageWith("Oak", listOf("readme.txt", "notes/a.md")))
        waitFor { got.isNotEmpty() }
        assertEquals(listOf("Imported Oak; skipped: readme.txt, notes/a.md"), got)
    }

    @Test
    fun skippedListEndsWithHowManyMore() {
        val vm = vm()
        val got = collectMessages(vm)
        vm.importSkin(packageWith("Pine", listOf("a.txt", "b.txt", "c.txt", "d.txt", "e.txt")))
        waitFor { got.isNotEmpty() }
        assertEquals(listOf("Imported Pine; skipped: a.txt, b.txt, c.txt and 2 more"), got)
    }

    @Test
    fun importWithNothingSkippedSaysNothing() {
        val vm = vm()
        val got = collectMessages(vm)
        vm.importSkin(packageWith("Clean", emptyList()))
        waitFor { userEntries().isNotEmpty() }
        assertEquals(emptyList(), got)
    }

    @Test
    fun importWithSampleNameAddsSuffix() {
        val vm = vm()
        vm.importSkin(skinFile("Equalizer"))
        waitFor { userEntries().isNotEmpty() }
        assertEquals(listOf("Equalizer 2"), userEntries().map { it.name })
        assertNull(vm.state.value.skinDialog)
    }

    @Test
    fun importClashAsksThenKeepBoth() {
        val vm = vm()
        repo.create("Dusk", "Material").getOrThrow()
        val source = skinFile("Dusk")
        vm.importSkin(source)
        waitFor { vm.state.value.skinDialog is SkinDialog.Clash }
        assertEquals(1, userEntries().size)
        vm.resolveClash(ClashChoice.KeepBoth)
        waitFor { userEntries().size == 2 }
        val added = userEntries().first { it.name == "Dusk 2" }
        waitFor { settings.settings.value.customSkin == added.id.value }
        assertNull(vm.state.value.skinDialog)
    }

    @Test
    fun importInvalidIsRefused() {
        val vm = vm()
        val before = userEntries()
        vm.importSkin(skinFile("broken", "{"))
        waitFor { vm.state.value.skinDialog is SkinDialog.Refused }
        val refused = vm.state.value.skinDialog as SkinDialog.Refused
        assertEquals("broken.json", refused.fileName)
        assertTrue(refused.error != null)
        assertEquals(before, userEntries())
        assertTrue(!skinsDir.exists() || Files.list(skinsDir).use { it.count() } == 0L)
    }

    @Test
    fun droppedNonSkinJsonIsRefused() {
        val vm = vm()
        vm.importSkin(skinFile("other", """{"a":1}"""))
        waitFor { vm.state.value.skinDialog is SkinDialog.Refused }
        assertTrue(vm.state.value.skinDialog is SkinDialog.Refused)
    }

    @Test
    fun cancelledImportChangesNothing() {
        val vm = vm()
        val before = settings.settings.value
        vm.importSkinFromDialog()
        assertEquals(emptyList(), userEntries())
        assertEquals(before, settings.settings.value)
        assertNull(vm.state.value.skinDialog)
    }

    @Test
    fun cancelledExportChangesNothing() {
        val vm = vm()
        val before = settings.settings.value
        vm.exportSkin(BuiltinSkins.first)
        assertEquals(before, settings.settings.value)
        assertNull(vm.state.value.skinDialog)
        assertTrue(Files.list(dir).use { s -> s.noneMatch { it.name.endsWith(".json") && it.name != "settings.json" } })
    }

    @Test
    fun exportWritesTheChosenFile() {
        val vm = vm()
        exportChoice = dir.resolve("out.json")
        vm.exportSkin(BuiltinSkins.first)
        waitFor { exportChoice!!.exists() }
    }

    @Test
    fun deletingPickedSkinPicksFirstSample() {
        val vm = vm()
        val id = repo.create("Gone", "Material").getOrThrow()
        vm.setStyle(com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle.Custom)
        vm.pickSkin(id)
        waitFor { vm.state.value.skins.any { it.entry.id == id } }
        vm.askDeleteSkin(id)
        val ask = vm.state.value.skinDialog as SkinDialog.ConfirmDelete
        assertEquals("gone.json", ask.fileName)
        vm.confirmDeleteSkin()
        // The pick moves before the file goes, so wait for both.
        waitFor { settings.settings.value.customSkin == BuiltinSkins.first.value && !skinsDir.resolve("gone.json").exists() }
        assertTrue(!skinsDir.resolve("gone.json").exists())
        assertEquals("Custom", settings.settings.value.themeStyle)
        assertNull(vm.state.value.skinDialog)
    }

    @Test
    fun samplesCantBeDeleted() {
        val vm = vm()
        vm.askDeleteSkin(BuiltinSkins.first)
        assertNull(vm.state.value.skinDialog)
    }

    @Test
    fun rowsCarrySwatchesAndParent() {
        val vm = vm()
        repo.create("Child", "Equalizer").getOrThrow()
        waitFor { vm.state.value.skins.any { it.entry.name == "Child" } }
        val rows = vm.state.value.skins
        assertEquals(5, rows.first { it.entry.id == BuiltinSkins.first }.swatches.size)
        assertEquals("Equalizer", rows.first { it.entry.name == "Child" }.extends)
        assertEquals(SkinId("child.json"), rows.last().entry.id)
    }

    @Test
    fun missingPickedFileShowsMissingRow() {
        val vm = vm()
        val id = repo.create("Vanish", "Material").getOrThrow()
        vm.setStyle(com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle.Custom)
        vm.pickSkin(id)
        waitFor { vm.state.value.skins.any { it.entry.id == id } }
        skinsDir.resolve("vanish.json").toFile().delete()
        repo.rescan()
        waitFor { vm.state.value.skins.any { it.entry.id == id && it.entry.error == com.programmersbox.scrcpyviewer.skins.SkinError.Missing } }
        val row = vm.state.value.skins.first { it.entry.id == id }
        assertEquals("vanish", row.entry.name)
        assertTrue(row.swatches.isEmpty())
        assertEquals(id.value, settings.settings.value.customSkin)
        assertEquals("Custom", settings.settings.value.themeStyle)
    }

    @Test
    fun deletingPickedSkinNeverShowsMissingRow() {
        val vm = vm()
        val id = repo.create("Doomed", "Material").getOrThrow()
        vm.setStyle(com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle.Custom)
        vm.pickSkin(id)
        waitFor { vm.state.value.skins.any { it.entry.id == id } }
        val seen = java.util.concurrent.CopyOnWriteArrayList<SettingsUiState>()
        val job = scope.launch { vm.state.collect { seen += it } }
        // What customSkin was at the moment the rescan dropped the file: the pick must already have moved.
        val pickWhenGone = java.util.concurrent.atomic.AtomicReference<String?>()
        val watch = scope.launch {
            repo.entries.collect { list ->
                if (list.none { it.id == id }) pickWhenGone.compareAndSet(null, settings.settings.value.customSkin)
            }
        }
        vm.askDeleteSkin(id)
        vm.confirmDeleteSkin()
        // The pick moves before the IO delete starts, so it is already set when this returns.
        assertEquals(BuiltinSkins.first.value, settings.settings.value.customSkin)
        waitFor { settings.settings.value.customSkin == BuiltinSkins.first.value && vm.state.value.skins.none { it.entry.id == id } }
        job.cancel()
        watch.cancel()
        assertEquals(BuiltinSkins.first.value, pickWhenGone.get())
        assertTrue(seen.none { st -> st.skins.any { it.entry.error == com.programmersbox.scrcpyviewer.skins.SkinError.Missing } })
        assertEquals(BuiltinSkins.first.value, settings.settings.value.customSkin)
    }

    @Test
    fun failedDeleteKeepsPick() {
        val vm = vm()
        val id = repo.create("Stuck", "Material").getOrThrow()
        vm.setStyle(com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle.Custom)
        vm.pickSkin(id)
        waitFor { vm.state.value.skins.any { it.entry.id == id } }
        vm.askDeleteSkin(id)
        // A read-only folder: the delete fails.
        skinsDir.toFile().setWritable(false)
        try {
            // Windows, or running as root, still lets files go: then there is no failure to test, so skip.
            val probe = skinsDir.resolve(".probe")
            val writable = runCatching { Files.createFile(probe) }.isSuccess
            if (writable) {
                Files.deleteIfExists(probe)
                return
            }
            vm.confirmDeleteSkin()
            waitFor { vm.state.value.skinDialog is SkinDialog.Failed }
            assertEquals(id.value, settings.settings.value.customSkin)
        } finally {
            skinsDir.toFile().setWritable(true)
        }
    }

    @Test
    fun rowsCarryLightAndDarkSwatchesAndLastGood() {
        val vm = vm()
        val row = vm.state.value.skins.first { it.entry.id == BuiltinSkins.first }
        assertEquals(5, row.darkSwatches.size)
        assertTrue(row.hasLastGood)
        // A picked file nothing has ever loaded: a Missing row with no last good look.
        val gone = skinRows(repo.entries.value, "never.json", repo::resolve).last()
        assertEquals(com.programmersbox.scrcpyviewer.skins.SkinError.Missing, gone.entry.error)
        assertEquals(false, gone.hasLastGood)
    }

    @Test
    fun pickersPassedByTheScreenAreTheOnesUsed() {
        val vm = vm()
        val picked = skinFile("viaScreen")
        val screenDialogs = object : SettingsFileDialogs by NoSettingsDialogs {
            override suspend fun chooseSkinFile() = picked
        }
        vm.importSkinFromDialog(screenDialogs)
        waitFor { userEntries().any { it.name == "viaScreen" } }
    }

    @Test
    fun newSkinOpensEditor() {
        val vm = vm()
        vm.newSkin("Mine", "Material")
        waitFor { editors.open.value.isNotEmpty() }
        assertEquals(SkinId("mine.json"), editors.open.value.single().id)
    }

    @Test
    fun duplicateToEditOpensCopy() {
        val vm = vm()
        vm.duplicateSkin(BuiltinSkins.ids[1], edit = true)
        waitFor { editors.open.value.isNotEmpty() }
        val copy = userEntries().single().id
        assertEquals(copy, editors.open.value.single().id)
    }

    @Test
    fun duplicateWithoutEditOpensNothing() {
        val vm = vm()
        vm.duplicateSkin(BuiltinSkins.ids[1])
        waitFor { userEntries().isNotEmpty() }
        assertTrue(editors.open.value.isEmpty())
    }

    @Test
    fun editSkinOpensEditor() {
        val vm = vm()
        vm.editSkin(SkinId("mine.json"))
        assertEquals(SkinId("mine.json"), editors.open.value.single().id)
    }
}
