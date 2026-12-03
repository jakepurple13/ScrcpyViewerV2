package com.programmersbox.scrcpyviewer.ui.mirror.files

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.ShellRunner
import com.programmersbox.scrcpyviewer.files.DeviceEntry
import com.programmersbox.scrcpyviewer.files.DeviceFiles
import com.programmersbox.scrcpyviewer.files.DeviceSpace
import com.programmersbox.scrcpyviewer.files.JobState
import com.programmersbox.scrcpyviewer.files.Listing
import com.programmersbox.scrcpyviewer.files.SearchHit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import com.programmersbox.scrcpyviewer.files.TransferJob
import com.programmersbox.scrcpyviewer.files.TransferKind
import com.programmersbox.scrcpyviewer.files.TransferRequest
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.ui.common.CLOSE_MILLIS
import com.programmersbox.scrcpyviewer.ui.mirror.FileTransfers
import com.programmersbox.scrcpyviewer.ui.mirror.QuickActionsMemory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun file(name: String, size: Long = 10, mtime: Long = 1000) = DeviceEntry(name, false, size, mtime)
private fun dir(name: String, mtime: Long = 1000) = DeviceEntry(name, true, 4096, mtime)

/** Scripted device: [dirs] holds each folder's listing; mutations change it so a refresh sees them. */
private class FakeFiles : DeviceFiles(ShellRunner(object : AdbClient(adbPath = { error("no adb") }) {}, "serial"), {}) {
    val dirs = mutableMapOf<String, Listing>()
    val gates = mutableMapOf<String, CompletableDeferred<Unit>>()
    val calls = mutableListOf<String>()
    var fail: String? = null

    /** When set, every mutation waits for it. */
    var mutationGate: CompletableDeferred<Unit>? = null

    /** Calls that change the device. */
    val mutations get() = calls.filter { it.split(' ').first() in setOf("mkdir", "rename", "move", "delete") }
    val lists get() = calls.filter { it.startsWith("list ") }

    private fun entries(d: String) = (dirs[d] as? Listing.Entries)?.entries.orEmpty()
    private fun put(d: String, e: List<DeviceEntry>) { dirs[d] = Listing.Entries(e) }

    override suspend fun list(dir: String): Listing {
        calls += "list $dir"
        gates[dir]?.await()
        return dirs[dir] ?: Listing.Failed("$dir: No such file or directory")
    }

    override suspend fun counts(dir: String, folders: List<String>): Map<String, Int> {
        calls += "counts $dir"
        return folders.associateWith { 3 }
    }

    override suspend fun freeSpace() = DeviceSpace(5_000, 20_000)

    /** When set, a search waits for it before finding anything. */
    var searchGate: CompletableDeferred<Unit>? = null

    /** Every listed file whose name contains [query], from the scripted folders. */
    override fun search(query: String, includeHidden: Boolean): Flow<List<SearchHit>> = flow {
        calls += "search $query $includeHidden"
        searchGate?.await()
        emit(
            dirs.flatMap { (d, l) ->
                (l as? Listing.Entries)?.entries.orEmpty()
                    .filter { it.name.contains(query, ignoreCase = true) && (includeHidden || !it.hidden) }
                    .map { SearchHit(d, it) }
            },
        )
    }

    override suspend fun mkdir(dir: String, name: String) {
        calls += "mkdir $dir $name"
        mutationGate?.await()
        fail?.let { throw IOException(it) }
        put(dir, entries(dir) + dir(name))
    }

    override suspend fun rename(dir: String, from: String, to: String) {
        calls += "rename $dir $from $to"
        fail?.let { throw IOException(it) }
        put(dir, entries(dir).map { if (it.name == from) it.copy(name = to) else it })
    }

    override suspend fun move(dir: String, names: List<String>, toDir: String, renames: Map<String, String>, replace: Set<String>) {
        calls += "move $dir $names $toDir $renames $replace"
        fail?.let { throw IOException(it) }
        val moving = entries(dir).filter { it.name in names }
        put(dir, entries(dir).filter { it.name !in names })
        val arriving = moving.map { it.copy(name = renames[it.name] ?: it.name) }
        put(toDir, entries(toDir).filter { e -> arriving.none { it.name == e.name } } + arriving)
    }

    override suspend fun delete(dir: String, names: List<String>) {
        calls += "delete $dir $names"
        mutationGate?.await()
        fail?.let { throw IOException(it) }
        put(dir, entries(dir).filter { it.name !in names })
    }
}

/** The device's line for a folder Android blocks. */
internal const val DENIED = "ls: /sdcard/Android/data: Permission denied"

class FilesBrowserTest {
    private val files = FakeFiles().apply {
        dirs["/sdcard"] = Listing.Entries(listOf(dir("Download"), dir("Documents"), dir("Android")))
        dirs["/sdcard/Download"] = Listing.Entries(
            listOf(file("notes.txt", 50), dir("Telegram"), file("app.apk", 900), file(".nomedia", 0), file("a.jpg", 20)),
        )
        dirs["/sdcard/Download/Telegram"] = Listing.Entries(listOf(file("voice.ogg")))
        dirs["/sdcard/Documents"] = Listing.Entries(emptyList())
        dirs["/sdcard/Android"] = Listing.Entries(listOf(dir("data")))
        dirs["/sdcard/Android/data"] = Listing.Blocked(DENIED)
        dirs["/"] = Listing.Entries(listOf(dir("data").copy(locked = true), dir("sdcard"), dir("system")), writable = false)
        dirs["/system"] = Listing.Entries(listOf(dir("app"), file("build.prop")), writable = false)
    }
    private val memory = QuickActionsMemory()
    private val settings = AppSettings(Files.createTempDirectory("files-browser").resolve("settings.json"))
    private val transfers = FileTransfers(queue = null, pushTarget = "/sdcard/Download/") {}
    private val snacks = mutableListOf<Snack>()
    private val requests = mutableListOf<TransferRequest>()
    private val jobs = MutableStateFlow<List<TransferJob>>(emptyList())

