package com.programmersbox.scrcpyviewer.emulator

import com.programmersbox.scrcpyviewer.emulator.packages.EMULATOR
import com.programmersbox.scrcpyviewer.emulator.packages.InstallException
import com.programmersbox.scrcpyviewer.emulator.packages.InstallProblem
import com.programmersbox.scrcpyviewer.emulator.packages.InstallStep
import com.programmersbox.scrcpyviewer.emulator.packages.License
import com.programmersbox.scrcpyviewer.emulator.packages.PLATFORM_TOOLS
import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.emulator.packages.Revision
import com.programmersbox.scrcpyviewer.emulator.packages.isAccepted
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.io.path.name
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

class EmulatorDownloadsTest {
    private val root: Path = Files.createTempDirectory("emulator-downloads")
    private val sdk: Path = Files.createDirectories(root.resolve("sdk"))
    private val home: Path = root.resolve("avd")
    private val license = License("android-sdk-license", "Terms")

    /** One call of the installer, which goes on when the test says so. */
    private class Call(val pkg: RemotePackage, val target: Path, val onStep: (InstallStep) -> Unit) {
        val end = CompletableDeferred<Unit>()

        /** What a canceled install does before it returns. */
        val cleanedUp = CompletableDeferred<Unit>()
        var canceled = false
    }

    private val calls = mutableListOf<Call>()
    private val cleaned = mutableListOf<Path>()
    private val created = mutableListOf<String>()

    /** Set to hold every create until it completes. */
    private var createGate: CompletableDeferred<Unit>? = null

    /** An install that ends well even though it was canceled: the cancel came after its last step. */
    private var ignoresCancel = false

    /** Runs as each install begins. */
    private var onCall: () -> Unit = {}

    /** The tools that are there already, but have to be replaced. */
    private val outdated = mutableSetOf<String>()

    /** The tools that were replaced, and whether starts were refused then. */
    private val replaced = mutableListOf<Pair<String, Boolean>>()

    private var startsRefused = false
    private val started = mutableListOf<String>()

    /** What the check for running emulators answers, one after the other. The last answer stays. */
    private var running = listOf(false)
    private var checks = 0

    /** Set while an Android version is being deleted. */
    private var deletes: CompletableDeferred<Unit>? = null
    private val alive = MutableStateFlow(emptySet<String>())

    private fun isRunning(): Boolean = running[minOf(checks++, running.lastIndex)]

    private suspend fun refusingStarts(action: suspend () -> Unit) {
        startsRefused = true
        try {
            action()
        } finally {
            startsRefused = false
        }
    }

    private suspend fun install(
        pkg: RemotePackage,
        target: Path,
        beforeReplace: suspend (suspend () -> Unit) -> Unit,
        onStep: (InstallStep) -> Unit,
    ) {
        val file = target.resolve(if (pkg.path == EMULATOR || pkg.path == PLATFORM_TOOLS) pkg.path else "system.img")
        if (Files.exists(file) && pkg.path !in outdated) return
        val call = Call(pkg, target, onStep).also { calls += it }
        onCall()
        try {
            if (ignoresCancel) withContext(NonCancellable) { call.end.await() } else call.end.await()
        } catch (e: Exception) {
            call.canceled = !call.end.isCompleted
            if (call.canceled) withContext(NonCancellable) { call.cleanedUp.await() }
            throw e
        }
        if (pkg.path in outdated) {
            onStep(InstallStep.Unpacking)
            beforeReplace {
                replaced += pkg.path to startsRefused
                outdated -= pkg.path
            }
        } else {
            Files.createDirectories(target)
            Files.writeString(file, "content")
        }
    }

    private suspend fun create(new: NewAvd): Result<Avd> {
        createGate?.await()
        if (!Files.exists(new.image.dir.resolve("system.img"))) {
            return Result.failure(AvdRefused("${new.image.title} is no longer on this computer"))
        }
        created += new.name
        return Result.success(Avd(new.name.replace(' ', '_'), new.name, 36, "16", AvdKind.Phone, home.resolve(new.name)))
    }

    private fun TestScope.downloads() = EmulatorDownloads(
        scope = backgroundScope,
        installPackage = { pkg, _, target, beforeReplace, onStep -> install(pkg, target, beforeReplace, onStep) },
        cleanSdk = { cleaned.add(it); it == sdk },
        createAvd = { new, _ -> create(new) },
        startAvd = { avd, sdk, cold -> started += "${avd.id} ${sdk.root.name}" + if (cold) " cold" else "" },
        whileNoneStarts = ::refusingStarts,
        awaitDeletes = { deletes?.await() },
        isRunning = { isRunning() },
        processAlive = alive,
        os = OpenPlatform.Mac,
        io = EmptyCoroutineContext,
    )

