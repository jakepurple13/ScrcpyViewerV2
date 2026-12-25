package com.programmersbox.scrcpyviewer.emulator.packages

import com.programmersbox.scrcpyviewer.Os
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
        write(sdk, "platform-tools/adb", "adb")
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
        assertEquals(3L * 1_000_000_000 + 4L * 1024 * 1024 * 1024, spaceNeeded(1_000_000_000))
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
        // Every move works the third time: the old folder's and the new one's.
        val busy = { from: Path, to: Path ->
            when (tries.incrementAndGet() % 3) {
                1 -> throw AccessDeniedException("$from")
                2 -> throw FileSystemException("$from", "$to", "in use by another process")
                else -> realMove(from, to)
            }
        }
        installer(move = busy, wait = { waits.incrementAndGet() }).install(pkg(), sdk, target(sdk)) {}
        assertEquals("the system", Files.readString(target(sdk).resolve("system.img")))
        assertEquals(6 to 4, tries.get() to waits.get())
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
        installer().deleteLeftovers(sdk)
        installer().deleteLeftovers(sdk.resolveSibling("missing"))
        assertEquals(emptyList(), ours(sdk))
        assertTrue(!Files.exists(sdk.resolveSibling("missing")))
    }
}