    private fun TestScope.browser(start: String = "/sdcard/Download", hostDirs: Set<String> = emptySet()): FilesBrowser {
        val b = FilesBrowser(
            "SER", files, transfers, memory, settings, start, backgroundScope, { snacks += it },
            enqueue = { r -> requests += r; r.indices.map { it.toLong() + 1 } },
            jobs = jobs,
            isHostDir = { it.fileName?.toString() in hostDirs },
        )
        runCurrent()
        return b
    }

    /** advanceUntilIdle ignores backgroundScope, where the browser runs: let every delay pass instead. */
    private fun TestScope.settle() {
        advanceTimeBy(5_000)
        runCurrent()
    }

    private val FilesBrowser.names get() = visible.map { it.name }

    @Test
    fun opensAtStartFoldersFirstThenCountsAndFreeSpace() = runTest {
        val b = browser()
        assertEquals("/sdcard/Download", b.path)
        assertEquals(listOf("Telegram", "a.jpg", "app.apk", "notes.txt"), b.names, "hidden files are left out")
        assertEquals(3, b.visible.first().itemCount, "counts arrive in a second step")
        assertEquals(DeviceSpace(5_000, 20_000), b.free)
        assertFalse(b.loading)
        assertFalse(b.canGoBack)
        assertTrue(b.canGoUp)
        assertEquals(FilesLocation("/sdcard/Download", emptyList()), memory.filesLocation("SER"))
    }

    @Test
    fun opensAtRememberedLocation() = runTest {
        memory.setFilesLocation("SER", FilesLocation("/sdcard/Download/Telegram", listOf("/sdcard/Download")))
        val b = browser()
        assertEquals("/sdcard/Download/Telegram", b.path)
        assertTrue(b.canGoBack)
        b.back()
        runCurrent()
        assertEquals("/sdcard/Download", b.path)
        assertEquals(FilesLocation("/sdcard/Download", emptyList()), memory.filesLocation("SER"))
    }

    @Test
    fun navigationKeepsHistoryAndDirection() = runTest {
        val b = browser()
        b.openEntry("Telegram")
        runCurrent()
        assertEquals("/sdcard/Download/Telegram", b.path)
        assertEquals(1, b.navDirection)
        assertEquals(listOf("voice.ogg"), b.names)
        assertEquals(FilesLocation("/sdcard/Download/Telegram", listOf("/sdcard/Download")), memory.filesLocation("SER"))
        b.up()
        runCurrent()
        assertEquals("/sdcard/Download", b.path)
        assertEquals(-1, b.navDirection)
        b.up()
        runCurrent()
        assertEquals("/sdcard", b.path)
        assertTrue(b.canGoUp, "internal storage goes up to the device root")
        b.up()
        runCurrent()
        assertEquals("/", b.path)
        assertFalse(b.canGoUp)
        b.up()
        assertEquals("/", b.path)
        b.back()
        runCurrent()
        assertEquals("/sdcard", b.path)
        b.back()
        runCurrent()
        assertEquals("/sdcard/Download", b.path)
        assertEquals(-1, b.navDirection)
        b.refresh()
        assertEquals(0, b.navDirection)
        b.open("/sdcard")
        assertEquals(-1, b.navDirection, "opening an ancestor (a crumb) moves back")
        b.open("/storage/emulated/0/Documents/")
        assertEquals("/sdcard/Documents", b.path)
        assertEquals(1, b.navDirection)
    }

    @Test
    fun previousRowsStayWhileLoading() = runTest {
        val b = browser()
        val gate = CompletableDeferred<Unit>().also { files.gates["/sdcard/Download/Telegram"] = it }
        b.open("/sdcard/Download/Telegram")
        runCurrent()
        assertTrue(b.loading)
        assertEquals(listOf("Telegram", "a.jpg", "app.apk", "notes.txt"), b.names)
        gate.complete(Unit)
        runCurrent()
        assertFalse(b.loading)
        assertEquals(listOf("voice.ogg"), b.names)
    }

    @Test
    fun rowsOfTheFolderBeforeTakeNoActionWhileTheNewOneLoads() = runTest {
        val b = browser()
        b.click("notes.txt")
        val gate = CompletableDeferred<Unit>().also { files.gates["/sdcard/Download/Telegram"] = it }
        b.open("/sdcard/Download/Telegram")
        runCurrent()
        assertEquals(emptySet(), b.selection.names, "navigating clears the selection")
        assertTrue("notes.txt" in b.names, "the rows before still show while Telegram loads")
        // A click on a stale row, then Delete: no dialog, nothing removed from Telegram.
        b.click("notes.txt")
        b.toggle("a.jpg")
        b.shiftClick("app.apk")
        b.selectAll()
        b.moveSelection(1, extend = false)
        assertEquals(emptySet(), b.selection.names)
        b.askDelete()
        assertNull(b.dialog)
        b.confirmDelete()
        b.startRename("notes.txt")
        assertNull(b.renaming)
        b.move(listOf("notes.txt"), "/sdcard/Documents")
        b.pull(listOf("notes.txt"), Paths.get("/host"))
        b.openEntry("notes.txt")
        settle()
        assertTrue(files.mutations.isEmpty(), files.mutations.toString())
        assertTrue(requests.isEmpty(), requests.toString())
        gate.complete(Unit)
        runCurrent()
        // Once Telegram's rows are in, they act again.
        b.click("voice.ogg")
        b.askDelete()
        assertEquals(FilesDialog.Delete(listOf("voice.ogg"), hasFolder = false), b.dialog)
    }

    @Test
    fun aStaleListingNeverOverwritesANewerFolder() = runTest {
        val b = browser()
        val slow = CompletableDeferred<Unit>().also { files.gates["/sdcard/Download/Telegram"] = it }
        b.open("/sdcard/Download/Telegram")
        runCurrent()
        b.open("/sdcard")
        runCurrent()
        slow.complete(Unit)
        settle()
        assertEquals("/sdcard", b.path)
        assertEquals(listOf("Android", "Documents", "Download"), b.names)
    }

    @Test
    fun listingFailureAndBlocked() = runTest {
        val b = browser()
        b.open("/sdcard/Nope")
        runCurrent()
        assertEquals(Listing.Failed("/sdcard/Nope: No such file or directory"), b.listing)
        b.open("/sdcard/Android/data")
        runCurrent()
        assertEquals(Listing.Blocked(DENIED), b.listing)
        assertEquals(emptyList(), b.names)
        assertFalse(b.push(listOf(Paths.get("/x/a.jpg")), "/sdcard/Android/data"), "blocked folders refuse pushes")
        assertTrue(requests.isEmpty())
    }

