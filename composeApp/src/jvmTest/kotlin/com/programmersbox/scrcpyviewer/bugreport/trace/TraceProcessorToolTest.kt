package com.programmersbox.scrcpyviewer.bugreport.trace

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpStatusCode
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.writeFully
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.exists
import kotlin.io.path.isRegularFile
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TraceProcessorToolTest {
    private val payload = ByteArray(300_000) { (it * 31 % 251).toByte() }
    private val root: Path = Files.createTempDirectory("tps")
    private val dir: Path = root.resolve("trace_processor")

    @AfterTest fun deleteTempDir() {
        root.toFile().deleteRecursively()
    }

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun build(bytes: ByteArray = payload, size: Long = bytes.size.toLong(), hash: String = sha(bytes)) =
        ToolBuild(TraceProcessorManifest.VERSION, ToolPlatform.MacArm64, "https://tools.invalid/tps", size, hash)

    private fun tool(
        build: ToolBuild? = build(),
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = { respond(payload, HttpStatusCode.OK) },
    ) = TraceProcessorTool(HttpClient(MockEngine(handler)), dir, build).also { runBlocking { it.initialScan.join() } }

    private fun filesUnder(path: Path): List<Path> =
        if (!path.exists()) emptyList() else Files.walk(path).use { s -> s.filter { it.isRegularFile() }.toList() }

    private fun installed(version: String) = dir.resolve(version).resolve(ToolPlatform.MacArm64.fileName)

    @Test fun happyPathDownloadsVerifiesAndInstallsAnExecutable() = runBlocking<Unit> {
        val t = tool()
        assertEquals(ToolState.NotDownloaded, t.state.value)
        val seen = mutableListOf<ToolState>()
        val watcher = launch(Dispatchers.Unconfined) { t.state.toList(seen) }
        withTimeout(10_000) { t.download() }
        watcher.cancel()
        val kinds = seen.map { it::class.simpleName!! }.fold(mutableListOf<String>()) { acc, k -> if (acc.lastOrNull() != k) acc += k; acc }
        assertEquals(listOf("NotDownloaded", "Downloading", "Verifying", "Ready"), kinds)
        val ready = assertIs<ToolState.Ready>(t.state.value)
        assertEquals(installed(TraceProcessorManifest.VERSION), ready.path)
        assertEquals(TraceProcessorManifest.VERSION, ready.version)
        assertEquals(payload.size.toLong(), ready.bytes)
        assertContentEquals(payload, ready.path.readBytes())
        assertTrue(Files.isExecutable(ready.path))
        assertEquals(listOf(ready.path), filesUnder(dir))
    }

    @Test fun wrongBytesFailWithChecksumMismatchAndLeaveNoFile() = runBlocking<Unit> {
        val t = tool(build(hash = sha(byteArrayOf(1, 2, 3))))
        withTimeout(10_000) { t.download() }
        assertEquals(ToolState.Failed(ToolFailure.ChecksumMismatch), t.state.value)
        assertEquals(emptyList<Path>(), filesUnder(dir))
    }

    @Test fun sizeMismatchFailsWithChecksumMismatch() = runBlocking<Unit> {
        val short = tool(build(size = payload.size + 10L))
        withTimeout(10_000) { short.download() }
        assertEquals(ToolState.Failed(ToolFailure.ChecksumMismatch), short.state.value)
        assertEquals(emptyList<Path>(), filesUnder(dir))

        val long = tool(build(size = payload.size - 10L))
        withTimeout(10_000) { long.download() }
        assertEquals(ToolState.Failed(ToolFailure.ChecksumMismatch), long.state.value)
        assertEquals(emptyList<Path>(), filesUnder(dir))
    }

    @Test fun networkErrorFailsOfflineAndLeavesNoTempFile() = runBlocking<Unit> {
        val t = tool { throw UnknownHostException("commondatastorage.googleapis.com") }
        withTimeout(10_000) { t.download() }
        assertEquals(ToolState.Failed(ToolFailure.Offline), t.state.value)
        assertEquals(emptyList<Path>(), filesUnder(dir))
    }

    @Test fun httpErrorFailsWithOther() = runBlocking<Unit> {
        val t = tool { respond("nope", HttpStatusCode.NotFound) }
        withTimeout(10_000) { t.download() }
        assertEquals(ToolState.Failed(ToolFailure.Other), t.state.value)
        assertEquals(emptyList<Path>(), filesUnder(dir))
    }

    @Test fun cancelMidWayGoesBackToNotDownloadedWithNoTempFile() = runBlocking<Unit> {
        val body = ByteChannel()
        val t = tool { respond(body as ByteReadChannel, HttpStatusCode.OK) }
        val running = async { t.download() }
        body.writeFully(payload, 0, 1000)
        body.flush()
        withTimeout(10_000) { t.state.first { it is ToolState.Downloading && it.bytes >= 1000 } }
        assertTrue(filesUnder(dir).isNotEmpty(), "the partial file is on disk while downloading")
        t.cancel()
        withTimeout(10_000) { running.await() }
        assertEquals(ToolState.NotDownloaded, t.state.value)
        assertEquals(emptyList<Path>(), filesUnder(dir))
        body.cancel(null)
    }

    @Test fun concurrentDownloadsShareOneRequest() = runBlocking<Unit> {
        val requests = AtomicInteger()
        val gate = CompletableDeferred<Unit>()
        val t = tool {
            requests.incrementAndGet()
            gate.await()
            respond(payload, HttpStatusCode.OK)
        }
        val calls = List(2) { async(Dispatchers.Default) { t.download() } }
        withTimeout(10_000) { while (requests.get() == 0) kotlinx.coroutines.delay(5) }
        gate.complete(Unit)
        withTimeout(10_000) { calls.awaitAll() }
        assertEquals(1, requests.get())
        assertIs<ToolState.Ready>(t.state.value)
    }

    @Test fun existingInstallIsReadyOnStart() {
        installed(TraceProcessorManifest.VERSION).also { Files.createDirectories(it.parent) }.writeBytes(payload)
        val ready = assertIs<ToolState.Ready>(tool().state.value)
        assertEquals(installed(TraceProcessorManifest.VERSION), ready.path)
    }

    @Test fun scannedTurnsTrueOnlyAfterTheDiskIsRead() = runBlocking<Unit> {
        Files.createDirectories(installed(TraceProcessorManifest.VERSION).parent)
        installed(TraceProcessorManifest.VERSION).writeBytes(payload)
        val t = TraceProcessorTool(HttpClient(MockEngine { respond(payload, HttpStatusCode.OK) }), dir, build())
        // Ready is never published before scanned: a window never sees "not downloaded" for an installed tool.
        withTimeout(5_000) { t.scanned.first { it } }
        assertIs<ToolState.Ready>(t.state.value)
        assertEquals(build(), t.build)
    }

    @Test fun installWithTheWrongSizeIsNotReady() {
        installed(TraceProcessorManifest.VERSION).also { Files.createDirectories(it.parent) }.writeBytes(byteArrayOf(1))
        assertEquals(ToolState.NotDownloaded, tool().state.value)
    }

    @Test fun olderVersionOnlyOffersAnUpdate() {
        installed("v58.0").also { Files.createDirectories(it.parent) }.writeBytes(byteArrayOf(1, 2))
        val b = build()
        val state = assertIs<ToolState.UpdateAvailable>(tool(b).state.value)
        assertEquals("v58.0", state.installed.version)
        assertEquals(installed("v58.0"), state.installed.path)
        assertEquals(b, state.pinned)
    }

    @Test fun downloadingThePinnedVersionReplacesTheOlderOne() = runBlocking<Unit> {
        installed("v58.0").also { Files.createDirectories(it.parent) }.writeBytes(byteArrayOf(1, 2))
        val t = tool()
        withTimeout(10_000) { t.download() }
        assertIs<ToolState.Ready>(t.state.value)
        assertFalse(dir.resolve("v58.0").exists())
    }

    @Test fun leftoverPartialFilesAreDeletedOnStart() {
        Files.createDirectories(dir)
        dir.resolve("trace_processor_shell.v59.1.part").writeBytes(byteArrayOf(1, 2, 3))
        tool()
        assertEquals(emptyList<Path>(), filesUnder(dir))
    }

    @Test fun removeDeletesTheFolder() = runBlocking<Unit> {
        val t = tool()
        withTimeout(10_000) { t.download() }
        t.remove()
        assertEquals(ToolState.NotDownloaded, t.state.value)
        assertFalse(dir.exists())
    }

    @Test fun removeThatCantDeleteTheBinaryReadsReadyFromDisk() = runBlocking<Unit> {
        // POSIX permissions stand in for a locked .exe; Windows has neither the API nor the need for this stand-in.
        org.junit.Assume.assumeTrue(java.nio.file.FileSystems.getDefault().supportedFileAttributeViews().contains("posix"))
        val t = tool()
        withTimeout(10_000) { t.download() }
        val versionDir = dir.resolve(TraceProcessorManifest.VERSION)
        val perms = java.nio.file.Files.getPosixFilePermissions(versionDir)
        // A read-only folder keeps the binary, as a locked .exe does on Windows.
        java.nio.file.Files.setPosixFilePermissions(versionDir, java.nio.file.attribute.PosixFilePermissions.fromString("r-xr-xr-x"))
        try {
            t.remove()
            assertIs<ToolState.Ready>(t.state.value, "the file is still there, so the state says so")
        } finally {
            java.nio.file.Files.setPosixFilePermissions(versionDir, perms)
        }
    }

    @Test fun noBuildForThisComputerIsUnsupported() = runBlocking<Unit> {
        val t = tool(build = null)
        assertEquals(ToolState.Failed(ToolFailure.Unsupported), t.state.value)
        t.download()
        assertEquals(ToolState.Failed(ToolFailure.Unsupported), t.state.value)
    }

    @Test fun currentBuildPicksThePlatform() {
        assertEquals(ToolPlatform.MacArm64, currentBuild("Mac OS X", "aarch64")?.platform)
        assertEquals(ToolPlatform.MacAmd64, currentBuild("Mac OS X", "x86_64")?.platform)
        assertEquals(ToolPlatform.WindowsAmd64, currentBuild("Windows 11", "amd64")?.platform)
        assertEquals(ToolPlatform.LinuxAmd64, currentBuild("Linux", "amd64")?.platform)
        assertEquals(ToolPlatform.LinuxArm64, currentBuild("Linux", "aarch64")?.platform)
        assertNull(currentBuild("SunOS", "sparcv9"))
        assertNull(currentBuild("Windows 11", "aarch64"))
        val mac = currentBuild("Mac OS X", "aarch64")!!
        assertEquals(
            "https://commondatastorage.googleapis.com/perfetto-luci-artifacts/v59.1/mac-arm64/trace_processor_shell",
            mac.url,
        )
        assertEquals(14_376_168, mac.bytes)
        assertEquals("8488edbefadfc4be152cda1d42d9bfcede8b47638295eb85eb3bad8cd148fdf4", mac.sha256)
        assertEquals(
            "https://commondatastorage.googleapis.com/perfetto-luci-artifacts/v59.1/windows-amd64/trace_processor_shell.exe",
            currentBuild("Windows 11", "amd64")!!.url,
        )
    }

    @Test fun cancelThenAnImmediateRetryStartsCleanAndInstalls() = runBlocking<Unit> {
        val requests = AtomicInteger()
        val firstBody = ByteChannel()
        val t = tool {
            if (requests.incrementAndGet() == 1) respond(firstBody as ByteReadChannel, HttpStatusCode.OK)
            else respond(payload, HttpStatusCode.OK)
        }
        val first = async { t.download() }
        firstBody.writeFully(payload, 0, 1000)
        firstBody.flush()
        withTimeout(10_000) { t.state.first { it is ToolState.Downloading && it.bytes >= 1000 } }
        t.cancel()
        // No wait: the cancelled job may still be cleaning up its .part file when the retry starts.
        withTimeout(10_000) { t.download() }
        withTimeout(10_000) { first.await() }
        val ready = assertIs<ToolState.Ready>(t.state.value)
        assertEquals(2, requests.get())
        assertContentEquals(payload, ready.path.readBytes())
        assertEquals(listOf(ready.path), filesUnder(dir))
        firstBody.cancel(null)
    }

    @Test fun removeMidDownloadEndsNotDownloadedWithNothingOnDisk() = runBlocking<Unit> {
        val body = ByteChannel()
        val t = tool { respond(body as ByteReadChannel, HttpStatusCode.OK) }
        val running = async { t.download() }
        body.writeFully(payload, 0, 1000)
        body.flush()
        withTimeout(10_000) { t.state.first { it is ToolState.Downloading && it.bytes >= 1000 } }
        withTimeout(10_000) { t.remove() }
        withTimeout(10_000) { running.await() }
        assertEquals(ToolState.NotDownloaded, t.state.value)
        assertFalse(dir.exists())
        body.cancel(null)
    }

    @Test fun failuresAreClassified() {
        assertEquals(ToolFailure.Offline, classifyFailure(ConnectException("refused")))
        assertEquals(ToolFailure.Offline, classifyFailure(SocketTimeoutException("read timed out")))
        assertEquals(ToolFailure.Offline, classifyFailure(UnknownHostException("host")))
        assertEquals(ToolFailure.Offline, classifyFailure(IOException("wrapped", ConnectException("refused"))))
        // A body cut off mid-way is the network going away, so it offers a retry like Offline.
        assertEquals(ToolFailure.Offline, classifyFailure(EOFException("unexpected end of stream")))
        assertEquals(ToolFailure.DiskFull, classifyFailure(IOException("No space left on device")))
        assertEquals(ToolFailure.DiskFull, classifyFailure(IOException("There is not enough space on the disk")))
        assertEquals(ToolFailure.ChecksumMismatch, classifyFailure(ChecksumMismatchException()))
        assertEquals(ToolFailure.Other, classifyFailure(IOException("HTTP 404")))
        assertEquals(ToolFailure.Other, classifyFailure(IllegalStateException("boom")))
    }

    @Test fun speedIsAMovingAverageOverTwoSeconds() {
        val meter = SpeedMeter(windowMs = 2_000)
        meter.add(0, 0)
        meter.add(1_000, 1_000)
        assertEquals(1_000, meter.add(2_000, 2_000))
        // Samples older than 2 s drop out, so a stall shows up as the speed falling.
        meter.add(3_000, 2_000)
        assertEquals(0, meter.add(4_000, 2_000))
    }
}
