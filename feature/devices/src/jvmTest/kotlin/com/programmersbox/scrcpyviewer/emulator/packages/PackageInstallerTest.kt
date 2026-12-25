package com.programmersbox.scrcpyviewer.emulator.packages

import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.emulator.deleteTree
import com.programmersbox.scrcpyviewer.emulator.installedImages
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.close
import io.ktor.utils.io.writeFully
import java.io.IOException
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AccessDeniedException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.io.path.name
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope

class PackageInstallerTest {
    private val properties = "SystemImage.TagId=google_apis\nSystemImage.TagDisplay=Google APIs\n"
    private val goodZip = zipOf(
        "arm64-v8a/" to "",
        "arm64-v8a/system.img" to "the system",
        "arm64-v8a/source.properties" to properties,
        "arm64-v8a/data/app/x" to "x",
    )
    private val requests = AtomicInteger()

    /** What was forced to disk, with its size at that time. */
    private val forced: MutableMap<Path, Long> = ConcurrentHashMap<Path, Long>()
    private val plenty: (Path) -> Long = { Long.MAX_VALUE }
    private val realMove: (Path, Path) -> Unit = { from, to -> Files.move(from, to) }

    /** An SDK with something of everything in it. [incomplete] adds what a stopped install left at the target. */
    private fun newSdk(incomplete: Boolean = false): Path {
        val sdk = Files.createTempDirectory("installer").resolve("sdk")
        write(sdk, "platform-tools/${program(PLATFORM_TOOLS)}", "adb")
        write(sdk, "platform-tools/${secondProgram(PLATFORM_TOOLS)}", "fastboot")
        write(sdk, "system-images/android-34/default/arm64-v8a/system.img", "older")
        Files.createDirectories(sdk.resolve("licenses").resolve("empty"))
        if (incomplete) {
            write(sdk, "system-images/android-36/google_apis/arm64-v8a/system.img", "half")
            Files.createDirectories(target(sdk).resolve("data"))
        }
        return sdk
    }

    private fun write(root: Path, path: String, text: String) {
        val file = path.split('/').fold(root) { dir, name -> dir.resolve(name) }
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }

    private fun target(sdk: Path): Path =
        sdk.resolve("system-images").resolve("android-36").resolve("google_apis").resolve("arm64-v8a")

    private fun writeInstalled(dir: Path) {
        for (name in listOf("system.img", "source.properties", "package.xml")) write(dir, name, "Studio's")
    }

    private fun pkg(zip: ByteArray = goodZip, size: Int = zip.size): RemotePackage {
        val sha1 = MessageDigest.getInstance("SHA-1").digest(zip).toHexString()
        val list = packageList(remotePackage(size = "$size", sha1 = sha1))
        return parsePackageList(list, sdkListUrl("google_apis"), OpenPlatform.Mac).single()
    }

    private fun installer(
        freeSpace: (Path) -> Long = plenty,
        move: (Path, Path) -> Unit = realMove,
        wait: (Long) -> Unit = {},
        beforeWrite: (Path) -> Unit = {},
        os: OpenPlatform = OpenPlatform.current(),
        answer: suspend MockRequestHandleScope.() -> HttpResponseData = { respond(goodZip) },
    ): PackageInstaller = PackageInstaller(
        HttpClient(MockEngine { requests.incrementAndGet(); answer() }),
        freeSpace,
        object : Disk() {
            override fun write(file: Path, channel: FileChannel, bytes: ByteBuffer) {
                beforeWrite(file)
                super.write(file, channel, bytes)
            }

            override fun force(path: Path, channel: FileChannel) {
                super.force(path, channel)
                forced[path] = if (Files.isDirectory(path)) -1 else Files.size(path)
            }

            override fun move(from: Path, to: Path) = move.invoke(from, to)

            override fun pause(millis: Long) = wait.invoke(millis)
        },
        os,
    )

