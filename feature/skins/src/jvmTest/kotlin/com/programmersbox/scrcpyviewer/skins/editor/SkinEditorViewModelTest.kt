package com.programmersbox.scrcpyviewer.skins.editor

import com.programmersbox.scrcpyviewer.skins.SkinFile
import com.programmersbox.scrcpyviewer.skins.SkinId
import com.programmersbox.scrcpyviewer.skins.SkinJson
import com.programmersbox.scrcpyviewer.skins.SkinRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SkinEditorViewModelTest {
    private val dir: Path = Files.createTempDirectory("skin-editor-vm")
    private val file: Path = dir.resolve("mine.json")
    private val original = """{"format":1,"name":"Mine"}"""

    private class Rig(val skins: SkinRepository, val vm: SkinEditorViewModel)

    private fun TestScope.rig(id: String = "mine.json", text: String? = original): Rig {
        if (text != null) Files.writeString(file, text)
        val skins = SkinRepository(dir, backgroundScope, installedFonts = { emptySet() })
        skins.rescan()
        val vm = SkinEditorViewModel(skins, com.programmersbox.scrcpyviewer.state.AppSettings(java.nio.file.Files.createTempDirectory("skin-vm-settings").resolve("settings.json")), backgroundScope)
        vm.open(SkinId(id))
        runCurrent()
        return Rig(skins, vm)
    }

    private fun Rig.state() = vm.state.value

    @Test
    fun opensWithSavedText() = runTest {
        val r = rig()
        assertEquals(original, r.state().text)
        assertFalse(r.state().dirty)
        assertNotNull(r.state().looks)
        assertEquals("Mine", r.state().name)
    }

    @Test
    fun typingBurstIsOneUndoStep() = runTest {
        val r = rig()
        r.vm.edit("""{"format":1,"name":"M"}""")
        advanceTimeBy(100)
        r.vm.edit("""{"format":1,"name":"Mi"}""")
        advanceTimeBy(100)
        r.vm.edit("""{"format":1,"name":"Min"}""")
        advanceTimeBy(301)
        assertTrue(r.state().canUndo)
        r.vm.undo()
        assertEquals(r.state().savedText, r.state().text)
        assertFalse(r.state().canUndo)
        assertTrue(r.state().canRedo)
        r.vm.redo()
        assertEquals("""{"format":1,"name":"Min"}""", r.state().text)
    }

    @Test
    fun unparsableDraftKeepsLastGood() = runTest {
        val r = rig()
        val before = r.state().looks
        r.vm.edit("{")
        advanceTimeBy(301)
        assertEquals(1, r.state().error?.line)
        assertSame(before, r.state().looks)
    }

    @Test
    fun missingParentDraftCannotSave() = runTest {
        val r = rig()
        r.vm.edit("""{"format":1,"name":"Mine","extends":"Nope"}""")
        advanceTimeBy(301)
        assertNotNull(r.state().error)
        assertNull(r.state().error?.line)
        assertFalse(r.vm.save())
        assertEquals(original, Files.readString(file))
    }

    @Test
    fun saveWritesAndClearsDirty() = runTest {
        val r = rig()
        r.vm.edit("""{"format":1,"name":"Mine","corner":4}""")
        advanceTimeBy(301)
        assertTrue(r.state().dirty)
        assertTrue(r.vm.save())
        runCurrent()
        assertEquals(r.state().text, Files.readString(file))
        assertFalse(r.state().dirty)
    }

    @Test
    fun diskChangeWithoutEditsReloads() = runTest {
        val r = rig()
        val next = """{"format":1,"name":"Mine","corner":2}"""
        Files.writeString(file, next)
        r.skins.rescan()
        runCurrent()
        assertEquals(next, r.state().text)
        assertNull(r.state().disk)
        assertFalse(r.state().dirty)
    }

    @Test
    fun diskChangeWithEditsAsks() = runTest {
        val r = rig()
        val mine = """{"format":1,"name":"Mine","corner":9}"""
        val theirs = """{"format":1,"name":"Mine","corner":2}"""
        r.vm.edit(mine)
        advanceTimeBy(301)
        Files.writeString(file, theirs)
        r.skins.rescan()
        runCurrent()
        assertEquals(DiskNotice.Changed, r.state().disk)
        assertEquals(mine, r.state().text)
        r.vm.keepMine()
        assertNull(r.state().disk)
        assertEquals(mine, r.state().text)
        assertTrue(r.state().dirty)

        // A second change, this time taking the disk's version.
        val third = """{"format":1,"name":"Mine","corner":3}"""
        Files.writeString(file, third)
        r.skins.rescan()
        runCurrent()
        assertEquals(DiskNotice.Changed, r.state().disk)
        r.vm.reloadFromDisk()
        assertEquals(third, r.state().text)
        assertFalse(r.state().dirty)
        assertNull(r.state().disk)
    }

    @Test
    fun ownSaveIsNotADiskChange() = runTest {
        val r = rig()
        r.vm.edit("""{"format":1,"name":"Mine","corner":4}""")
        advanceTimeBy(301)
        // More typing while the save's rescan is seen: the draft must survive it.
        assertTrue(r.vm.save())
        r.vm.edit("""{"format":1,"name":"Mine","corner":5}""")
        runCurrent()
        assertNull(r.state().disk)
        assertEquals("""{"format":1,"name":"Mine","corner":5}""", r.state().text)
    }

    @Test
    fun deletedFileKeepsDraftAndSaveRecreates() = runTest {
        val r = rig()
        r.vm.edit("""{"format":1,"name":"Mine","corner":4}""")
        advanceTimeBy(301)
        Files.delete(file)
        r.skins.rescan()
        runCurrent()
        assertEquals(DiskNotice.Deleted, r.state().disk)
        assertEquals("""{"format":1,"name":"Mine","corner":4}""", r.state().text)
        assertTrue(r.vm.save())
        runCurrent()
        assertTrue(Files.exists(file))
        assertEquals(r.state().text, Files.readString(file))
        assertNull(r.state().disk)
    }

    @Test
    fun sampleIsReadOnly() = runTest {
        val r = rig(id = "builtin:equalizer")
        assertTrue(r.state().readOnly)
        assertFalse(r.vm.save())
        r.vm.edit("{}")
        assertFalse(r.state().dirty)
    }

    @Test
    fun nameFollowsDraft() = runTest {
        val r = rig()
        r.vm.edit("""{"format":1,"name":"Renamed"}""")
        assertEquals("Mine", r.state().name)
        advanceTimeBy(301)
        assertEquals("Renamed", r.state().name)
    }

    @Test
    fun oneLookSkinSameInBothModes() = runTest {
        val r = rig(text = """{"format":1,"name":"One","colors":{"background":"#102030","surface":"#203040"}}""")
        val looks = assertNotNull(r.state().looks)
        assertEquals(looks.light.colors, looks.dark.colors)
        assertTrue(looks.light.oneLook)
    }

    @Test
    fun openOnCopyOfSampleStartsFresh() = runTest {
        val r = rig("builtin:equalizer")
        assertTrue(r.state().readOnly)
        r.vm.togglePreviewDark()
        val copy = assertNotNull(r.vm.duplicate())
        r.vm.open(copy)
        runCurrent()
        assertEquals(copy, r.state().id)
        assertFalse(r.state().readOnly)
        assertFalse(r.state().canUndo)
        assertFalse(r.state().canRedo)
        assertFalse(r.state().dirty)
        assertNull(r.state().disk)
        assertNotNull(r.state().looks)
        // The preview's mode is the user's, not the skin's.
        assertTrue(r.state().previewDark)
        // It edits the copy like any user skin.
        r.vm.edit(r.state().text + " ")
        assertTrue(r.state().canUndo)
    }

    @Test
    fun openAgainClearsHistoryAndPendingParse() = runTest {
        val r = rig()
        r.vm.edit("""{"format":1,"name":"Mine","corner":4}""")
        assertTrue(r.state().canUndo)
        Files.writeString(dir.resolve("other.json"), """{"format":1,"name":"Other"}""")
        r.skins.rescan()
        r.vm.open(SkinId("other.json"))
        advanceTimeBy(400)
        assertEquals("Other", r.state().name)
        assertFalse(r.state().canUndo)
        assertFalse(r.state().dirty)
    }
    @Test
    fun secondSaveWhileOneRunsIsRefused() = runTest {
        val r = rig()
        val edited = """{"format":1,"name":"Mine","corner":4}"""
        r.vm.edit(edited)
        // Hold the write on its IO thread: without this the write can finish inside runCurrent() and clear `saving`.
        val release = java.util.concurrent.CountDownLatch(1)
        r.vm.beforeWrite = { release.await(30, java.util.concurrent.TimeUnit.SECONDS) }
        val first = async { r.vm.save() }
        runCurrent()
        assertTrue(r.state().saving, "the first save is running")
        assertFalse(r.vm.save(), "a second save while one runs")
        release.countDown()
        assertTrue(first.await(), "the first save succeeds")
        assertFalse(r.state().saving, "saving clears when the first save ends")
        assertEquals(edited, Files.readString(file))
    }

    @Test
    fun skinDeletedDuringASaveIsReportedWhenItEnds() = runTest {
        val r = rig()
        r.vm.edit("""{"format":1,"name":"Mine","corner":4}""")
        // The file becomes a non-empty folder (the skin is gone and the write fails); the rescan lands mid-save.
        val release = java.util.concurrent.CountDownLatch(1)
        r.vm.beforeWrite = {
            Files.delete(file)
            Files.createDirectory(file)
            Files.writeString(file.resolve("keep"), "x")
            r.skins.rescan()
            release.await(30, java.util.concurrent.TimeUnit.SECONDS)
        }
        val first = async { r.vm.save() }
        runCurrent()
        release.countDown()
        assertFalse(first.await())
        assertEquals(DiskNotice.Deleted, r.state().disk)
    }

    @Test
    fun failedSaveNamesTheOperationAndStaysDirty() = runTest {
        val r = rig()
        r.vm.edit("""{"format":1,"name":"Mine","corner":4}""")
        // A non-empty folder where the skin file was makes the move fail on every OS (read-only flags don't on Windows).
        Files.delete(file)
        Files.createDirectory(file)
        Files.writeString(file.resolve("keep"), "x")
        assertFalse(r.vm.save())
        assertTrue(r.state().dirty)
        assertFalse(r.state().saving)
        assertTrue(r.state().failure.orEmpty().startsWith("Couldn't save: "), r.state().failure)
    }

    @Test
    fun failedExportNamesTheOperation() = runTest {
        val r = rig()
        // A path under a regular file can't be written.
        r.vm.export(file.resolve("out.json"))
        assertTrue(r.state().failure.orEmpty().startsWith("Couldn't export: "), r.state().failure)
        r.vm.clearFailure()
        assertNull(r.state().failure)
    }

    @Test
    fun previewStartsInTheUsersModeOnce() = runTest {
        val r = rig()
        assertFalse(r.state().previewDark)
        r.vm.startPreviewIn(true)
        assertTrue(r.state().previewDark)
        r.vm.togglePreviewDark()
        // A later start (the content composing again) doesn't undo the toggle.
        r.vm.startPreviewIn(true)
        assertFalse(r.state().previewDark)
    }

    @Test
    fun missingSkinTitlesWithItsId() = runTest {
        val r = rig("gone.json")
        assertEquals("gone.json", r.state().name)
        assertEquals(DiskNotice.Deleted, r.state().disk)
    }

    @Test
    fun showCodeOpensTheCodeView() = runTest {
        val r = rig()
        assertFalse(r.state().showCode)
        r.vm.showCode()
        assertTrue(r.state().showCode)
    }

    private fun f(name: String) = SkinFile(name = name)

    @Test
    fun dragIsOneUndoStep() = runTest {
        val r = rig()
        val before = r.state().text
        r.vm.editFile(f("A"), "corner")
        r.vm.editFile(f("B"), "corner")
        r.vm.editFile(f("C"), "corner")
        r.vm.endGesture()
        r.vm.undo()
        assertEquals(before, r.state().text)
        assertFalse(r.state().canUndo)
    }

    @Test
    fun nullGestureEachStep() = runTest {
        val r = rig()
        r.vm.editFile(f("A"))
        r.vm.editFile(f("B"))
        r.vm.undo()
        assertEquals(SkinJson.encode(f("A")), r.state().text)
        r.vm.undo()
        assertEquals(original, r.state().text)
    }

    @Test
    fun editFileRefusedWhileError() = runTest {
        val r = rig()
        r.vm.edit("{")
        advanceTimeBy(301)
        r.vm.editFile(f("A"))
        assertEquals("{", r.state().text)
    }

    @Test
    fun editFileRefusedReadOnly() = runTest {
        val r = rig(id = "builtin:equalizer")
        assertTrue(r.state().readOnly)
        val before = r.state().text
        r.vm.editFile(f("A"))
        assertEquals(before, r.state().text)
    }

    @Test
    fun saveWritesCanonicalWhenNoNotes() = runTest {
        val r = rig()
        r.vm.edit("""{"format":1,"name":"Mine"   }""")
        assertTrue(r.vm.save())
        assertEquals(SkinJson.encode(r.state().file!!), Files.readString(file))
        assertEquals(r.state().text, Files.readString(file))
        assertFalse(r.state().dirty)
    }

    @Test
    fun saveKeepsTextWhenNotes() = runTest {
        val r = rig()
        val text = """{"format":1,"name":"Mine","zzz":1}"""
        r.vm.edit(text)
        assertTrue(r.vm.save())
        assertTrue(r.state().notes.isNotEmpty())
        assertEquals(text, Files.readString(file))
    }

    @Test
    fun editFileUpdatesLooksImmediately() = runTest {
        val r = rig()
        r.vm.editFile(f("Renamed"))
        assertEquals("Renamed", r.state().name)
        assertEquals("Renamed", r.state().file?.name)
        assertNotNull(r.state().looks)
    }

    @Test
    fun editFileDuringTypingPauseKeepsTypedText() = runTest {
        val r = rig()
        val typed = """{"format":1,"name":"Typed"}"""
        r.vm.edit(typed)
        r.vm.editFile(f("Stale"))
        assertEquals(typed, r.state().text)
        assertEquals("Typed", r.state().file?.name)
        assertNull(r.state().error)
        val broken = "{"
        r.vm.edit(broken)
        r.vm.editFile(f("Stale"))
        assertEquals(broken, r.state().text)
        assertNotNull(r.state().error)
    }

    @Test
    fun failedSaveKeepsDraftDirtyAndConsistent() = runTest {
        val r = rig()
        r.vm.edit("""{"format":1,   "name":"Mine"}""")
        Files.delete(file)
        Files.createDirectory(file)
        Files.writeString(file.resolve("x"), "x")
        assertFalse(r.vm.save())
        assertNotNull(r.state().failure)
        assertTrue(r.state().dirty)
        assertEquals(original, r.state().savedText)
        assertEquals(SkinJson.encode(r.state().file!!), r.state().text)
        assertFalse(r.state().saving)
    }

    @Test
    fun canonicalEqualSaveAddsNoUndoStep() = runTest {
        val canonical = SkinJson.encode(f("Mine"))
        val r = rig(text = canonical)
        assertTrue(r.vm.save())
        assertEquals(canonical, r.state().text)
        assertFalse(r.state().canUndo)
    }

    @Test
    fun narrowCodeAndWideCodeAreSeparateStates() = runTest {
        val r = rig()
        assertEquals(InspectOrCode.Inspect, r.state().inspectOrCode)
        assertFalse(r.state().showCode)
        // Choosing Code also shows the code view; choosing Inspect leaves it shown.
        r.vm.setInspectOrCode(InspectOrCode.Code)
        assertTrue(r.state().showCode)
        r.vm.setInspectOrCode(InspectOrCode.Inspect)
        assertTrue(r.state().showCode)
        assertEquals(InspectOrCode.Inspect, r.state().inspectOrCode)
        // Hiding the wide code view leaves the narrow choice alone.
        r.vm.toggleCode()
        assertFalse(r.state().showCode)
        r.vm.setInspectOrCode(InspectOrCode.Code)
        r.vm.toggleCode()
        assertEquals(InspectOrCode.Code, r.state().inspectOrCode)
        // Opening another skin keeps both.
        r.vm.toggleCode()
        Files.writeString(dir.resolve("other.json"), """{"format":1,"name":"Other"}""")
        r.skins.rescan()
        r.vm.open(SkinId("other.json"))
        advanceTimeBy(400)
        assertEquals(InspectOrCode.Code, r.state().inspectOrCode)
        assertTrue(r.state().showCode)
    }
}