    private fun image(api: Int, sdkRoot: Path = sdk, installed: Boolean = false): SystemImage {
        val pkg = RemotePackage(
            "system-images;android-$api;google_apis;arm64-v8a", Revision(1), "An image", license,
            "https://dl.google.com/$api.zip", 100, "", null, "",
        )
        val dir = sdkRoot.resolve("system-images").resolve("android-$api").resolve("google_apis").resolve("arm64-v8a")
        return SystemImage(ApiLevel(api), "google_apis", "Google APIs", "arm64-v8a", dir, pkg.takeIf { !installed })
    }

    private fun new(name: String, api: Int = 36) = NewAvd(name, deviceProfiles.first(), image(api))

    private fun putOnDisk(image: SystemImage) {
        Files.writeString(Files.createDirectories(image.dir).resolve("system.img"), "image")
    }

    private fun EmulatorDownloads.states() = pending.value.map { it.state }
    private fun EmulatorDownloads.key(name: String) = pending.value.single { it.new.name == name }.key

    @Test
    fun `a new emulator downloads, unpacks and is created`() = runTest {
        val downloads = downloads()
        val gate = CompletableDeferred<Unit>().also { createGate = it }
        downloads.add(new("A"), sdk, home)
        assertEquals(listOf<PendingState>(PendingState.Waiting), downloads.states())
        runCurrent()
        val call = calls.single()
        assertEquals(image(36).dir, call.target)
        assertTrue(isAccepted(license, sdk))
        call.onStep(InstallStep.Downloading(40, 100))
        assertEquals(listOf<PendingState>(PendingState.Downloading(40, 100)), downloads.states())
        call.onStep(InstallStep.Unpacking)
        assertEquals(listOf<PendingState>(PendingState.Unpacking()), downloads.states())
        call.end.complete(Unit)
        runCurrent()
        assertEquals(listOf<PendingState>(PendingState.Creating), downloads.states())
        gate.complete(Unit)
        runCurrent()
        val done = downloads.pending.value.single()
        assertEquals("A", done.avdId)
        downloads.settled(done.key)
        assertEquals(emptyList(), downloads.pending.value)
    }

    @Test
    fun `an install waits until the versions being deleted are gone`() = runTest {
        val downloads = downloads()
        val gate = CompletableDeferred<Unit>().also { deletes = it }
        downloads.add(new("A"), sdk, home)
        runCurrent()
        // It would look for the version, or move one in, while its folder is being emptied.
        assertEquals(0, calls.size)
        assertEquals(listOf<PendingState>(PendingState.Waiting), downloads.states())
        gate.complete(Unit)
        runCurrent()
        assertEquals(image(36).dir, calls.single().target)
    }

    @Test
    fun `an installed version goes straight to creating`() = runTest {
        val downloads = downloads()
        val image = image(36, installed = true).also(::putOnDisk)
        downloads.add(new("Other", 35), sdk, home)
        runCurrent()
        downloads.add(NewAvd("A", deviceProfiles.first(), image), sdk, home)
        assertEquals(listOf(PendingState.Waiting, PendingState.Creating), downloads.states())
        runCurrent()
        assertEquals(listOf(null, "A"), downloads.pending.value.map { it.avdId })
        assertEquals(1, calls.size)
    }

    @Test
    fun `one download at a time, the second waits`() = runTest {
        val downloads = downloads()
        createGate = CompletableDeferred()
        listOf(36, 35, 34).forEach { downloads.add(new("A$it", it), sdk, home) }
        runCurrent()
        calls.single().onStep(InstallStep.Downloading(1, 100))
        assertEquals(listOf(PendingState.Downloading(1, 100), PendingState.Waiting, PendingState.Waiting), downloads.states())
        calls.single().end.complete(Unit)
        runCurrent()
        // The first is still being created, which doesn't hold up the next.
        assertEquals(listOf(36, 35).map { image(it).dir }, calls.map { it.target })
        assertEquals(PendingState.Creating, downloads.states().first())
        calls[1].end.complete(Unit)
        runCurrent()
        assertEquals(image(34).dir, calls[2].target)
    }

    @Test
    fun `two on the same version share one download`() = runTest {
        val downloads = downloads()
        downloads.add(new("A"), sdk, home)
        runCurrent()
        val call = calls.single()
        call.onStep(InstallStep.Downloading(40, 100))
        downloads.add(new("B"), sdk, home)
        assertEquals(List(2) { PendingState.Downloading(40, 100) }, downloads.states())
        call.onStep(InstallStep.Downloading(50, 100))
        assertEquals(List(2) { PendingState.Downloading(50, 100) }, downloads.states())
        call.end.complete(Unit)
        runCurrent()
        assertEquals(1, calls.size)
        assertEquals(listOf("A", "B"), created)
    }