    /** Everything in [sdk] but our own folder, with contents: equal trees mean nothing changed. */
    private fun tree(sdk: Path): Map<String, String> = Files.walk(sdk).use { s ->
        s.toList().filterNot { it.startsWith(sdk.resolve(".scrcpy-vwr")) }.associate {
            val content = if (Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS)) Files.readAllBytes(it).toHexString() else "-"
            sdk.relativize(it).joinToString("/") to content
        }
    }

    private fun ours(sdk: Path): List<String> {
        val home = sdk.resolve(".scrcpy-vwr")
        if (!Files.exists(home)) return emptyList()
        return Files.list(home).use { s -> s.map { it.fileName.toString() }.toList() }
    }

    private fun assertNoInstallFolder(sdk: Path, case: String = "") = assertEquals(emptyList(), ours(sdk) - "lock", case)

    /** Installing fails with [problem] and changes nothing, whether or not something incomplete is in the way. */
    private fun fails(
        problem: InstallProblem,
        case: String = "",
        pkg: RemotePackage = pkg(),
        installer: () -> PackageInstaller,
    ) = runBlocking {
        for (incomplete in listOf(false, true)) {
            val sdk = newSdk(incomplete)
            val before = tree(sdk)
            val e = assertFailsWith<InstallException>(case) { installer().install(pkg, sdk, target(sdk)) {} }
            assertEquals(problem, e.problem, "$case: ${e.cause}")
            assertEquals(before, tree(sdk), case)
            assertNoInstallFolder(sdk, case)
        }
    }

    @Test
    fun `a package is installed`() = runBlocking {
        val sdk = newSdk()
        val before = tree(sdk)
        val steps = CopyOnWriteArrayList<InstallStep>()
        installer().install(pkg(), sdk, target(sdk)) { steps += it }

        assertEquals("the system", Files.readString(target(sdk).resolve("system.img")))
        assertEquals("x", Files.readString(target(sdk).resolve("data").resolve("app").resolve("x")))
        assertEquals(packageXml(pkg()), Files.readString(target(sdk).resolve("package.xml")))
        assertTrue(installedImages(sdk, listOf("arm64-v8a")).any { it.dir == target(sdk) && it.tagDisplay == "Google APIs" })
        assertNoInstallFolder(sdk)
        assertEquals(before, tree(sdk).filterKeys { it in before })

        assertEquals(InstallStep.Unpacking, steps.last())
        val size = goodZip.size.toLong()
        assertEquals(InstallStep.Downloading(size, size), steps[steps.size - 2])
    }

    @Test
    fun `an SDK folder that isn't there yet is made`() = runBlocking {
        val sdk = Files.createTempDirectory("installer").resolve("new").resolve("sdk")
        installer().install(pkg(), sdk, target(sdk)) {}
        assertTrue(Files.exists(target(sdk).resolve("package.xml")))
    }

    @Test
    fun `an installed one is left alone, without a request`() = runBlocking {
        val sdk = newSdk()
        writeInstalled(target(sdk))
        val before = tree(sdk)
        installer().install(pkg(), sdk, target(sdk)) {}
        assertEquals(before, tree(sdk))
        // An old tool may have written no package.xml, and the app lists it all the same.
        Files.delete(target(sdk).resolve("package.xml"))
        installer().install(pkg(), sdk, target(sdk)) {}
        assertEquals(0, requests.get())
        assertEquals(emptyList(), ours(sdk))
    }

    @Test
    fun `progress is smooth but not too often`() = runBlocking {
        val sdk = newSdk()
        val steps = CopyOnWriteArrayList<Long>()
        val body = ByteChannel()
        val zip = zipOf(
            "arm64-v8a/system.img" to "s",
            "arm64-v8a/source.properties" to properties,
            "arm64-v8a/x" to (1..20_000).joinToString(),
        )
        val start = System.nanoTime()
        val writer = launch(Dispatchers.IO) {
            for (part in zip.toList().chunked(100)) {
                body.writeFully(part.toByteArray())
                body.flush()
            }
            body.flushAndClose()
        }
        installer { respond(body) }.install(pkg(zip), sdk, target(sdk)) { if (it is InstallStep.Downloading) steps += it.bytes }
        writer.join()
        val tenths = (System.nanoTime() - start) / 100_000_000
        assertEquals(zip.size.toLong(), steps.last())
        assertEquals(steps.distinct().sorted(), steps.toList())
        assertTrue(steps.size <= tenths + 2, "${steps.size} in $tenths tenths of a second")
    }

    @Test
    fun `a wrong or cut body is damaged`() {
        val page = "<html>Sign in to the network</html>"
        val changed = goodZip.copyOf().also { it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
        fails(InstallProblem.Damaged, "a wrong hash") { installer { respond(changed) } }
        fails(InstallProblem.Damaged, "a short body") { installer { respond(ByteReadChannel(goodZip.copyOf(goodZip.size - 1))) } }
        fails(InstallProblem.Damaged, "a longer body") { installer { respond(ByteReadChannel(goodZip + 1)) } }
        fails(InstallProblem.Damaged, "an empty body") { installer { respond(ByteReadChannel(ByteArray(0))) } }
        fails(InstallProblem.Damaged, "a login page") { installer { respond(page) } }
        val pageBytes = page.encodeToByteArray()
        fails(InstallProblem.Other, "a page as listed", pkg(pageBytes)) { installer { respond(pageBytes) } }
    }

    @Test
    fun `a zip that came whole but isn't an image doesn't ask for another download`() {
        val zips = mapOf(
            "no source.properties" to zipOf("arm64-v8a/system.img" to "s"),
            "no system.img" to zipOf("arm64-v8a/source.properties" to properties),
            "a folder for a file" to zipOf("arm64-v8a/system.img/" to "", "arm64-v8a/source.properties" to properties),
            "an entry outside" to zipOf("arm64-v8a/system.img" to "s", "arm64-v8a/source.properties" to properties, "../../../x" to "x"),
            "a file twice" to zipOf("arm64-v8a/x" to "x", "arm64-v8a/x/y" to "y"),
        )
        for ((case, zip) in zips) fails(InstallProblem.Other, case, pkg(zip)) { installer { respond(zip) } }
    }

    @Test
    fun `an answer that isn't the file`() {
        fails(InstallProblem.Other, "404") { installer { respond("", HttpStatusCode.NotFound) } }
        for (status in listOf(407, 502, 503, 511)) {
            fails(InstallProblem.Offline, "$status") { installer { respond("<html>", HttpStatusCode(status, "")) } }
        }
    }

    @Test
    fun `a dropped connection is offline`() {
        fails(InstallProblem.Offline, "no such host") { installer { throw UnknownHostException("dl.google.com") } }
        // A login page in between can't show Google's certificate.
        fails(InstallProblem.Offline, "a wrong certificate") { installer { throw CertificateException("No trusted certificate") } }
        fails(InstallProblem.Offline, "a reset") {
            installer {
                val body = ByteChannel()
                body.writeFully(goodZip.copyOf(20))
                body.flush()
                body.close(IOException("Connection reset"))
                respond(body)
            }
        }
        fails(InstallProblem.Offline, "less than the server announced") {
            installer {
                respond(ByteReadChannel(goodZip.copyOf(20)), headers = headersOf(HttpHeaders.ContentLength, "${goodZip.size}"))
            }
        }
    }

    /** Such a channel says that the body ended, and doesn't throw. Without an announced size nothing else tells. */
    @Test
    fun `a connection lost between two reads is offline`() = runBlocking {
        val sdk = newSdk()
        val body = ByteChannel()
        body.writeFully(goodZip.copyOf(20))
        body.flush()
        val e = assertFailsWith<InstallException> {
            installer { respond(body) }.install(pkg(), sdk, target(sdk)) {
                body.close(IOException("Connection reset"))
                // The client passes it on from another thread. Too short a wait can only make this test miss the bug.
                Thread.sleep(100)
            }
        }
        assertEquals(InstallProblem.Offline, e.problem, "${e.cause}")
        assertNoInstallFolder(sdk)
    }

    @Test
    fun `a full disk`() {
        val size = goodZip.size.toLong()
        fails(InstallProblem.DiskFull, "before the download") { installer(freeSpace = { size * 3 - 1 }) }
        assertEquals(0, requests.get())
        fails(InstallProblem.DiskFull, "after it") {
            val asked = AtomicInteger()
            installer(freeSpace = { if (asked.getAndIncrement() == 0) Long.MAX_VALUE else 5 })
        }
        assertTrue(isDiskFull(IOException("There is not enough space on the disk")))
    }

    @Test
    fun `a disk that fills up on the way`() {
        for (file in listOf("image.zip", "system.img", "package.xml")) {
            fails(InstallProblem.DiskFull, "$file, in English") {
                installer(beforeWrite = { if (it.endsWith(file)) throw IOException("No space left on device") })
            }
            fails(InstallProblem.DiskFull, "$file, in another language") {
                val free = AtomicLong(Long.MAX_VALUE)
                installer(
                    freeSpace = { free.get() },
                    beforeWrite = {
                        if (it.endsWith(file)) {
                            free.set(1_000_000)
                            throw IOException("Espace insuffisant sur le disque")
                        }
                    },
                )
            }
            fails(InstallProblem.Other, "$file, another reason") {
                installer(beforeWrite = { if (it.endsWith(file)) throw IOException("Input/output error") })
            }
        }
    }

    @Test
    fun `a free space that can't be read doesn't block`() = runBlocking {
        val sdk = newSdk()
        installer(freeSpace = { throw IOException("no such thing here") }).install(pkg(), sdk, target(sdk)) {}
        assertTrue(Files.exists(target(sdk).resolve("package.xml")))
    }

    @Test
    fun `the space needed`() {
        val image = RemotePackage("system-images;android-36;google_apis;x86_64", Revision(1), "", License("l", ""), "", 1_000_000_000, "", null, "")
        val tool = image.copy(path = EMULATOR, size = 100_000_000)
        assertEquals(3_400_000_000L + 4L * 1024 * 1024 * 1024, spaceNeeded(listOf(image, tool)))
    }

    /** Installs into SDKs with and without something incomplete, and [cancels] it on the way. */
    private fun canceled(
        installer: () -> PackageInstaller,
        cancels: suspend (install: Deferred<Unit>, steps: CompletableDeferred<Unit>) -> Unit,
        at: (InstallStep) -> Boolean,
    ) = runBlocking {
        for (incomplete in listOf(false, true)) {
            val sdk = newSdk(incomplete)
            val before = tree(sdk)
            supervisorScope {
                val reached = CompletableDeferred<Unit>()
                lateinit var install: Deferred<Unit>
                install = async(Dispatchers.Default, CoroutineStart.LAZY) {
                    installer().install(pkg(), sdk, target(sdk)) {
                        if (at(it)) {
                            reached.complete(Unit)
                            if (it == InstallStep.Unpacking) install.cancel()
                        }
                    }
                }
                install.start()
                cancels(install, reached)
                assertFailsWith<CancellationException> { install.await() }
            }
            assertEquals(before, tree(sdk))
            assertNoInstallFolder(sdk)
        }
    }

    @Test
    fun `a cancel while downloading`() = canceled(
        installer = {
            installer {
                // A connection that sends some and then hangs.
                val body = ByteChannel()
                body.writeFully(goodZip.copyOf(20))
                body.flush()
                respond(body)
            }
        },
        cancels = { install, reached ->
            reached.await()
            install.cancel()
        },
        at = { it is InstallStep.Downloading },
    )

    @Test
    fun `a cancel while unpacking`() = canceled(
        installer = { installer() },
        cancels = { _, _ -> },
        at = { it == InstallStep.Unpacking },
    )

    @Test
    fun `a cancel in the middle of a file`() = runBlocking {
        val zip = zipOf("arm64-v8a/system.img" to "x".repeat(2_000_000), "arm64-v8a/source.properties" to properties)
        for (incomplete in listOf(false, true)) {
            val sdk = newSdk(incomplete)
            val before = tree(sdk)
            val writes = AtomicInteger()
            supervisorScope {
                lateinit var install: Deferred<Unit>
                val installer = installer(
                    beforeWrite = { if (it.endsWith("system.img") && writes.incrementAndGet() == 3) install.cancel() },
                ) { respond(zip) }
                install = async(Dispatchers.Default, CoroutineStart.LAZY) { installer.install(pkg(zip), sdk, target(sdk)) {} }
                assertFailsWith<CancellationException> { install.await() }
            }
            assertEquals(3, writes.get())
            assertEquals(before, tree(sdk))
            assertNoInstallFolder(sdk)
        }
    }

    @Test
    fun `everything is on disk before the move`() = runBlocking {
        val sdk = newSdk()
        val missing = CopyOnWriteArrayList<String>()
        installer(move = { from, to ->
            // Windows can't force a folder.
            missing += Files.walk(from).use { it.toList() }
                .filterNot { if (Files.isDirectory(it)) Os.isWindows || it in forced else forced[it] == Files.size(it) }
                .map { "${from.relativize(it)}" }
            realMove(from, to)
        }).install(pkg(), sdk, target(sdk)) {}
        assertEquals(emptyList(), missing)
        if (!Os.isWindows) assertTrue(target(sdk).parent in forced)
    }

    @Test
    fun `a version a power cut emptied is not taken for installed`() = runBlocking {
        for (empty in listOf("system.img", "source.properties", "package.xml")) {
            val sdk = newSdk()
            writeInstalled(target(sdk))
            write(target(sdk), empty, "")
            installer().install(pkg(), sdk, target(sdk)) {}
            assertEquals("the system", Files.readString(target(sdk).resolve("system.img")), empty)
            assertEquals(properties, Files.readString(target(sdk).resolve("source.properties")), empty)
            assertEquals(packageXml(pkg()), Files.readString(target(sdk).resolve("package.xml")), empty)
        }
    }

    @Test
    fun `a folder in use for a moment is tried again`() = runBlocking {
        val sdk = newSdk(incomplete = true)
        val tries = AtomicInteger()
        val waits = AtomicInteger()
        // Every move works the third time: the old folder's, the new one's, and the old one's again before it is deleted.
        val busy = { from: Path, to: Path ->
            when (tries.incrementAndGet() % 3) {
                1 -> throw AccessDeniedException("$from")
                2 -> throw FileSystemException("$from", "$to", "in use by another process")
                else -> realMove(from, to)
            }
        }
        installer(move = busy, wait = { waits.incrementAndGet() }).install(pkg(), sdk, target(sdk)) {}
        assertEquals("the system", Files.readString(target(sdk).resolve("system.img")))
        assertEquals(9 to 6, tries.get() to waits.get())
        assertNoInstallFolder(sdk)
    }

    @Test
    fun `a folder that stays in use gives up, and the old one is put back with the same patience`() = runBlocking {
        val sdk = newSdk(incomplete = true)
        val before = tree(sdk)
        val back = AtomicInteger()
        val waited = AtomicLong()
        val installer = installer(
            move = { from, to ->
                if ("unpacked" in from.map { "$it" }) throw AccessDeniedException("$from")
                if (to == target(sdk) && back.incrementAndGet() < 3) throw AccessDeniedException("$from")
                realMove(from, to)
            },
            wait = { waited.addAndGet(it) },
        )
        val e = assertFailsWith<InstallException> { installer.install(pkg(), sdk, target(sdk)) {} }
        assertEquals(InstallProblem.Other, e.problem)
        assertTrue(waited.get() in 2_000..10_000, "$waited ms")
        assertEquals(3, back.get())
        assertEquals(before, tree(sdk))
        assertNoInstallFolder(sdk)
    }

    @Test
    fun `a move onto something that is there isn't tried again`() = runBlocking {
        val sdk = newSdk()
        val waits = AtomicInteger()
        val installer = installer(
            move = { _, to ->
                write(to, "half", "Studio's")
                throw AccessDeniedException("$to")
            },
            wait = { waits.incrementAndGet() },
        )
        assertFailsWith<InstallException> { installer.install(pkg(), sdk, target(sdk)) {} }
        assertEquals(0, waits.get())
        assertEquals("Studio's", Files.readString(target(sdk).resolve("half")))
    }

    @Test
    fun `a cancel while waiting for a folder in use puts everything back`() = runBlocking {
        for (incomplete in listOf(false, true)) {
            val sdk = newSdk(incomplete)
            val before = tree(sdk)
            val waits = AtomicInteger()
            supervisorScope {
                lateinit var install: Deferred<Unit>
                val installer = installer(
                    move = { from, to -> if ("unpacked" in from.map { "$it" }) throw AccessDeniedException("$from") else realMove(from, to) },
                    wait = { if (waits.incrementAndGet() == 3) install.cancel() },
                )
                install = async(Dispatchers.Default, CoroutineStart.LAZY) { installer.install(pkg(), sdk, target(sdk)) {} }
                assertFailsWith<CancellationException> { install.await() }
            }
            assertEquals(3, waits.get())
            assertEquals(before, tree(sdk))
            assertNoInstallFolder(sdk)
        }
    }

    @Test
    fun `an install deletes leftovers before it looks at the free space`() = runBlocking {
        val sdk = newSdk()
        val leftover = sdk.resolve(".scrcpy-vwr").resolve("install-${UUID.randomUUID()}")
        write(leftover, "image.zip", "half")
        installer(freeSpace = { if (Files.exists(leftover)) 0 else Long.MAX_VALUE }).install(pkg(), sdk, target(sdk)) {}
        assertTrue(Files.exists(target(sdk).resolve("package.xml")))
        assertNoInstallFolder(sdk)
    }

    @Test
    fun `a lock held for a moment is waited for`() = runBlocking {
        val sdk = newSdk()
        LockHolder(sdk).use { other ->
            assertTrue(other.gotIt)
            val waited = AtomicLong()
            val e = assertFailsWith<InstallException> {
                installer(wait = { waited.addAndGet(it) }).install(pkg(), sdk, target(sdk)) {}
            }
            assertEquals(InstallProblem.Busy, e.problem)
            assertEquals(2_000, waited.get())
            installer(wait = { other.close() }).install(pkg(), sdk, target(sdk)) {}
        }
        assertTrue(Files.exists(target(sdk).resolve("package.xml")))
    }

    @Test
    fun `what the lock's holder installed is not downloaded again`() = runBlocking {
        val sdk = newSdk()
        LockHolder(sdk).use { other ->
            installer(wait = {
                writeInstalled(target(sdk))
                other.close()
            }).install(pkg(), sdk, target(sdk)) {}
        }
        assertEquals(0, requests.get())
        assertEquals("Studio's", Files.readString(target(sdk).resolve("system.img")))
    }

    @Test
    fun `a failed move`() = fails(InstallProblem.Other) {
        // The first move of the new files fails; the old ones may go and come back.
        installer(move = { from, to -> if ("unpacked" in from.map { "$it" }) throw IOException("in use") else realMove(from, to) })
    }

    @Test
    fun `a folder that isn't a complete install is replaced`() = runBlocking {
        val sdk = newSdk(incomplete = true)
        installer().install(pkg(), sdk, target(sdk)) {}
        assertEquals("the system", Files.readString(target(sdk).resolve("system.img")))
        assertEquals(listOf("app"), Files.list(target(sdk).resolve("data")).use { s -> s.map { "${it.fileName}" }.toList() })
        assertNoInstallFolder(sdk)
    }

    @Test
    fun `what can't be put back is kept, and put back the next time`() = runBlocking {
        val sdk = newSdk(incomplete = true)
        val before = tree(sdk)
        val moves = AtomicInteger()
        val broken = installer(move = { from, to -> if (moves.getAndIncrement() == 0) realMove(from, to) else throw IOException("in use") })
        assertFailsWith<InstallException> { broken.install(pkg(), sdk, target(sdk)) {} }
        assertTrue(!Files.exists(target(sdk)))
        installer().deleteLeftovers(sdk)
        assertEquals(before, tree(sdk))
        assertNoInstallFolder(sdk)
    }

    @Test
    fun `an install that appeared meanwhile is kept`() = runBlocking {
        val studios = mapOf("system.img" to "Studio's", "source.properties" to "Studio's", "package.xml" to "Studio's")
        fun contents(sdk: Path) = Files.list(target(sdk)).use { s -> s.toList().associate { "${it.fileName}" to Files.readString(it) } }

        val whileUnpacking = newSdk()
        installer().install(pkg(), whileUnpacking, target(whileUnpacking)) {
            if (it == InstallStep.Unpacking) writeInstalled(target(whileUnpacking))
        }
        assertEquals(studios, contents(whileUnpacking))
        assertNoInstallFolder(whileUnpacking)

        val lastMoment = newSdk()
        installer(move = { from, to ->
            writeInstalled(to)
            realMove(from, to)
        }).install(pkg(), lastMoment, target(lastMoment)) {}
        assertEquals(studios, contents(lastMoment))
        assertNoInstallFolder(lastMoment)
    }

    @Test
    fun `only the package's own folder is a target`() = runBlocking {
        val sdk = newSdk()
        val before = tree(sdk)
        val others = listOf(
            sdk,
            target(sdk).parent,
            target(sdk).resolveSibling("x86_64"),
            target(sdk).resolve("..").resolve("arm64-v8a"),
            sdk.resolveSibling("arm64-v8a"),
        )
        for (other in others) {
            assertEquals(InstallProblem.Other, assertFailsWith<InstallException> { installer().install(pkg(), sdk, other) {} }.problem)
        }
        val outside = pkg().copy(path = "system-images;..;..;x")
        val there = sdk.resolve("system-images").resolve("..").resolve("..").resolve("x")
        assertFailsWith<InstallException> { installer().install(outside, sdk, there) {} }
        assertEquals(0, requests.get())
        assertEquals(before, tree(sdk))
        assertEquals(emptyList(), ours(sdk))
    }

    @Test
    fun `links are refused before the download`() = runBlocking {
        val places = listOf<(Path) -> Path>(
            { it.resolve(".scrcpy-vwr") },
            { target(it).parent.parent.parent },
            { target(it).parent.parent },
            { target(it).parent },
            { target(it) },
        )
        for (place in places) {
            val sdk = Files.createDirectories(Files.createTempDirectory("installer").resolve("sdk"))
            val elsewhere = Files.createDirectories(sdk.resolveSibling("elsewhere"))
            Files.createDirectories(place(sdk).parent)
            // Windows without the right to make links.
            if (runCatching { Files.createSymbolicLink(place(sdk), elsewhere) }.isFailure) return@runBlocking
            assertFailsWith<InstallException> { installer().install(pkg(), sdk, target(sdk)) {} }
            installer().deleteLeftovers(sdk)
            assertEquals(0, requests.get())
            assertEquals(emptyList(), Files.list(elsewhere).use { it.toList() })
        }
    }

    @Test
    fun `a second installer is busy, and doesn't end the first one's lock`() = runBlocking {
        val sdk = newSdk()
        val body = ByteChannel()
        body.writeFully(goodZip.copyOf(20))
        body.flush()
        val reached = CompletableDeferred<Unit>()
        val first = async(Dispatchers.IO) {
            installer { respond(body) }.install(pkg(), sdk, target(sdk)) { reached.complete(Unit) }
        }
        reached.await()
        val e = assertFailsWith<InstallException> { installer().install(pkg(), sdk, target(sdk)) {} }
        assertEquals(InstallProblem.Busy, e.problem)
        installer().deleteLeftovers(sdk)
        assertEquals(1, (ours(sdk) - "lock").size)
        LockHolder(sdk).use { assertTrue(!it.gotIt) }
        body.writeFully(goodZip, 20, goodZip.size)
        body.flushAndClose()
        first.await()
        assertTrue(Files.exists(target(sdk).resolve("package.xml")))
        LockHolder(sdk).use { assertTrue(it.gotIt) }
    }

    @Test
    fun `another copy of the app is respected`() {
        runBlocking {
            val sdk = newSdk()
            val leftover = "install-${UUID.randomUUID()}"
            write(sdk, ".scrcpy-vwr/$leftover/image.zip", "half")
            write(sdk, ".scrcpy-vwr/$leftover/unpacked/arm64-v8a/system.img", "half")
            write(sdk, ".scrcpy-vwr/notes/keep.txt", "not ours")
            write(sdk, ".scrcpy-vwr/install-notes/keep.txt", "not ours")
            val before = tree(sdk)
            val all = setOf("lock", leftover, "notes", "install-notes")
            LockHolder(sdk).use {
                assertTrue(it.gotIt)
                val e = assertFailsWith<InstallException> { installer().install(pkg(), sdk, target(sdk)) {} }
                assertEquals(InstallProblem.Busy, e.problem)
                installer().deleteLeftovers(sdk)
                assertEquals(all, ours(sdk).toSet())
            }
            installer().deleteLeftovers(sdk)
            assertEquals(all - leftover, ours(sdk).toSet())
            assertEquals(before, tree(sdk))
        }
    }

    @Test
    fun `an SDK we never touched gets nothing from looking for leftovers`() {
        val sdk = newSdk()
        assertTrue(!installer().deleteLeftovers(sdk))
        assertTrue(!installer().deleteLeftovers(sdk.resolveSibling("missing")))
        assertEquals(emptyList(), ours(sdk))
        assertTrue(!Files.exists(sdk.resolveSibling("missing")))
    }

    private val here = OpenPlatform.current()
    private val toolNames = listOf(EMULATOR, PLATFORM_TOOLS)

    private fun program(tool: String, os: OpenPlatform = here): String =
        (if (tool == EMULATOR) "emulator" else "adb") + if (os == OpenPlatform.Windows) ".exe" else ""

    private fun toolZip(tool: String, top: String = tool, os: OpenPlatform = here, mode: Int = 0b111_101_101): ByteArray {
        val name = "$top/${program(tool, os)}"
        return zipOf("$top/source.properties" to "Pkg.Revision=37.3.10\n", name to "new", "$top/lib/x" to "x").withModes(name to mode)
    }

    private fun toolPkg(tool: String, zip: ByteArray = toolZip(tool)): RemotePackage =
        pkg(zip).copy(path = tool, revision = Revision(37, 3, 10))

    private fun writeTool(sdk: Path, tool: String, revision: String, text: String = "old") {
        write(sdk, "$tool/source.properties", "Pkg.Revision=$revision\n")
        write(sdk, "$tool/${program(tool)}", text)
        write(sdk, "$tool/${secondProgram(tool)}", text)
        write(sdk, "$tool/only-in-$text", text)
    }

    /** Another one of Google's, which tells a folder without its source.properties from the user's own. */
    private fun secondProgram(tool: String): String =
        (if (tool == EMULATOR) "emulator-check" else "fastboot") + if (Os.isWindows) ".exe" else ""

    private fun toolText(sdk: Path, tool: String): String = Files.readString(sdk.resolve(tool).resolve(program(tool)))

    private val notAsked: suspend (suspend () -> Unit) -> Unit = { error("Nothing installed is replaced") }

    private fun isNew(path: Path) = "unpacked" in path.map { "$it" }

    @Test
    fun `a tool is installed in an SDK that isn't there yet`() = runBlocking {
        for (tool in toolNames) {
            val sdk = Files.createTempDirectory("installer").resolve("new").resolve("sdk")
            val zip = toolZip(tool)
            installer { respond(zip) }.install(toolPkg(tool), sdk, sdk.resolve(tool), notAsked) {}
            assertEquals("new", toolText(sdk, tool))
            assertTrue(Files.isExecutable(sdk.resolve(tool).resolve(program(tool))), tool)
            assertEquals(packageXml(toolPkg(tool)), Files.readString(sdk.resolve(tool).resolve("package.xml")))
            assertEquals(Revision(37, 3, 10), installedRevision(sdk, tool))
            assertEquals(setOf("platforms", tool, ".scrcpy-vwr"), Files.list(sdk).use { s -> s.map { it.name }.toList().toSet() })
            assertNoInstallFolder(sdk)
        }
    }

    @Test
    fun `a tool is known by its program and its revision`() {
        for (os in OpenPlatform.entries) for (tool in toolNames) {
            val sdk = Files.createTempDirectory("installer")
            val complete = mapOf("source.properties" to "A=b\nPkg.Revision=36.5\n", program(tool, os) to "x")
            for ((name, text) in complete) write(sdk, "$tool/$name", text)
            assertEquals(Revision(36, 5), installedRevision(sdk, tool, os))
            write(sdk, "$tool/source.properties", "Pkg.Revision=37.1.2 rc1\r\n")
            assertEquals(Revision(37, 1, 2), installedRevision(sdk, tool, os))
            write(sdk, "$tool/source.properties", "Pkg.Revision=new\n")
            assertEquals(null, installedRevision(sdk, tool, os))
            for (name in complete.keys) {
                for ((other, text) in complete) write(sdk, "$tool/$other", text)
                write(sdk, "$tool/$name", "")
                assertEquals(null, installedRevision(sdk, tool, os), "$name is empty")
                Files.delete(sdk.resolve(tool).resolve(name))
                assertEquals(null, installedRevision(sdk, tool, os), "no $name")
            }
        }
    }

    @Test
    fun `Windows gets the exe`() = runBlocking {
        val sdk = Files.createTempDirectory("installer")
        // Its zips are made on Windows, and say nothing about modes.
        val zip = toolZip(EMULATOR, os = OpenPlatform.Windows, mode = 0)
        installer(os = OpenPlatform.Windows) { respond(zip) }.install(toolPkg(EMULATOR, zip), sdk, sdk.resolve(EMULATOR)) {}
        assertEquals("new", Files.readString(sdk.resolve(EMULATOR).resolve("emulator.exe")))
    }

    @Test
    fun `a tool that is as new or newer is left alone, without a request`() = runBlocking {
        for (tool in toolNames) for (revision in listOf("37.3.10", "37.3.11", "38.0")) {
            val sdk = newSdk()
            writeTool(sdk, tool, revision)
            val before = tree(sdk)
            installer().install(toolPkg(tool), sdk, sdk.resolve(tool), notAsked) {}
            assertEquals(before, tree(sdk))
            assertEquals(emptyList(), ours(sdk))
        }
        assertEquals(0, requests.get())
    }

    @Test
    fun `an older tool is replaced once the caller says so`() = runBlocking {
        // One with a revision that can't be read works all the same, so it isn't replaced behind anyone's back.
        for (tool in toolNames) for (revision in listOf("37.3.9", "36.5", "unknown")) {
            val sdk = newSdk()
            writeTool(sdk, tool, revision)
            val before = tree(sdk)
            val asked = AtomicInteger()
            val zip = toolZip(tool)
            installer { respond(zip) }.install(toolPkg(tool), sdk, sdk.resolve(tool), beforeReplace = { move ->
                asked.incrementAndGet()
                assertEquals(before, tree(sdk))
                val ready = sdk.resolve(".scrcpy-vwr").resolve((ours(sdk) - "lock").single()).resolve("unpacked").resolve(tool)
                assertTrue(Files.exists(ready.resolve("package.xml")))
                LockHolder(sdk).use { assertTrue(!it.gotIt) }
                move()
                assertEquals("new", toolText(sdk, tool))
            }) {}
            assertEquals(1, asked.get())
            assertTrue(!Files.exists(sdk.resolve(tool).resolve("only-in-old")))
            assertEquals(before.filterKeys { !it.startsWith(tool) }, tree(sdk).filterKeys { !it.startsWith(tool) && it != "platforms" })
            assertNoInstallFolder(sdk)
        }
    }

    @Test
    fun `an incomplete tool is replaced once the caller says so`() = runBlocking {
        for (tool in toolNames) for (name in listOf(program(tool), "source.properties")) for (empty in listOf(false, true)) {
            val sdk = newSdk()
            writeTool(sdk, tool, "38.0")
            if (empty) write(sdk, "$tool/$name", "") else Files.delete(sdk.resolve(tool).resolve(name))
            val zip = toolZip(tool)
            val asked = AtomicInteger()
            installer { respond(zip) }.install(toolPkg(tool), sdk, sdk.resolve(tool), beforeReplace = { move ->
                asked.incrementAndGet()
                assertTrue(Files.exists(sdk.resolve(tool).resolve("only-in-old")))
                move()
            }) {}
            assertEquals(1, asked.get())
            assertEquals("new", toolText(sdk, tool))
            assertTrue(!Files.exists(sdk.resolve(tool).resolve("only-in-old")))
            assertNoInstallFolder(sdk)
        }
    }

    /** What the user can have in a folder that is called like a tool. Some even have a file called like its program. */
    private fun ownFiles(tool: String) = listOf(
        listOf("src/main.c"),
        listOf(program(tool), "README.md"),
        listOf("source.properties"),
        listOf("package.xml"),
    )

    @Test
    fun `a folder of the user's own is never replaced`() = runBlocking {
        for (tool in toolNames) for (files in ownFiles(tool)) {
            val zip = toolZip(tool)
            val home = Files.createTempDirectory("installer").resolve("code")
            for (file in files) write(home, "$tool/$file", "mine=1\n")
            val before = tree(home)
            val e = assertFailsWith<InstallException> {
                installer { respond(zip) }.install(toolPkg(tool), home, home.resolve(tool), notAsked) {}
            }
            assertEquals(InstallProblem.OtherFiles, e.problem, "$files")
            assertEquals(home.resolve(tool), e.folder)
            assertEquals(0, requests.get(), "refused before the download")
            assertEquals(before, tree(home))
            assertTrue(!Files.exists(home.resolve(".scrcpy-vwr")))
        }
        val sdk = newSdk()
        write(target(sdk), "notes.txt", "mine")
        val before = tree(sdk)
        val e = assertFailsWith<InstallException> { installer().install(pkg(), sdk, target(sdk)) {} }
        assertEquals(InstallProblem.OtherFiles to target(sdk), e.problem to e.folder)
        assertEquals(0, requests.get())
        assertEquals(before, tree(sdk))
    }

    @Test
    fun `a folder of the user's own that appears during the download is never replaced`() = runBlocking {
        for (tool in toolNames) {
            val sdk = newSdk().also { deleteTree(it.resolve(PLATFORM_TOOLS)) }
            val zip = toolZip(tool)
            val e = assertFailsWith<InstallException> {
                installer { respond(zip) }.install(toolPkg(tool), sdk, sdk.resolve(tool)) {
                    if (it == InstallStep.Unpacking) write(sdk, "$tool/src/main.c", "mine")
                }
            }
            assertEquals(InstallProblem.OtherFiles, e.problem)
            assertEquals("mine", Files.readString(sdk.resolve(tool).resolve("src").resolve("main.c")))
            assertNoInstallFolder(sdk)
        }
        val sdk = newSdk()
        assertFailsWith<InstallException> {
            installer().install(pkg(), sdk, target(sdk)) {
                if (it == InstallStep.Unpacking) write(target(sdk), "notes.txt", "mine")
            }
        }
        assertEquals("mine", Files.readString(target(sdk).resolve("notes.txt")))
    }

    @Test
    fun `an empty folder is replaced, whatever the desktop left in it`() = runBlocking {
        for (tool in toolNames) for (files in listOf(emptyList(), listOf(".DS_Store", "desktop.ini", "Thumbs.db"))) {
            val sdk = Files.createTempDirectory("installer").resolve("sdk")
            Files.createDirectories(sdk.resolve(tool))
            for (file in files) write(sdk, "$tool/$file", "x")
            val zip = toolZip(tool)
            installer { respond(zip) }.install(toolPkg(tool), sdk, sdk.resolve(tool)) {}
            assertEquals("new", toolText(sdk, tool))
            assertNoInstallFolder(sdk)
        }
    }

    @Test
    fun `files of the user's own that were moved aside are not deleted`() {
        val sdk = newSdk()
        writeTool(sdk, EMULATOR, "37.0")
        val aside = ".scrcpy-vwr/install-${UUID.randomUUID()}/previous/$EMULATOR/src/main.c"
        write(sdk, aside, "mine")
        installer().deleteLeftovers(sdk)
        assertEquals("mine", Files.readString(aside.split('/').fold(sdk) { dir, name -> dir.resolve(name) }))
    }

    /** Installing [zip] over an older [tool] fails, and leaves that one as it was. */
    private fun keepsOld(
        tool: String,
        case: String,
        zip: ByteArray = toolZip(tool),
        beforeReplace: suspend (suspend () -> Unit) -> Unit = { it() },
        move: (Path, Path) -> Unit = realMove,
    ) = runBlocking {
        val sdk = newSdk()
        writeTool(sdk, tool, "36.5")
        val before = tree(sdk)
        val e = assertFailsWith<InstallException>(case) {
            installer(move = move) { respond(zip) }.install(toolPkg(tool, zip), sdk, sdk.resolve(tool), beforeReplace) {}
        }
        assertEquals(InstallProblem.Other, e.problem, "$case: ${e.cause}")
        assertEquals(before, tree(sdk), case)
        assertNoInstallFolder(sdk, case)
    }

    @Test
    fun `a zip that isn't the tool is refused, and never asks to replace`() {
        val asked = AtomicInteger()
        for (tool in toolNames) {
            val zips = mapOf(
                "another top folder" to toolZip(tool, top = "tools"),
                "no program" to zipOf("$tool/source.properties" to "Pkg.Revision=37.3.10"),
                "no source.properties" to zipOf("$tool/${program(tool)}" to "new").withModes("$tool/${program(tool)}" to 0b111_101_101),
                "a program that can't be run" to toolZip(tool, mode = 0b110_100_100),
            )
            for ((case, zip) in zips) {
                if (Os.isWindows && case == "a program that can't be run") continue
                keepsOld(tool, case, zip, beforeReplace = { move ->
                    asked.incrementAndGet()
                    move()
                })
            }
        }
        assertEquals(0, asked.get())
    }

    @Test
    fun `a tool that can't be moved in puts the old one back before the caller goes on`() {
        for (tool in toolNames) {
            var after: String? = null
            lateinit var root: Path
            keepsOld(
                tool, "the second move fails",
                beforeReplace = { move ->
                    try {
                        move()
                    } finally {
                        after = toolText(root, tool)
                    }
                },
                move = { from, to ->
                    if (isNew(from)) throw IOException("in use")
                    if (from.name == tool && from.parent.name == "sdk") root = from.parent
                    realMove(from, to)
                },
            )
            assertEquals("old", after)
            keepsOld(tool, "the first move fails", move = { _, _ -> throw IOException("in use") })
        }
    }

    @Test
    fun `a caller that never moves gets a failure`() {
        keepsOld(EMULATOR, "not moved", beforeReplace = {})
        keepsOld(EMULATOR, "a failure of the caller's own", beforeReplace = { error("broken") })
    }

    /** An SDK as an app leaves it that was killed after the old [tool] was moved aside. */
    private suspend fun killedHalfway(tool: String): Pair<Path, Map<String, String>> {
        val sdk = newSdk()
        writeTool(sdk, tool, "36.5")
        Files.createDirectories(sdk.resolve("platforms"))
        val before = tree(sdk)
        val moves = AtomicInteger()
        val zip = toolZip(tool)
        val killed = installer(move = { from, to -> if (moves.getAndIncrement() == 0) realMove(from, to) else throw IOException("killed") }) {
            respond(zip)
        }
        assertFailsWith<InstallException> { killed.install(toolPkg(tool), sdk, sdk.resolve(tool)) {} }
        assertTrue(!Files.exists(sdk.resolve(tool)))
        return sdk to before
    }

    @Test
    fun `an app killed between the two moves puts the old tool back the next time`() = runBlocking {
        for (tool in toolNames) {
            val (sdk, before) = killedHalfway(tool)
            installer().deleteLeftovers(sdk)
            assertEquals(before, tree(sdk))
            assertNoInstallFolder(sdk)

            // The next install does it too, and then needs no download when that one will do.
            val (again, old) = killedHalfway(tool)
            requests.set(0)
            installer().install(toolPkg(tool).copy(revision = Revision(36, 5)), again, again.resolve(tool), notAsked) {}
            assertEquals(old, tree(again))
            assertEquals(0, requests.get())
        }
    }

    /** Copies of the SDK as an app leaves it that is killed before or after each move of an update that goes well. */
    private suspend fun killedAtEachMove(tool: String): List<Pair<String, Path>> {
        val sdk = newSdk()
        writeTool(sdk, tool, "36.5")
        val copies = mutableListOf<Pair<String, Path>>()
        fun keep(moment: String) {
            val copy = Files.createTempDirectory("killed").resolve("sdk")
            // But the lock, which Windows doesn't let anyone read while it is held.
            for (from in Files.walk(sdk).use { it.toList() }) {
                if (from.name != "lock") Files.copy(from, copy.resolve(sdk.relativize(from)))
            }
            copies += moment to copy
        }
        val zip = toolZip(tool)
        installer(move = { from, to ->
            keep("before ${to.name}")
            realMove(from, to)
            keep("after ${to.name}")
        }) { respond(zip) }.install(toolPkg(tool), sdk, sdk.resolve(tool)) {}
        assertNoInstallFolder(sdk)
        return copies
    }

    @Test
    fun `an app killed at any moment of an update leaves the old tool or the new one`() = runBlocking {
        for (tool in toolNames) {
            val copies = killedAtEachMove(tool)
            assertEquals(6, copies.size, "moved aside, moved in, renamed")
            val expected = listOf("old", "old", "old", "new", "new", "new")
            for ((copy, text) in copies.zip(expected)) {
                val (moment, sdk) = copy
                assertTrue(installer().deleteLeftovers(sdk), moment)
                assertEquals(text, toolText(sdk, tool), moment)
                assertNoInstallFolder(sdk, moment)
            }
        }
    }

    @Test
    fun `what is left of a replaced tool is never put back`() = runBlocking {
        for (tool in toolNames) {
            val (_, sdk) = killedAtEachMove(tool).last()
            // The delete had begun, and the user removes the new one before the next start.
            val replaced = sdk.resolve(".scrcpy-vwr").resolve((ours(sdk) - "lock").single()).resolve("replaced").resolve(tool)
            Files.delete(replaced.resolve(program(tool)))
            deleteTree(sdk.resolve(tool))
            installer().deleteLeftovers(sdk)
            assertTrue(!Files.exists(sdk.resolve(tool)))
            assertNoInstallFolder(sdk)
        }
    }

    @Test
    fun `an old tool isn't put back over another one`() = runBlocking {
        val (complete) = killedHalfway(EMULATOR)
        writeTool(complete, EMULATOR, "37.0", "Studio's")
        val before = tree(complete)
        installer().deleteLeftovers(complete)
        assertEquals(before, tree(complete))
        assertNoInstallFolder(complete)

        // Maybe Android Studio is still at it. The old one waits until that is done or gone.
        val (half, old) = killedHalfway(EMULATOR)
        write(half, "$EMULATOR/lib/x", "half")
        installer().deleteLeftovers(half)
        assertEquals("half", Files.readString(half.resolve(EMULATOR).resolve("lib").resolve("x")))
        Files.walk(half.resolve(EMULATOR)).use { it.toList() }.asReversed().forEach(Files::delete)
        installer().deleteLeftovers(half)
        assertEquals(old, tree(half))
    }

    @Test
    fun `a cancel while the caller waits leaves the old tool`() = runBlocking {
        for (tool in toolNames) {
            val sdk = newSdk()
            writeTool(sdk, tool, "36.5")
            val before = tree(sdk)
            val waiting = CompletableDeferred<Unit>()
            val zip = toolZip(tool)
            supervisorScope {
                val install = async(Dispatchers.Default) {
                    installer { respond(zip) }.install(toolPkg(tool), sdk, sdk.resolve(tool), beforeReplace = {
                        waiting.complete(Unit)
                        awaitCancellation()
                    }) {}
                }
                // One that ends without asking must fail this test, not hang it.
                install.invokeOnCompletion { waiting.complete(Unit) }
                waiting.await()
                install.cancel()
                assertFailsWith<CancellationException> { install.await() }
            }
            assertEquals(before, tree(sdk))
            assertNoInstallFolder(sdk)
            LockHolder(sdk).use { assertTrue(it.gotIt) }
        }
    }

    @Test
    fun `a tool that appears meanwhile is kept when it is new enough`() = runBlocking {
        for ((revision, kept) in mapOf("38.0" to "Studio's", "37.3.10" to "Studio's", "37.0" to "new")) {
            val waiting = newSdk()
            writeTool(waiting, EMULATOR, "36.5")
            val zip = toolZip(EMULATOR)
            installer { respond(zip) }.install(toolPkg(EMULATOR), waiting, waiting.resolve(EMULATOR), beforeReplace = { move ->
                writeTool(waiting, EMULATOR, revision, "Studio's")
                move()
            }) {}
            assertEquals(kept, toolText(waiting, EMULATOR), revision)
            assertNoInstallFolder(waiting)

            val unpacking = newSdk()
            val asked = AtomicInteger()
            installer { respond(zip) }.install(toolPkg(EMULATOR), unpacking, unpacking.resolve(EMULATOR), beforeReplace = { move ->
                asked.incrementAndGet()
                move()
            }) { if (it == InstallStep.Unpacking) writeTool(unpacking, EMULATOR, revision, "Studio's") }
            assertEquals(kept, toolText(unpacking, EMULATOR), revision)
            assertEquals(if (kept == "new") 1 else 0, asked.get())
            assertNoInstallFolder(unpacking)
        }
    }

    @Test
    fun `a tool needs 4 times its zip`() = runBlocking {
        for (tool in toolNames) {
            val sdk = newSdk()
            val zip = toolZip(tool)
            val before = tree(sdk)
            val full = installer(freeSpace = { 4L * zip.size - 1 }) { respond(zip) }
            val e = assertFailsWith<InstallException> { full.install(toolPkg(tool), sdk, sdk.resolve(tool)) {} }
            assertEquals(InstallProblem.DiskFull, e.problem)
            assertEquals(0, requests.get())
            assertEquals(before, tree(sdk))
            installer(freeSpace = { 4L * zip.size }) { respond(zip) }.install(toolPkg(tool), sdk, sdk.resolve(tool)) {}
            assertEquals("new", toolText(sdk, tool))
            requests.set(0)
        }
    }

    @Test
    fun `platforms that are there stay as they are`() = runBlocking {
        val zip = toolZip(PLATFORM_TOOLS)
        val sdk = newSdk()
        write(sdk, "platforms/android-36/android.jar", "jar")
        installer { respond(zip) }.install(toolPkg(PLATFORM_TOOLS), sdk, sdk.resolve(PLATFORM_TOOLS)) {}
        assertEquals("jar", Files.readString(sdk.resolve("platforms").resolve("android-36").resolve("android.jar")))
    }

    @Test
    fun `a failure in an SDK this install made leaves no more than the lock`() = runBlocking {
        val packages = toolNames.associateWith { toolPkg(it) to toolZip(it) } + ("image" to (pkg() to goodZip))
        for ((name, made) in packages) {
            val (pkg, zip) = made
            val sdk = Files.createTempDirectory("installer").resolve("sdk")
            val target = if (name == "image") target(sdk) else sdk.resolve(name)
            val broken = installer(move = { _, _ -> throw IOException("in use") }) { respond(zip) }
            assertFailsWith<InstallException> { broken.install(pkg, sdk, target) {} }
            assertEquals(listOf(".scrcpy-vwr"), Files.list(sdk).use { s -> s.map { it.name }.toList() }, name)
            assertEquals(listOf("lock"), ours(sdk), name)
        }
    }

    @Test
    fun `an SDK that can't be made leaves no empty folders`() = runBlocking {
        val temp = Files.createTempDirectory("installer")
        val sdk = temp.resolve("Android").resolve("too long".repeat(50))
        assertFailsWith<InstallException> { installer().install(toolPkg(EMULATOR), sdk, sdk.resolve(EMULATOR)) {} }
        assertEquals(emptyList(), Files.list(temp).use { it.toList() })
        // One that was there stays, empty or not.
        val there = Files.createDirectories(temp.resolve("there"))
        val inIt = there.resolve("too long".repeat(50))
        assertFailsWith<InstallException> { installer().install(toolPkg(EMULATOR), inIt, inIt.resolve(EMULATOR)) {} }
        assertTrue(Files.exists(there))
        assertEquals(0, requests.get())
    }

    @Test
    fun `a tool only goes in its own folder, and never through a link`() = runBlocking {
        val sdk = newSdk()
        for (other in listOf(sdk, sdk.resolve(PLATFORM_TOOLS), sdk.resolve("emulator2"), sdk.resolveSibling(EMULATOR))) {
            assertFailsWith<InstallException> { installer().install(toolPkg(EMULATOR), sdk, other) {} }
        }
        assertFailsWith<InstallException> { installer().install(toolPkg("build-tools"), sdk, sdk.resolve("build-tools")) {} }
        writeTool(sdk.resolveSibling("elsewhere"), EMULATOR, "36.5")
        val before = tree(sdk.resolveSibling("elsewhere"))
        val link = runCatching { Files.createSymbolicLink(sdk.resolve(EMULATOR), sdk.resolveSibling("elsewhere").resolve(EMULATOR)) }
        if (link.isSuccess) {
            assertFailsWith<InstallException> { installer().install(toolPkg(EMULATOR), sdk, sdk.resolve(EMULATOR)) {} }
            assertEquals(before, tree(sdk.resolveSibling("elsewhere")))
        }
        assertEquals(0, requests.get())
        assertEquals(emptyList(), ours(sdk))
    }
}