    @Test
    fun theDeviceRootListsLockedFoldersWithoutCountingThem() = runTest {
        val b = browser("/")
        assertEquals("/", b.path)
        assertFalse(b.canGoUp)
        val data = b.visible.first { it.name == "data" }
        assertTrue(data.locked)
        assertNull(data.itemCount, "a locked folder can't be counted")
        assertEquals(3, b.visible.first { it.name == "system" }.itemCount)
        b.openEntry("data")
        runCurrent()
        assertEquals("/data", b.path, "a locked folder still opens")
    }

    @Test
    fun aReadOnlyFolderTakesNoNewFiles() = runTest {
        val b = browser("/system")
        assertTrue(b.readOnlyHere)
        b.newFolder()
        assertNull(b.pendingNewFolder)
        assertFalse(b.push(listOf(Paths.get("/x/a.jpg")), "/system"))
        b.open("/sdcard/Download")
        runCurrent()
        assertFalse(b.readOnlyHere)
        assertTrue(b.push(listOf(Paths.get("/x/a.jpg")), "/system"))
        runCurrent()
        assertTrue(requests.isEmpty(), requests.toString())
        assertEquals("Nothing pushed: system is read-only", snacks.last().message)
    }

    @Test
    fun realPathsIsSaved() = runTest {
        val b = browser()
        assertFalse(b.realPaths)
        b.toggleRealPaths()
        assertTrue(b.realPaths)
        assertTrue(settings.settings.value.filesRealPaths)
        assertTrue(browser().realPaths, "a new window keeps it")
    }

    @Test
    fun arrivingHoldsNewNamesForTheGrowAndFade() = runTest {
        val b = browser()
        files.dirs["/sdcard/Download"] = Listing.Entries((files.dirs["/sdcard/Download"] as Listing.Entries).entries + file("new.pdf"))
        b.refresh()
        runCurrent()
        assertEquals(setOf("new.pdf"), b.arriving)
        advanceTimeBy(ARRIVING_MILLIS - 1)
        assertEquals(setOf("new.pdf"), b.arriving)
        advanceTimeBy(2)
        assertEquals(emptySet(), b.arriving)
        b.open("/sdcard/Download/Telegram")
        runCurrent()
        assertEquals(emptySet(), b.arriving, "another folder's rows are not arrivals")
    }

    @Test
    fun deleteAsksThenCollapsesRowsThenRefreshes() = runTest {
        val b = browser()
        b.click("notes.txt")
        b.toggle("Telegram")
        b.askDelete()
        assertEquals(FilesDialog.Delete(listOf("Telegram", "notes.txt"), hasFolder = true), b.dialog)
        assertTrue(files.mutations.isEmpty())
        val listsBefore = files.lists.size
        b.confirmDelete()
        assertNull(b.dialog)
        runCurrent()
        assertEquals(listOf("delete /sdcard/Download [Telegram, notes.txt]"), files.mutations)
        assertEquals(setOf("Telegram", "notes.txt"), b.leaving)
        assertTrue("notes.txt" in b.names, "rows stay while they collapse")
        advanceTimeBy(CLOSE_MILLIS + 30L - 1)
        assertEquals(setOf("Telegram", "notes.txt"), b.leaving)
        advanceTimeBy(2)
        runCurrent()
        assertEquals(emptySet(), b.leaving)
        assertEquals(listOf("a.jpg", "app.apk"), b.names)
        assertEquals(listsBefore + 1, files.lists.size, "refreshed")
        assertEquals(listOf("Deleted 2 items"), snacks.map { it.message })
        assertEquals(emptySet(), b.selection.names)

        b.click("a.jpg")
        b.askDelete()
        assertEquals(FilesDialog.Delete(listOf("a.jpg"), hasFolder = false), b.dialog)
        b.confirmDelete()
        settle()
        assertEquals("Deleted a.jpg", snacks.last().message)
    }

    @Test
    fun deleteFailureShowsTheDeviceLineAndRefreshes() = runTest {
        val b = browser()
        files.fail = "rm: notes.txt: Permission denied"
        b.click("notes.txt")
        b.askDelete()
        b.confirmDelete()
        val listsBefore = files.lists.size
        settle()
        assertEquals("Could not delete: rm: notes.txt: Permission denied", snacks.single().message)
        assertEquals(emptySet(), b.leaving)
        assertEquals(listsBefore + 1, files.lists.size)
        b.dismissDialog()
        b.askDelete()
        b.dismissDialog()
        assertNull(b.dialog)
    }

    @Test
    fun newFolderRunsMkdirOnlyOnCommit() = runTest {
        files.dirs["/sdcard/Download"] = Listing.Entries(listOf(dir("New folder"), file("a.txt")))
        val b = browser()
        b.newFolder()
        assertEquals("New folder (1)", b.pendingNewFolder)
        assertEquals("New folder (1)", b.renaming)
        assertEquals(setOf("New folder (1)"), b.selection.names)
        assertEquals(listOf("New folder", "New folder (1)", "a.txt"), b.names)
        b.cancelRename()
        assertNull(b.pendingNewFolder)
        assertNull(b.renaming)
        assertEquals(listOf("New folder", "a.txt"), b.names)
        assertTrue(files.mutations.isEmpty())

        b.newFolder()
        b.commitRename("New folder")
        assertEquals("Name already used", b.renameError)
        assertEquals("New folder (1)", b.renaming, "the field stays open")
        b.commitRename("Photos")
        assertNull(b.renaming)
        assertNull(b.renameError)
        advanceTimeBy(10)
        assertEquals(listOf("mkdir /sdcard/Download Photos"), files.mutations)
        assertNull(b.pendingNewFolder)
        assertEquals(listOf("New folder", "Photos", "a.txt"), b.names)
        assertEquals(setOf("Photos"), b.arriving)
        assertEquals(setOf("Photos"), b.selection.names)
    }