    @Test
    fun `one waiting behind another version shares it too`() = runTest {
        val downloads = downloads()
        downloads.add(new("A"), sdk, home)
        downloads.add(new("B", 35), sdk, home)
        downloads.add(new("C"), sdk, home)
        runCurrent()
        calls.single().end.complete(Unit)
        runCurrent()
        assertEquals(listOf("A", "C"), created)
        assertEquals(listOf("A", "B", "C"), downloads.pending.value.map { it.new.name })
    }

    @Test
    fun `the same version in another SDK is another download`() = runTest {
        val downloads = downloads()
        val otherSdk = Files.createDirectories(root.resolve("sdk2"))
        downloads.add(new("A"), sdk, home)
        downloads.add(NewAvd("B", deviceProfiles.first(), image(36, otherSdk)), otherSdk, home)
        runCurrent()
        calls.single().end.complete(Unit)
        runCurrent()
        assertEquals(listOf(image(36).dir, image(36, otherSdk).dir), calls.map { it.target })
        assertEquals(listOf("A"), created)
    }

    @Test
    fun `canceling the first of two keeps the download for the second`() = runTest {
        val downloads = downloads()
        downloads.add(new("A"), sdk, home)
        runCurrent()
        // Canceled before anything of the second has run.
        downloads.add(new("B"), sdk, home)
        downloads.cancel(downloads.key("A"))
        runCurrent()
        assertFalse(calls.single().canceled)
        calls.single().end.complete(Unit)
        runCurrent()
        assertEquals(listOf("B"), created)
    }

    @Test
    fun `canceling the only one stops it, and the next starts once it has cleaned up`() = runTest {
        val downloads = downloads()
        downloads.add(new("A"), sdk, home)
        downloads.add(new("B", 35), sdk, home)
        runCurrent()
        downloads.cancel(downloads.key("A"))
        assertEquals(listOf("B"), downloads.pending.value.map { it.new.name })
        // The same version again must not join the one that is stopping.
        downloads.add(new("C"), sdk, home)
        runCurrent()
        assertTrue(calls.single().canceled)
        assertEquals(List(2) { PendingState.Waiting }, downloads.states())
        calls.single().cleanedUp.complete(Unit)
        runCurrent()
        assertEquals(image(35).dir, calls[1].target)
        calls[1].end.complete(Unit)
        runCurrent()
        assertEquals(image(36).dir, calls[2].target)
        calls[2].end.complete(Unit)
        runCurrent()
        assertEquals(listOf("B", "C"), created)
    }

    @Test
    fun `canceling before the download began goes on with the next`() = runTest {
        val downloads = downloads()
        downloads.add(new("A"), sdk, home)
        downloads.add(new("B", 35), sdk, home)
        downloads.cancel(downloads.key("A"))
        runCurrent()
        assertEquals(image(35).dir, calls.single().target)
    }

    @Test
    fun `one canceled as its install finishes is not created`() = runTest {
        ignoresCancel = true
        val downloads = downloads()
        downloads.add(new("A"), sdk, home)
        runCurrent()
        calls.single().end.complete(Unit)
        downloads.cancel(downloads.key("A"))
        runCurrent()
        assertTrue(Files.exists(image(36).dir.resolve("system.img")))
        assertEquals(emptyList(), created)
        // The queue goes on, and finds the version there.
        downloads.add(new("B"), sdk, home)
        runCurrent()
        assertEquals(1, calls.size)
        assertEquals(listOf("B"), created)
    }

    @Test
    fun `while it is created, cancel, retry and settled do nothing`() = runTest {
        val gate = CompletableDeferred<Unit>().also { createGate = it }
        val downloads = downloads()
        downloads.add(new("A"), sdk, home)
        runCurrent()
        calls.single().end.complete(Unit)
        runCurrent()
        val key = downloads.key("A")
        downloads.cancel(key)
        downloads.retry(key)
        downloads.settled(key)
        assertEquals(listOf<PendingState>(PendingState.Creating), downloads.states())
        gate.complete(Unit)
        runCurrent()
        downloads.cancel(key)
        assertEquals("A", downloads.pending.value.single().avdId)
        assertEquals(listOf("A"), created)
    }

    @Test
    fun `a failure says why and retry starts again`() = runTest {
        val downloads = downloads()
        downloads.add(new("A"), sdk, home)
        val reasons = mapOf(
            InstallException(InstallProblem.Offline) to "Download stopped. Check your connection.",
            InstallException(InstallProblem.Damaged) to "The download was damaged. Try again.",
            InstallException(InstallProblem.DiskFull) to "The disk is full.",
            InstallException(InstallProblem.Busy) to "Another copy of Scrcpy Vwr is downloading. Try again when it finishes.",
            InstallException(InstallProblem.OtherFiles, folder = sdk.resolve(EMULATOR)) to
                "${sdk.resolve(EMULATOR)} has other files in it, so nothing is installed there.",
            InstallException(InstallProblem.Other) to "Couldn't install Android 16.",
            IOException("Something else") to "Couldn't install Android 16.",
        )
        for ((problem, reason) in reasons) {
            runCurrent()
            calls.last().onStep(InstallStep.Downloading(90, 100))
            calls.last().end.completeExceptionally(problem)
            runCurrent()
            assertEquals(listOf<PendingState>(PendingState.Failed(reason)), downloads.states())
            downloads.retry(downloads.key("A"))
            assertEquals(listOf<PendingState>(PendingState.Waiting), downloads.states())
        }
        runCurrent()
        assertEquals(reasons.size + 1, calls.size)
        calls.last().end.complete(Unit)
        runCurrent()
        assertEquals(listOf("A"), created)
    }

