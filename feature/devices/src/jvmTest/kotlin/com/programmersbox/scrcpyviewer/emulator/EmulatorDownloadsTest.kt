package com.programmersbox.scrcpyviewer.emulator

import com.programmersbox.scrcpyviewer.emulator.packages.InstallException
import com.programmersbox.scrcpyviewer.emulator.packages.InstallProblem
import com.programmersbox.scrcpyviewer.emulator.packages.InstallStep
import com.programmersbox.scrcpyviewer.emulator.packages.License
import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.emulator.packages.Revision
import com.programmersbox.scrcpyviewer.emulator.packages.isAccepted
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.coroutines.EmptyCoroutineContext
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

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

    private suspend fun install(pkg: RemotePackage, target: Path, onStep: (InstallStep) -> Unit) {
        if (Files.exists(target.resolve("system.img"))) return
        val call = Call(pkg, target, onStep).also { calls += it }
        try {
            if (ignoresCancel) withContext(NonCancellable) { call.end.await() } else call.end.await()
        } catch (e: Exception) {
            call.canceled = !call.end.isCompleted
            if (call.canceled) withContext(NonCancellable) { call.cleanedUp.await() }
            throw e
        }
        Files.createDirectories(target)
        Files.writeString(target.resolve("system.img"), "image")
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
        installVersion = { pkg, _, target, onStep -> install(pkg, target, onStep) },
        cleanSdk = { cleaned.add(it) },
        createAvd = { new, _ -> create(new) },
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
        assertEquals(listOf<PendingState>(PendingState.Unpacking), downloads.states())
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
        runCurrent()
        assertEquals(listOf(sdk), cleaned)
        val otherSdk = Files.createDirectories(root.resolve("sdk2"))
        downloads.add(new("A"), sdk, home)
        runCurrent()
        calls.single().end.complete(Unit)
        downloads.add(NewAvd("B", deviceProfiles.first(), image(36, otherSdk)), otherSdk, home)
        runCurrent()
        assertEquals(listOf(sdk, otherSdk), cleaned)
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
            installVersion = { _, _, _, onStep -> onStep(InstallStep.Unpacking) },
            cleanSdk = {},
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
}