    @Test
    fun newFolderFailureRemovesTheRow() = runTest {
        val b = browser()
        files.fail = "mkdir: Read-only file system"
        b.newFolder()
        b.commitRename("X")
        settle()
        assertNull(b.pendingNewFolder)
        assertEquals("Could not create folder: mkdir: Read-only file system", snacks.single().message)
        assertFalse("X" in b.names)
    }

    @Test
    fun renameRefusesPerNameProblemAndKeepsTheFieldOpen() = runTest {
        val b = browser()
        b.startRename("notes.txt")
        b.commitRename(" ")
        assertEquals("Name can’t be empty", b.renameError)
        b.commitRename("a/b")
        assertEquals("No “/” in names", b.renameError)
        b.commitRename("a.jpg")
        assertEquals("Name already used", b.renameError)
        assertEquals("notes.txt", b.renaming)
        assertTrue(files.mutations.isEmpty())
        b.commitRename("notes.txt")
        assertNull(b.renaming, "an unchanged name just closes the field")
        assertTrue(files.mutations.isEmpty())

        b.click("notes.txt")
        b.startRename("notes.txt")
        b.commitRename("todo.txt")
        assertNull(b.renaming)
        advanceTimeBy(10)
        assertEquals(listOf("rename /sdcard/Download notes.txt todo.txt"), files.mutations)
        assertTrue("todo.txt" in b.names)
        assertEquals(emptySet(), b.arriving, "a renamed row is not an arrival")
        assertEquals(setOf("todo.txt"), b.selection.names, "the selection follows the new name")
    }

    @Test
    fun renameFailureShowsTheDeviceLine() = runTest {
        val b = browser()
        files.fail = "mv: Permission denied"
        b.startRename("notes.txt")
        b.commitRename("x.txt")
        settle()
        assertEquals("Could not rename: mv: Permission denied", snacks.single().message)
        assertTrue("notes.txt" in b.names)
    }

    @Test
    fun moveCollapsesRowsAndOffersOpen() = runTest {
        val b = browser()
        b.move(listOf("notes.txt"), "/sdcard/Documents")
        runCurrent()
        assertEquals(listOf("move /sdcard/Download [notes.txt] /sdcard/Documents {} []"), files.mutations)
        assertEquals(setOf("notes.txt"), b.leaving)
        settle()
        assertEquals(emptySet(), b.leaving)
        assertFalse("notes.txt" in b.names)
        val snack = snacks.single()
        assertEquals("Moved notes.txt to Documents", snack.message)
        assertEquals("Open", snack.actionLabel)
        snack.action!!()
        runCurrent()
        assertEquals("/sdcard/Documents", b.path)
        assertEquals(listOf("notes.txt"), b.names)

        b.move(listOf("notes.txt"), "/sdcard")
        settle()
        assertEquals("Moved notes.txt to Internal storage", snacks.last().message)
    }

    @Test
    fun moveSkipsItselfAndOwnSubfolders() = runTest {
        val b = browser()
        b.move(listOf("notes.txt"), "/sdcard/Download/")
        b.move(listOf("Telegram"), "/sdcard/Download/Telegram")
        b.move(listOf("Telegram"), "/sdcard/Download/Telegram/sub")
        settle()
        assertTrue(files.mutations.isEmpty(), "no command when nothing is left")
        assertTrue(snacks.isEmpty())

        b.move(listOf("Telegram", "a.jpg"), "/sdcard/Download/Telegram")
        settle()
        assertEquals(listOf("move /sdcard/Download [a.jpg] /sdcard/Download/Telegram {} []"), files.mutations)
        assertEquals("Moved a.jpg to Telegram", snacks.single().message)
    }

    @Test
    fun moveFailureShowsTheDeviceLine() = runTest {
        val b = browser()
        files.fail = "notes.txt: already exists"
        b.move(listOf("notes.txt"), "/sdcard/Documents")
        settle()
        assertEquals("Could not move: notes.txt: already exists", snacks.single().message)
        assertEquals(emptySet(), b.leaving)
    }

    private fun clashSetup() {
        files.dirs["/sdcard/Documents"] = Listing.Entries(listOf(file("notes.txt"), file("a.jpg"), file("a (1).jpg")))
    }

    @Test
    fun moveClashOpensOneDialogAndTheRestGoesAhead() = runTest {
        clashSetup()
        val b = browser()
        b.move(listOf("notes.txt", "a.jpg", "app.apk"), "/sdcard/Documents")
        runCurrent()
        assertEquals(listOf("move /sdcard/Download [app.apk] /sdcard/Documents {} []"), files.mutations)
        val clash = assertIs<FilesDialog.Clash>(b.dialog)
        assertEquals("/sdcard/Documents", clash.toDir)
        assertEquals(listOf("notes.txt", "a.jpg"), clash.clashing)
        clash.onChoice(ClashChoice.KeepBoth)
        assertNull(b.dialog)
        settle()
        assertEquals(
            "move /sdcard/Download [notes.txt, a.jpg] /sdcard/Documents {notes.txt=notes (1).txt, a.jpg=a (2).jpg} []",
            files.mutations.last(),
        )
    }

    @Test
    fun moveClashReplaceAndSkip() = runTest {
        clashSetup()
        val b = browser()
        b.move(listOf("notes.txt"), "/sdcard/Documents")
        runCurrent()
        assertIs<FilesDialog.Clash>(b.dialog).onChoice(ClashChoice.Replace)
        settle()
        assertEquals(listOf("move /sdcard/Download [notes.txt] /sdcard/Documents {} [notes.txt]"), files.mutations)

        b.move(listOf("a.jpg"), "/sdcard/Documents")
        runCurrent()
        assertIs<FilesDialog.Clash>(b.dialog).onChoice(ClashChoice.Skip)
        settle()
        assertEquals(1, files.mutations.size)
        assertNull(b.dialog)
    }