    @Test
    fun `a shared download that fails fails them all, and retry is for one`() = runTest {
        val downloads = downloads()
        downloads.add(new("A"), sdk, home)
        downloads.add(new("B"), sdk, home)
        downloads.add(new("C", 35), sdk, home)
        runCurrent()
        calls.single().end.completeExceptionally(InstallException(InstallProblem.Damaged))
        runCurrent()
        val failed = PendingState.Failed("The download was damaged. Try again.")
        assertEquals(listOf(failed, failed, PendingState.Waiting), downloads.states())
        assertEquals(image(35).dir, calls[1].target)
        downloads.retry(downloads.key("B"))
        downloads.cancel(downloads.key("A"))
        calls[1].end.complete(Unit)
        runCurrent()
        calls[2].end.complete(Unit)
        runCurrent()
        assertEquals(listOf("C", "B"), created)
        assertEquals(listOf("B", "C"), downloads.pending.value.map { it.new.name })
    }

    @Test
    fun `a license that can't be saved fails before any request`() = runTest {
        // A file where the folder belongs fails on every system.
        val licenses = Files.writeString(sdk.resolve("licenses"), "")
        val downloads = downloads()
        downloads.add(new("A"), sdk, home)
        runCurrent()
        assertEquals(listOf<PendingState>(PendingState.Failed("Couldn't save the license in $licenses.")), downloads.states())
        assertEquals(0, calls.size)
        Files.delete(licenses)
        downloads.retry(downloads.key("A"))
        runCurrent()
        assertEquals(1, calls.size)
    }

    @Test
    fun `a license that can't be saved doesn't hold up another SDK`() = runTest {
        Files.writeString(sdk.resolve("licenses"), "")
        val otherSdk = Files.createDirectories(root.resolve("sdk2"))
        val downloads = downloads()
        downloads.add(new("A"), sdk, home)
        downloads.add(NewAvd("B", deviceProfiles.first(), image(36, otherSdk)), otherSdk, home)
        runCurrent()
        assertEquals(image(36, otherSdk).dir, calls.single().target)
    }

    @Test
    fun `a version installed meanwhile is not downloaded`() = runTest {
        val downloads = downloads()
        downloads.add(new("A", 35), sdk, home)
        downloads.add(new("B"), sdk, home)
        runCurrent()
        putOnDisk(image(36))
        calls.single().end.complete(Unit)
        runCurrent()
        assertEquals(1, calls.size)
        assertEquals(listOf("A", "B"), created)
    }

    @Test
    fun `one deleted before the create is downloaded again on retry`() = runTest {
        val gate = CompletableDeferred<Unit>().also { createGate = it }
        val downloads = downloads()
        downloads.add(new("A"), sdk, home)
        runCurrent()
        calls.single().end.complete(Unit)
        runCurrent()
        Files.delete(image(36).dir.resolve("system.img"))
        gate.complete(Unit)
        runCurrent()
        assertEquals(
            listOf<PendingState>(PendingState.Failed("Android 16 is no longer on this computer.")),
            downloads.states(),
        )
        downloads.retry(downloads.key("A"))
        runCurrent()
        calls[1].end.complete(Unit)
        runCurrent()
        assertEquals(listOf("A"), created)
    }

    @Test
    fun `leftovers are deleted once for each SDK, before its first install`() = runTest {
        val downloads = downloads()
        repeat(2) { downloads.deleteLeftovers(sdk) }
        assertEquals(emptyList(), cleaned)
        assertEquals(0, downloads.cleanups.value)
        runCurrent()
        assertEquals(listOf(sdk), cleaned)
        assertEquals(1, downloads.cleanups.value, "there were some")
        val otherSdk = Files.createDirectories(root.resolve("sdk2"))
        downloads.add(new("A"), sdk, home)
        runCurrent()
        calls.single().end.complete(Unit)
        downloads.add(NewAvd("B", deviceProfiles.first(), image(36, otherSdk)), otherSdk, home)
        runCurrent()
        assertEquals(listOf(sdk, otherSdk), cleaned)
        assertEquals(1, downloads.cleanups.value, "there were none")
        assertEquals(2, calls.size)
    }