    @Test
    fun replaceIsNeverOfferedForTheFolderHoldingTheMovedItems() = runTest {
        // /sdcard/Docs holds Docs; moving it to Internal storage clashes with /sdcard/Docs, its own folder.
        files.dirs["/sdcard"] = Listing.Entries(listOf(dir("Docs"), dir("Download")))
        files.dirs["/sdcard/Docs"] = Listing.Entries(listOf(dir("Docs"), file("a.txt")))
        val b = browser("/sdcard/Docs")
        b.move(listOf("Docs"), "/sdcard")
        runCurrent()
        val clash = assertIs<FilesDialog.Clash>(b.dialog)
        assertEquals(listOf("Docs"), clash.clashing)
        assertFalse(clash.canReplace, "no Replace: it would delete the moved folder with its parent")
        // Even if Replace were chosen, the holder is skipped with a word, never replaced.
        clash.onChoice(ClashChoice.Replace)
        settle()
        assertTrue(files.mutations.isEmpty(), files.mutations.toString())
        assertEquals("Can’t replace Docs: it contains the items being moved", snacks.single().message)

        // Keep both still works; another case of the holder's name counts too.
        files.dirs["/sdcard"] = Listing.Entries(listOf(dir("docs"), dir("Download")))
        b.move(listOf("Docs"), "/sdcard")
        runCurrent()
        val again = assertIs<FilesDialog.Clash>(b.dialog)
        assertFalse(again.canReplace)
        again.onChoice(ClashChoice.KeepBoth)
        settle()
        assertEquals(listOf("move /sdcard/Docs [Docs] /sdcard {Docs=Docs (1)} []"), files.mutations)

        // An unrelated clash still offers Replace.
        files.dirs["/sdcard/Docs"] = Listing.Entries(listOf(dir("Download")))
        b.refresh()
        runCurrent()
        b.move(listOf("Download"), "/sdcard")
        runCurrent()
        assertTrue(assertIs<FilesDialog.Clash>(b.dialog).canReplace)
    }

    @Test
    fun pushIntoTheCurrentFolderWithAClash() = runTest {
        val b = browser()
        val a = Paths.get("/x/a.jpg")
        val c = Paths.get("/x/c.jpg")
        assertTrue(b.push(listOf(a, c), "/sdcard/Download/"))
        runCurrent()
        assertEquals(listOf(TransferRequest(c, TransferKind.Push, "/sdcard/Download", "c.jpg")), requests)
        val clash = assertIs<FilesDialog.Clash>(b.dialog)
        assertEquals(listOf("a.jpg"), clash.clashing)
        clash.onChoice(ClashChoice.KeepBoth)
        assertEquals(TransferRequest(a, TransferKind.Push, "/sdcard/Download", "a (1).jpg"), requests.last())

        assertTrue(b.push(listOf(a), "/sdcard/Download"))
        runCurrent()
        assertIs<FilesDialog.Clash>(b.dialog).onChoice(ClashChoice.Replace)
        assertEquals(TransferRequest(a, TransferKind.Push, "/sdcard/Download", "a.jpg", replace = true), requests.last())
        val count = requests.size
        assertTrue(b.push(listOf(a), "/sdcard/Download"))
        runCurrent()
        assertIs<FilesDialog.Clash>(b.dialog).onChoice(ClashChoice.Skip)
        assertEquals(count, requests.size)
    }

    @Test
    fun pushClashesIgnoreCaseAndKeepBothNamesFoldersWhole() = runTest {
        files.dirs["/sdcard/Download"] = Listing.Entries(listOf(file("Photo.JPG"), dir("v1.2")))
        val b = browser(hostDirs = setOf("V1.2"))
        val photo = Paths.get("/x/photo.jpg")
        val folder = Paths.get("/x/V1.2")
        assertTrue(b.push(listOf(photo, folder), "/sdcard/Download"))
        runCurrent()
        assertTrue(requests.isEmpty(), "both are in the way on /sdcard, whatever the case: $requests")
        val clash = assertIs<FilesDialog.Clash>(b.dialog)
        assertEquals(listOf("photo.jpg", "V1.2"), clash.clashing)
        clash.onChoice(ClashChoice.KeepBoth)
        assertEquals(
            listOf(
                TransferRequest(photo, TransferKind.Push, "/sdcard/Download", "photo (1).jpg"),
                TransferRequest(folder, TransferKind.Push, "/sdcard/Download", "V1.2 (1)"),
            ),
            requests,
        )
    }

    @Test
    fun aPushIntoAFolderThatCannotBeListedIsRefused() = runTest {
        val b = browser()
        // /sdcard/Nope fails to list: its clashes are unknown, and adb push would overwrite without asking.
        assertTrue(b.push(listOf(Paths.get("/x/a.jpg")), "/sdcard/Nope"))
        runCurrent()
        assertTrue(requests.isEmpty(), requests.toString())
        assertEquals("Nothing pushed: could not list Nope", snacks.single().message)
    }

    @Test
    fun newFolderAndKeepBothForFoldersNeverSplitAnExtension() = runTest {
        files.dirs["/sdcard/Download"] = Listing.Entries(listOf(dir("v1.2"), dir("new folder")))
        files.dirs["/sdcard/Documents"] = Listing.Entries(listOf(dir("V1.2")))
        val b = browser()
        b.newFolder()
        assertEquals("New folder (1)", b.pendingNewFolder, "“new folder” is in the way on /sdcard")
        b.cancelRename()
        b.move(listOf("v1.2"), "/sdcard/Documents")
        runCurrent()
        assertIs<FilesDialog.Clash>(b.dialog).onChoice(ClashChoice.KeepBoth)
        settle()
        assertEquals(listOf("move /sdcard/Download [v1.2] /sdcard/Documents {v1.2=v1.2 (1)} []"), files.mutations)
    }

    @Test
    fun pushIntoAnotherFolderListsItFirst() = runTest {
        clashSetup()
        val b = browser()
        assertTrue(b.push(listOf(Paths.get("/x/notes.txt"), Paths.get("/x/b.txt")), "/sdcard/Documents"))
        runCurrent()
        assertTrue("list /sdcard/Documents" in files.calls)
        assertEquals(listOf(TransferRequest(Paths.get("/x/b.txt"), TransferKind.Push, "/sdcard/Documents", "b.txt")), requests)
        assertEquals(listOf("notes.txt"), assertIs<FilesDialog.Clash>(b.dialog).clashing)

        b.dismissDialog()
        b.push(listOf(Paths.get("/x/z.txt")), "/sdcard/Android/data")
        runCurrent()
        assertEquals(1, requests.size, "a blocked folder gets nothing")
        assertEquals(listOf("Skipped notes.txt, already in Documents", "No access to data"), snacks.map { it.message })
    }

    @Test
    fun aFinishedPushIntoTheCurrentFolderRefreshes() = runTest {
        val b = browser()
        val before = files.lists.size
        fun job(id: Long, dir: String?, state: JobState) =
            TransferJob(id, TransferRequest(Paths.get("/x/n.txt"), TransferKind.Push, dir, "n.txt"), state, 0, null, null)
        jobs.value = listOf(job(1, "/sdcard/Download", JobState.Running), job(2, "/sdcard/Documents", JobState.Running))
        runCurrent()
        assertEquals(before, files.lists.size)
        jobs.value = listOf(job(1, "/sdcard/Download", JobState.Done), job(2, "/sdcard/Documents", JobState.Done))
        runCurrent()
        assertEquals(before + 1, files.lists.size, "only the push into the current folder refreshes")
        jobs.value = jobs.value + job(3, null, JobState.Done)
        runCurrent()
        assertEquals(before + 2, files.lists.size, "no folder means the session's push target")
    }

    @Test
    fun disconnectMakesEveryOpANoOpAndReconnectRefreshes() = runTest {
        val b = browser()
        b.click("notes.txt")
        b.onConnectionChanged(false)
        assertFalse(b.connected)
        val before = files.calls.size
        b.refresh(); b.open("/sdcard"); b.up(); b.openEntry("Telegram"); b.newFolder(); b.askDelete()
        b.startRename("notes.txt"); b.move(listOf("notes.txt"), "/sdcard/Documents"); b.pull(listOf("notes.txt"), Paths.get("/tmp"))
        assertFalse(b.push(listOf(Paths.get("/x/a.txt")), "/sdcard/Download"))
        settle()
        assertEquals(before, files.calls.size)
        assertEquals("/sdcard/Download", b.path)
        assertNull(b.dialog)
        assertNull(b.renaming)
        assertNull(b.pendingNewFolder)
        assertTrue(requests.isEmpty())
        assertEquals(listOf("Telegram", "a.jpg", "app.apk", "notes.txt"), b.names, "the list stays")
        b.onConnectionChanged(true)
        runCurrent()
        assertEquals(listOf("list /sdcard/Download"), files.calls.drop(before).take(1))
    }

    @Test
    fun sortAndHiddenAreSavedToSettings() = runTest {
        val b = browser()
        b.setSort(SortKey.Size)
        assertEquals(SortKey.Size, b.sort)
        assertTrue(b.descending, "size starts descending")
        assertEquals(listOf("Telegram", "app.apk", "notes.txt", "a.jpg"), b.names)
        assertEquals("size", settings.settings.value.filesSort)
        assertTrue(settings.settings.value.filesSortDescending)
        b.setSort(SortKey.Size)
        assertFalse(b.descending)
        assertEquals(listOf("Telegram", "a.jpg", "notes.txt", "app.apk"), b.names)
        b.setSort(SortKey.Modified)
        assertTrue(b.descending)
        assertEquals("mtime", settings.settings.value.filesSort)
        b.setSort(SortKey.Name)
        assertFalse(b.descending)
        assertEquals("name", settings.settings.value.filesSort)
        b.toggleHidden()
        assertTrue(b.showHidden)
        assertTrue(settings.settings.value.filesShowHidden)
        assertEquals(listOf("Telegram", ".nomedia", "a.jpg", "app.apk", "notes.txt"), b.names)

        settings.update { it.copy(filesSort = "mtime", filesSortDescending = true, filesShowHidden = false) }
        val c = browser()
        assertEquals(SortKey.Modified, c.sort)
        assertTrue(c.descending)
        assertFalse(c.showHidden)
    }

    @Test
    fun filterIsKeptOnRefreshAndClearedOnOpen() = runTest {
        val b = browser()
        b.click("notes.txt")
        b.setFilter("P")
        assertEquals(listOf("a.jpg", "app.apk"), b.names)
        assertEquals(emptySet(), b.selection.names, "hidden rows leave the selection")
        b.refresh()
        runCurrent()
        assertEquals("P", b.filter)
        b.openEntry("Telegram")
        assertEquals("", b.filter)
    }

    @Test
    fun selectionForwardsToVisibleOrder() = runTest {
        val b = browser()
        b.click("a.jpg")
        b.shiftClick("notes.txt")
        assertEquals(setOf("a.jpg", "app.apk", "notes.txt"), b.selection.names)
        b.selectAll()
        assertEquals(4, b.selection.names.size)
        b.clearSelection()
        b.moveSelection(1, extend = false)
        assertEquals(setOf("Telegram"), b.selection.names)
        b.moveSelection(1, extend = true)
        assertEquals(setOf("Telegram", "a.jpg"), b.selection.names)
    }

    @Test
    fun openEntryInstallsApksAndOpensFiles() = runTest {
        val b = browser()
        b.openEntry("app.apk")
        b.openEntry("notes.txt")
        assertEquals(
            listOf(
                TransferRequest(Paths.get(""), TransferKind.InstallFromDevice, "/sdcard/Download", "app.apk", size = 900),
                TransferRequest(Paths.get(""), TransferKind.Pull, "/sdcard/Download", "notes.txt", opensAfter = true, size = 50),
            ),
            requests,
        )
    }

    private fun shareJob(id: Long, name: String, state: JobState, host: Path? = null) = TransferJob(
        id, TransferRequest(Paths.get(""), TransferKind.Pull, "/sdcard/Download", name, sharesAfter = true),
        state, 0, null, null, host,
    )