    /** No test here collects [EmulatorDownloads.pending], but this one says so. */
    @Test
    fun `it goes on without a collector`() = runTest {
        val downloads = downloads()
        downloads.add(new("A"), sdk, home)
        runCurrent()
        calls.single().end.complete(Unit)
        runCurrent()
        assertEquals(listOf("A"), created)
    }

    /** On real threads, where a cancel can land between any two steps. */
    @Test
    fun `a canceled one is never created, whenever the cancel comes`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val wrong = ConcurrentLinkedQueue<String>()
        lateinit var downloads: EmulatorDownloads
        downloads = EmulatorDownloads(
            scope = scope,
            installPackage = { _, _, _, _, onStep -> onStep(InstallStep.Unpacking) },
            cleanSdk = { false },
            startAvd = { _, _, _ -> error("not reached") },
            whileNoneStarts = { it() },
            awaitDeletes = {},
            isRunning = { false },
            processAlive = alive,
            createAvd = { new, _ ->
                // Creating can't be canceled, so one that is created is always listed as that.
                if (downloads.pending.value.none { it.new.name == new.name && it.state == PendingState.Creating }) wrong += new.name
                Result.success(Avd(new.name, new.name, 36, "16", AvdKind.Phone, home.resolve(new.name)))
            },
        )
        try {
            withContext(Dispatchers.Default) {
                List(300) { i ->
                    launch {
                        downloads.add(new("A$i", 30 + i % 3), sdk, home)
                        val key = downloads.key("A$i")
                        if (i % 2 == 0) downloads.cancel(key)
                    }
                }.joinAll()
                // Every one that is still listed ends, so the queue never stalls.
                downloads.pending.first { all -> all.all { it.avdId != null } }
            }
        } finally {
            scope.cancel()
        }
        assertEquals(emptyList(), wrong.toList())
        assertTrue(downloads.pending.value.size >= 150)
    }

    private fun tool(path: String, size: Long = 100, license: License = this.license) =
        RemotePackage(path, Revision(37, 3, 10), path, license, "https://dl.google.com/$path.zip", size, "", null, "")

    private val platformTools = tool(PLATFORM_TOOLS, size = 10)
    private val emulator = tool(EMULATOR, size = 400)
    private val tools = listOf(platformTools, emulator)
    private val pixel = Avd("Pixel", "Pixel 9", 36, "16", AvdKind.Phone, home.resolve("Pixel.avd"))

    private fun putTool(pkg: RemotePackage) {
        Files.writeString(Files.createDirectories(sdk.resolve(pkg.path)).resolve(pkg.path), "content")
    }

    /** One that is there, but has to be replaced. */
    private fun putOldEmulator() {
        putTool(emulator)
        outdated += EMULATOR
    }

    private fun TestScope.finishCall(index: Int = calls.lastIndex) {
        calls[index].end.complete(Unit)
        runCurrent()
    }

    private fun EmulatorDownloads.installing() = installing.value[pixel.id]

    @Test
    fun `the tools come before the version, and one bar covers them all`() = runTest {
        val downloads = downloads()
        val seen = mutableListOf<PendingState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            downloads.pending.collect { all -> all.singleOrNull()?.let { seen += it.state } }
        }
        downloads.add(new("A"), sdk, home, tools)
        runCurrent()
        for (size in listOf(10L, 400L, 100L)) {
            calls.last().onStep(InstallStep.Downloading(size / 2, size))
            calls.last().onStep(InstallStep.Downloading(size, size))
            calls.last().onStep(InstallStep.Unpacking)
            finishCall()
        }
        assertEquals(listOf(sdk.resolve(PLATFORM_TOOLS), sdk.resolve(EMULATOR), image(36).dir), calls.map { it.target })
        assertEquals(
            listOf(
                PendingState.Waiting,
                PendingState.Downloading(5, 510), PendingState.Downloading(10, 510), PendingState.Unpacking(tool = true),
                PendingState.Downloading(10, 510),
                PendingState.Downloading(210, 510), PendingState.Downloading(410, 510), PendingState.Unpacking(tool = true),
                PendingState.Downloading(410, 510),
                PendingState.Downloading(460, 510), PendingState.Downloading(510, 510), PendingState.Unpacking(),
                PendingState.Creating,
            ),
            seen.distinctUntilChanged(),
        )
        assertEquals(listOf("A"), created)
    }

    private fun <T> List<T>.distinctUntilChanged() = filterIndexed { i, it -> i == 0 || it != this[i - 1] }

    @Test
    fun `an installed version still gets the tools first`() = runTest {
        val downloads = downloads()
        val image = image(36, installed = true).also(::putOnDisk)
        downloads.add(NewAvd("A", deviceProfiles.first(), image), sdk, home, listOf(emulator))
        runCurrent()
        assertEquals(sdk.resolve(EMULATOR), calls.single().target)
        assertEquals(emptyList(), created)
        finishCall()
        assertEquals(1, calls.size)
        assertEquals(listOf("A"), created)
    }

    @Test
    fun `two that need the same tool share it, and canceling one leaves it for the other`() = runTest {
        val downloads = downloads()
        downloads.add(new("A"), sdk, home, listOf(emulator))
        downloads.add(new("B", 35), sdk, home, listOf(emulator))
        runCurrent()
        calls.single().onStep(InstallStep.Downloading(40, 400))
        assertEquals(List(2) { PendingState.Downloading(40, 500) }, downloads.states())
        downloads.cancel(downloads.key("A"))
        runCurrent()
        assertFalse(calls.single().canceled)
        finishCall()
        assertEquals(listOf(sdk.resolve(EMULATOR), image(35).dir), calls.map { it.target })
        finishCall()
        assertEquals(listOf("B"), created)
    }

    @Test
    fun `one that waits for a turn after a shared tool says so`() = runTest {
        val downloads = downloads()
        downloads.add(new("A"), sdk, home, listOf(emulator))
        downloads.add(new("B", 35), sdk, home, listOf(emulator))
        runCurrent()
        finishCall()
        assertEquals(listOf(PendingState.Downloading(400, 500), PendingState.Waiting), downloads.states())
        finishCall()
        calls.last().onStep(InstallStep.Downloading(1, 100))
        assertEquals(PendingState.Downloading(401, 500), downloads.states().last())
    }

    @Test
    fun `the version that another one downloads counts, whatever comes first`() = runTest {
        val downloads = downloads()
        downloads.add(new("A"), sdk, home)
        runCurrent()
        downloads.add(new("B"), sdk, home, listOf(emulator))
        calls.single().onStep(InstallStep.Downloading(40, 100))
        assertEquals(listOf(PendingState.Downloading(40, 100), PendingState.Downloading(40, 500)), downloads.states())
        finishCall()
        assertEquals(sdk.resolve(EMULATOR), calls.last().target)
        assertEquals(PendingState.Downloading(100, 500), downloads.states().last())
        finishCall()
        assertEquals(2, calls.size)
        assertEquals(listOf("A", "B"), created)
    }

    @Test
    fun `a tool that turned out to be there counts as downloaded`() = runTest {
        putTool(platformTools)
        val downloads = downloads()
        downloads.add(new("A"), sdk, home, tools)
        runCurrent()
        assertEquals(sdk.resolve(EMULATOR), calls.single().target)
        calls.single().onStep(InstallStep.Downloading(1, 400))
        assertEquals(PendingState.Downloading(11, 510), downloads.states().single())
    }

    @Test
    fun `after a failed version, retry leaves the tools alone`() = runTest {
        val downloads = downloads()
        downloads.add(new("A"), sdk, home, tools)
        runCurrent()
        finishCall()
        finishCall()
        calls.last().onStep(InstallStep.Downloading(90, 100))
        calls.last().end.completeExceptionally(InstallException(InstallProblem.Offline))
        runCurrent()
        assertEquals(PendingState.Failed("Download stopped. Check your connection."), downloads.states().single())
        downloads.retry(downloads.key("A"))
        runCurrent()
        assertEquals(listOf(image(36).dir, image(36).dir), calls.drop(2).map { it.target })
        calls.last().onStep(InstallStep.Downloading(1, 100))
        assertEquals(PendingState.Downloading(1, 100), downloads.states().single())
        finishCall()
        assertEquals(listOf("A"), created)
    }

    @Test
    fun `canceling the version leaves the tools for the next`() = runTest {
        val downloads = downloads()
        downloads.add(new("A"), sdk, home, tools)
        runCurrent()
        finishCall()
        finishCall()
        calls.last().cleanedUp.complete(Unit)
        downloads.cancel(downloads.key("A"))
        runCurrent()
        assertTrue(calls.last().canceled)
        downloads.add(new("B"), sdk, home, tools)
        runCurrent()
        assertEquals(image(36).dir, calls[3].target)
        assertEquals(4, calls.size)
    }

    @Test
    fun `a tool that fails is called the emulator, unless there is more to say`() = runTest {
        val reasons = mapOf(
            InstallException(InstallProblem.Other) to "Couldn't install Android Emulator.",
            IOException("Something else") to "Couldn't install Android Emulator.",
            InstallException(InstallProblem.DiskFull) to "The disk is full.",
        )
        val downloads = downloads()
        downloads.add(new("A"), sdk, home, tools)
        for (tool in tools) {
            for ((problem, reason) in reasons) {
                runCurrent()
                assertEquals(sdk.resolve(tool.path), calls.last().target)
                calls.last().end.completeExceptionally(problem)
                runCurrent()
                assertEquals(PendingState.Failed(reason), downloads.states().single())
                downloads.retry(downloads.key("A"))
            }
            runCurrent()
            finishCall()
        }
    }

    @Test
    fun `every license is saved before the first download`() = runTest {
        val others = listOf(License("android-sdk-arm-dbt-license", "Other terms"), License("android-sdk-preview-license", "More terms"))
        val downloads = downloads()
        downloads.add(new("A"), sdk, home, listOf(tool(PLATFORM_TOOLS, license = others[0]), tool(EMULATOR, license = others[1])))
        val saved = mutableListOf<Boolean>()
        onCall = { (others + license).mapTo(saved) { isAccepted(it, sdk) } }
        runCurrent()
        assertEquals(sdk.resolve(PLATFORM_TOOLS), calls.single().target)
        assertEquals(List(3) { true }, saved)
    }

    @Test
    fun `an update waits until no emulator runs, and is put in place while none can start`() = runTest {
        putOldEmulator()
        running = listOf(true, true, false)
        val downloads = downloads()
        downloads.add(new("A"), sdk, home, listOf(emulator))
        runCurrent()
        calls.last().onStep(InstallStep.Downloading(400, 400))
        assertEquals(0, checks, "only once it is ready to be put in place")
        finishCall()
        assertEquals(PendingState.WaitingForStop, downloads.states().single())
        downloads.add(new("B", 35), sdk, home, listOf(emulator))
        assertEquals(List(2) { PendingState.WaitingForStop }, downloads.states(), "one that joins says so too")
        advanceTimeBy(2_000)
        assertEquals(1, checks)
        runCurrent()
        assertEquals(2, checks)
        assertEquals(emptyList(), replaced)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(listOf(EMULATOR to true), replaced)
        assertEquals(4, checks, "once more while none can start")
        assertFalse(startsRefused)
        assertEquals(image(36).dir, calls.last().target)
    }

    @Test
    fun `an update looks again as soon as an emulator stops`() = runTest {
        putOldEmulator()
        alive.value = setOf("X", "Y")
        running = listOf(true)
        val downloads = downloads()
        downloads.add(new("A"), sdk, home, listOf(emulator))
        runCurrent()
        finishCall()
        alive.value = setOf("X", "Y", "Z")
        runCurrent()
        assertEquals(1, checks, "one that starts changes nothing")
        running = listOf(false)
        alive.value = setOf("X", "Z")
        runCurrent()
        assertEquals(0, testScheduler.currentTime)
        assertEquals(listOf(EMULATOR to true), replaced)
    }

    @Test
    fun `an emulator that started just before the update is waited for`() = runTest {
        putOldEmulator()
        // The first check sees none, the one while starts are refused does.
        running = listOf(false, true, false)
        val downloads = downloads()
        downloads.add(new("A"), sdk, home, listOf(emulator))
        runCurrent()
        finishCall()
        assertEquals(2, checks)
        assertEquals(emptyList(), replaced)
        assertFalse(startsRefused, "others can start while it waits")
        assertEquals(PendingState.WaitingForStop, downloads.states().single())
        advanceTimeBy(2_001)
        assertEquals(listOf(EMULATOR to true), replaced)
    }

    @Test
    fun `an update that waits can be canceled`() = runTest {
        putOldEmulator()
        running = listOf(true)
        val downloads = downloads()
        downloads.add(new("A"), sdk, home, listOf(emulator))
        runCurrent()
        finishCall()
        assertEquals(PendingState.WaitingForStop, downloads.cancel(downloads.key("A")))
        running = listOf(false)
        advanceTimeBy(10_000)
        assertEquals(1, checks)
        assertEquals(emptyList(), replaced)
        downloads.add(new("B", 35), sdk, home)
        runCurrent()
        assertEquals(image(35).dir, calls.last().target)
    }

    @Test
    fun `platform-tools are replaced while an emulator runs`() = runTest {
        putTool(platformTools)
        outdated += PLATFORM_TOOLS
        running = listOf(true)
        val downloads = downloads()
        downloads.add(new("A"), sdk, home, listOf(platformTools))
        runCurrent()
        finishCall()
        assertEquals(listOf(PLATFORM_TOOLS to false), replaced)
        assertEquals(0, checks)
    }

    @Test
    fun `installed tools start the emulator that needs them, once`() = runTest {
        val downloads = downloads()
        downloads.installTools(pixel, sdk, tools, cold = true)
        assertEquals(PendingState.Waiting, downloads.installing())
        // A second click.
        downloads.installTools(pixel, sdk, tools, cold = false)
        runCurrent()
        calls.last().onStep(InstallStep.Downloading(5, 10))
        assertEquals(PendingState.Downloading(5, 410), downloads.installing())
        assertEquals(emptyList(), downloads.pending.value)
        finishCall()
        assertEquals(emptyList(), started)
        finishCall()
        assertEquals(listOf("Pixel sdk cold"), started)
        assertEquals(emptyMap(), downloads.installing.value)
        assertEquals(2, calls.size)
    }

    @Test
    fun `a canceled install of tools starts nothing`() = runTest {
        ignoresCancel = true
        val downloads = downloads()
        downloads.installTools(pixel, sdk, listOf(emulator), cold = false)
        runCurrent()
        // Too late to stop the install, but not the start.
        calls.single().end.complete(Unit)
        assertEquals(PendingState.Waiting, downloads.cancelInstall(pixel.id))
        runCurrent()
        assertTrue(Files.exists(sdk.resolve(EMULATOR).resolve(EMULATOR)))
        assertEquals(emptyList(), started)
        assertEquals(emptyMap(), downloads.installing.value)
        assertEquals(null, downloads.cancelInstall(pixel.id))
    }

    @Test
    fun `failed tools stay listed until they are retried, asked for again or canceled`() = runTest {
        val downloads = downloads()
        val failed = PendingState.Failed("The disk is full.")
        fun fail() {
            calls.last().end.completeExceptionally(InstallException(InstallProblem.DiskFull))
            runCurrent()
            assertEquals(failed, downloads.installing())
        }
        downloads.installTools(pixel, sdk, tools, cold = false)
        runCurrent()
        finishCall()
        fail()
        downloads.retryInstall(pixel.id)
        runCurrent()
        assertEquals(sdk.resolve(EMULATOR), calls[2].target)
        fail()
        downloads.installTools(pixel, sdk, listOf(emulator), cold = true)
        assertEquals(PendingState.Waiting, downloads.installing())
        runCurrent()
        fail()
        assertEquals(failed, downloads.cancelInstall(pixel.id))
        assertEquals(emptyMap(), downloads.installing.value)
        downloads.installTools(pixel, sdk, listOf(emulator), cold = true)
        runCurrent()
        finishCall()
        assertEquals(listOf("Pixel sdk cold"), started)
    }

    @Test
    fun `without an emulator nothing starts, and retry gets all of the tools again`() = runTest {
        val downloads = downloads()
        downloads.installTools(pixel, sdk, listOf(platformTools), cold = false)
        runCurrent()
        finishCall()
        assertEquals(PendingState.Failed("Couldn't install Android Emulator."), downloads.installing())
        assertEquals(emptyList(), started)
        Files.delete(sdk.resolve(PLATFORM_TOOLS).resolve(PLATFORM_TOOLS))
        putTool(emulator)
        downloads.retryInstall(pixel.id)
        runCurrent()
        assertEquals(2, calls.size)
        finishCall()
        assertEquals(listOf("Pixel sdk"), started)
    }

    @Test
    fun `another SDK drops its installs of tools, but only names the new emulators`() = runTest {
        val downloads = downloads()
        val otherSdk = Files.createDirectories(root.resolve("sdk2"))
        downloads.installTools(pixel, sdk, tools, cold = false)
        downloads.add(new("A"), sdk, home, tools)
        runCurrent()
        calls.single().cleanedUp.complete(Unit)
        assertEquals(emptyList(), downloads.keepOnly(sdk))
        assertEquals(setOf(pixel.id), downloads.installing.value.keys)
        assertEquals(listOf("A"), downloads.keepOnly(otherSdk).map { it.new.name })
        assertEquals(emptyMap(), downloads.installing.value)
        runCurrent()
        assertTrue(calls.single().canceled)
        assertEquals(emptyList(), started)
    }

    /** On real threads, like the one above for new emulators. */
    @Test
    fun `an emulator is started once, unless its cancel came first`() = runTest {
        putTool(emulator)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val starts = ConcurrentLinkedQueue<String>()
        val canceled = ConcurrentLinkedQueue<String>()
        val downloads = EmulatorDownloads(
            scope = scope,
            installPackage = { _, _, _, _, onStep -> onStep(InstallStep.Unpacking) },
            cleanSdk = { false },
            createAvd = { _, _ -> error("not reached") },
            startAvd = { avd, _, _ -> starts += avd.id },
            whileNoneStarts = { it() },
            awaitDeletes = {},
            isRunning = { false },
            processAlive = alive,
            os = OpenPlatform.Mac,
        )
        try {
            withContext(Dispatchers.Default) {
                List(300) { i ->
                    launch {
                        val avd = pixel.copy(id = "A$i")
                        downloads.installTools(avd, sdk, tools.take(1 + i % 2), cold = false)
                        if (i % 3 == 0) yield()
                        if (i % 2 == 0 && downloads.cancelInstall(avd.id) != null) canceled += avd.id
                    }
                }.joinAll()
                downloads.installing.first { it.isEmpty() }
            }
        } finally {
            scope.cancel()
        }
        assertEquals((0 until 300).map { "A$it" }.toSet() - canceled.toSet(), starts.toSet())
        assertEquals(starts.toSet().size, starts.size)
    }
}