    @Test
    fun pullForShareCallsOnReadyWithAllFiles() = runTest {
        val b = browser()
        val ready = mutableListOf<List<Path>>()
        b.pullForShare(listOf("notes.txt", "a.jpg", "app.apk")) { ready += it }
        assertEquals(
            listOf("notes.txt", "a.jpg", "app.apk"),
            requests.map { it.deviceName },
        )
        assertTrue(requests.all { it.sharesAfter && it.kind == TransferKind.Pull && it.deviceDir == "/sdcard/Download" })
        assertTrue(b.sharePulling)
        val share = Paths.get("/cache/SER/share")
        val paths = listOf("a", "b", "c").zip(listOf("notes.txt", "a.jpg", "app.apk")).map { (dir, n) -> share.resolve(dir).resolve(n) }
        // Finish out of order: the last one first.
        jobs.value = listOf(
            shareJob(3, "app.apk", JobState.Done, paths[2]), shareJob(2, "a.jpg", JobState.Queued), shareJob(1, "notes.txt", JobState.Running),
        )
        runCurrent()
        assertTrue(ready.isEmpty(), "waits for every pull")
        jobs.value = listOf(
            shareJob(3, "app.apk", JobState.Done, paths[2]),
            shareJob(2, "a.jpg", JobState.Done, paths[1]),
            shareJob(1, "notes.txt", JobState.Done, paths[0]),
        )
        runCurrent()
        assertEquals(listOf(paths), ready, "once, in the order of the names")
        jobs.value = jobs.value.toList()
        runCurrent()
        assertEquals(1, ready.size)
        assertFalse(b.sharePulling)
    }

    @Test
    fun failedPullDoesNotShare() = runTest {
        val b = browser()
        var ready = 0
        b.pullForShare(listOf("notes.txt", "a.jpg")) { ready++ }
        jobs.value = listOf(
            shareJob(1, "notes.txt", JobState.Done, Paths.get("/cache/x/notes.txt")),
            shareJob(2, "a.jpg", JobState.Failed("device offline")),
        )
        runCurrent()
        jobs.value = listOf(
            shareJob(1, "notes.txt", JobState.Done, Paths.get("/cache/x/notes.txt")),
            shareJob(2, "a.jpg", JobState.Cancelled),
        )
        runCurrent()
        assertEquals(0, ready)
        assertFalse(b.sharePulling, "Share is available again")
    }

    @Test
    fun aShareJobThatVanishesEndsTheWaitWithoutSharing() = runTest {
        val b = browser()
        var ready = 0
        b.pullForShare(listOf("notes.txt", "a.jpg")) { ready++ }
        jobs.value = listOf(shareJob(1, "notes.txt", JobState.Running), shareJob(2, "a.jpg", JobState.Queued))
        runCurrent()
        assertTrue(b.sharePulling)
        // Cancelling a queued job drops it from the list.
        jobs.value = listOf(shareJob(1, "notes.txt", JobState.Running))
        runCurrent()
        assertFalse(b.sharePulling, "Share is available again")
        jobs.value = listOf(shareJob(1, "notes.txt", JobState.Done, Paths.get("/cache/x/notes.txt")))
        runCurrent()
        assertEquals(0, ready)
    }

    @Test
    fun aShareJobGoneBeforeTheFirstCheckEndsTheWait() = runTest {
        val b = browser()
        // The queue no longer has the job enqueue just returned (cancelled or cleared in between).
        b.queueJobsNow = { listOf(shareJob(1, "notes.txt", JobState.Running)) }
        var ready = 0
        b.pullForShare(listOf("notes.txt", "a.jpg")) { ready++ }
        assertFalse(b.sharePulling, "Share is available again")
        jobs.value = listOf(
            shareJob(1, "notes.txt", JobState.Done, Paths.get("/cache/x/notes.txt")),
            shareJob(2, "a.jpg", JobState.Done, Paths.get("/cache/x/a.jpg")),
        )
        runCurrent()
        assertEquals(0, ready)
    }

    @Test
    fun aDoneShareJobWithoutAFileEndsTheWait() = runTest {
        val b = browser()
        var ready = 0
        b.pullForShare(listOf("notes.txt")) { ready++ }
        jobs.value = listOf(shareJob(1, "notes.txt", JobState.Done, null))
        runCurrent()
        assertFalse(b.sharePulling)
        assertEquals(0, ready)
    }

    @Test
    fun cancellingTheShareWaitNeverShares() = runTest {
        val b = browser()
        var ready = 0
        b.pullForShare(listOf("notes.txt")) { ready++ }
        assertTrue(b.sharePulling)
        b.cancelShareWait()
        assertFalse(b.sharePulling)
        jobs.value = listOf(shareJob(1, "notes.txt", JobState.Done, Paths.get("/cache/x/notes.txt")))
        runCurrent()
        assertEquals(0, ready, "the pull may finish; nothing is shared")
    }

    @Test
    fun pullForShareRefusesFolders() = runTest {
        val b = browser()
        b.pullForShare(listOf("notes.txt", "Telegram")) { error("nothing to share") }
        assertTrue(requests.isEmpty())
        assertFalse(b.sharePulling)
    }

    @Test
    fun `Pull leaves the share results to the pull`() = runTest {
        val b = browser()
        b.pull(listOf("notes.txt"), Paths.get("/home/me/Downloads"))
        assertFalse(requests.single().sharesAfter)
    }

    @Test
    fun pullPassesSizeAndFolderFlag() = runTest {
        val b = browser()
        val to: Path = Paths.get("/home/me/Downloads")
        b.pull(listOf("notes.txt", "Telegram"), to)
        assertEquals(
            listOf(
                TransferRequest(to, TransferKind.Pull, "/sdcard/Download", "notes.txt", size = 50),
                TransferRequest(to, TransferKind.Pull, "/sdcard/Download", "Telegram", size = 4096, isDirectory = true),
            ),
            requests,
        )
    }

    @Test
    fun aNewFolderRowNeverVanishesWhileTheRefreshRuns() = runTest {
        val b = browser()
        b.newFolder()
        b.commitRename("Photos")
        val gate = CompletableDeferred<Unit>().also { files.gates["/sdcard/Download"] = it }
        runCurrent()
        assertEquals(listOf("mkdir /sdcard/Download Photos"), files.mutations)
        assertTrue(b.loading)
        assertNull(b.pendingNewFolder)
        assertEquals(1, b.names.count { it == "Photos" }, "the row stays while the listing runs")
        assertEquals(setOf("Photos"), b.arriving)
        gate.complete(Unit)
        runCurrent()
        assertEquals(1, b.names.count { it == "Photos" })
    }

    @Test
    fun aPendingNameThatAppearsOnTheDeviceIsShownOnce() = runTest {
        val b = browser()
        b.newFolder()
        files.dirs["/sdcard/Download"] = Listing.Entries((files.dirs["/sdcard/Download"] as Listing.Entries).entries + dir("New folder"))
        b.refresh()
        runCurrent()
        assertEquals("New folder", b.pendingNewFolder)
        assertEquals(1, b.names.count { it == "New folder" })
    }

    @Test
    fun moveIntoTheSameFolderInAnotherCaseDoesNothing() = runTest {
        val b = browser()
        b.move(listOf("notes.txt"), "/sdcard/download/")
        settle()
        assertTrue(files.mutations.isEmpty())
        assertNull(b.dialog)
    }

    @Test
    fun anUnansweredClashSaysWhatWasSkipped() = runTest {
        clashSetup()
        val b = browser()
        b.move(listOf("notes.txt", "a.jpg"), "/sdcard/Documents")
        runCurrent()
        assertIs<FilesDialog.Clash>(b.dialog)
        b.push(listOf(Paths.get("/x/a.jpg")), "/sdcard/Download")
        assertEquals(listOf("Skipped 2 items already in Documents"), snacks.map { it.message }, "replaced by a newer clash")
        b.open("/sdcard")
        assertEquals("Skipped a.jpg, already in Download", snacks.last().message, "closed by navigating")
        runCurrent()
        b.push(listOf(Paths.get("/x/Download")), "/sdcard")
        b.onConnectionChanged(false)
        assertEquals("Skipped Download, already in Internal storage", snacks.last().message, "closed by a disconnect")
        val count = snacks.size
        b.onConnectionChanged(true)
        runCurrent()
        b.push(listOf(Paths.get("/x/Download")), "/sdcard")
        assertIs<FilesDialog.Clash>(b.dialog).onChoice(ClashChoice.Skip)
        assertEquals(count, snacks.size, "an answered clash says nothing")
    }

    @Test
    fun leavingAndArrivingStayWithTheirFolder() = runTest {
        val b = browser()
        files.mutationGate = CompletableDeferred()
        b.click("notes.txt")
        b.askDelete()
        b.confirmDelete()
        runCurrent()
        b.open("/sdcard/Download/Telegram")
        runCurrent()
        files.mutationGate!!.complete(Unit)
        runCurrent()
        assertEquals(emptySet(), b.leaving, "rows of a folder no longer shown do not collapse")
        assertEquals(listOf("voice.ogg"), b.names)

        files.dirs["/sdcard/Download/Telegram"] = Listing.Entries(listOf(file("voice.ogg"), file("new.ogg")))
        b.refresh()
        runCurrent()
        assertEquals(setOf("new.ogg"), b.arriving)
        b.up()
        assertEquals(emptySet(), b.arriving)
    }

    private fun hit(dir: String, entry: DeviceEntry) = SearchHit(dir, entry)

    @Test
    fun `Show in folder leaves search, opens the folder and selects the match`() = runTest {
        val b = browser(start = "/sdcard")
        b.search.open()
        b.reveal(hit("/sdcard/Download/Telegram", file("voice.ogg")))
        runCurrent()
        assertFalse(b.search.active)
        assertEquals("/sdcard/Download/Telegram", b.path)
        assertEquals(setOf("voice.ogg"), b.selection.names)
        assertEquals("voice.ogg", b.revealed)
        settle()
        assertNull(b.revealed, "the flash is once")
        b.back()
        runCurrent()
        assertEquals("/sdcard", b.path, "Back returns to where the search started")
    }

    @Test
    fun `Show in folder for a match in the open folder selects it there`() = runTest {
        val b = browser()
        b.search.open()
        b.reveal(hit("/sdcard/Download", file("notes.txt", 50)))
        runCurrent()
        assertEquals("/sdcard/Download", b.path)
        assertEquals(setOf("notes.txt"), b.selection.names)
    }

    @Test
    fun `opening matches works from their own folders`() = runTest {
        val b = browser(start = "/sdcard")
        b.openHit(hit("/sdcard/Download", file("notes.txt", 50)))
        b.openHit(hit("/sdcard/Download", file("app.apk", 900)))
        assertEquals(
            listOf(
                TransferRequest(Paths.get(""), TransferKind.Pull, "/sdcard/Download", "notes.txt", opensAfter = true, size = 50),
                TransferRequest(Paths.get(""), TransferKind.InstallFromDevice, "/sdcard/Download", "app.apk", size = 900),
            ),
            requests,
        )
        b.search.open()
        b.openHit(hit("/sdcard/Download", dir("Telegram")))
        runCurrent()
        assertFalse(b.search.active)
        assertEquals("/sdcard/Download/Telegram", b.path)
    }

    @Test
    fun `pulling matches takes each from its folder`() = runTest {
        val b = browser(start = "/sdcard")
        val to = Paths.get("/tmp/dl")
        b.pullHits(listOf(hit("/sdcard/Download", file("a.jpg", 20)), hit("/sdcard/Download", dir("Telegram"))), to)
        assertEquals(
            listOf(
                TransferRequest(to, TransferKind.Pull, "/sdcard/Download", "a.jpg", size = 20),
                TransferRequest(to, TransferKind.Pull, "/sdcard/Download", "Telegram", size = 4096, isDirectory = true),
            ),
            requests,
        )
    }

    @Test
    fun `Show hidden files reruns an open search with hidden files`() = runTest {
        val b = browser()
        b.search.open()
        b.search.setQuery("voice")
        settle()
        assertEquals(listOf("search voice false"), files.calls.filter { it.startsWith("search") })
        assertEquals(listOf("voice.ogg"), b.search.hits.map { it.entry.name })
        b.toggleHidden()
        settle()
        assertEquals(listOf("search voice false", "search voice true"), files.calls.filter { it.startsWith("search") })
    }

    @Test
    fun `a dropped session stops the search`() = runTest {
        files.searchGate = CompletableDeferred()
        val b = browser()
        b.search.open()
        b.search.setQuery("voice")
        settle()
        assertTrue(b.search.running)
        b.onConnectionChanged(false)
        assertFalse(b.search.running)
    }
}
