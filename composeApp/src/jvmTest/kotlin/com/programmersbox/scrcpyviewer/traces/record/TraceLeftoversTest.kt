package com.programmersbox.scrcpyviewer.traces.record

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceInfo
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.apps.DeviceApps
import com.programmersbox.scrcpyviewer.di.AppScope
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.traces.TracesDir
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.file.Path
import java.util.Collections
import java.util.concurrent.Executors
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TraceLeftoversTest {
    private val tmp: Path = createTempDirectory("trace-leftovers")
    private val adb = FakeTraceAdb()
    private val appScope = AppScope()
    private val settings = AppSettings(tmp.resolve("settings.json"))
    private val jobs = TraceRecordJobs(adb, { serial -> DeviceApps(adb, serial, { null }, "5.0") }, appScope, TracesDir(tmp.resolve("Traces")), settings)
    private val devices = MutableStateFlow<List<Device>>(emptyList())
    private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "trace-leftovers-io").apply { isDaemon = true } }
    private val io = executor.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob())
    private val threads: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val leftovers = TraceLeftovers(devices, { serial ->
        threads += Thread.currentThread().name
        jobs.cleanLeftovers(serial)
    }, scope, io)

    @AfterTest
    fun tearDown() {
        jobs.jobs.value.keys.forEach(jobs::cancel)
        adb.pullGate.complete(Unit)
        scope.cancel()
        appScope.cancel()
        runBlocking {
            withTimeoutOrNull(5_000) { scope.coroutineContext[Job]!!.join() }
            withTimeoutOrNull(5_000) { appScope.coroutineContext[Job]!!.join() }
        }
        executor.shutdownNow()
        tmp.toFile().deleteRecursively()
    }

    private fun cleans() = synchronized(adb.shells) { adb.shells.filter { "rm -f" in it } }

    private suspend fun awaitCleans(n: Int) = withTimeout(10_000) { while (cleans().size < n) delay(10) }

    @Test
    fun leftoversCleanedOnConnect() = runBlocking<Unit> {
        settings.update { it.copy(tracePids = mapOf(SERIAL to 4321)) }
        leftovers.start()
        devices.value = listOf(device(SERIAL))
        awaitCleans(1)
        assertEquals(
            listOf(
                "grep -q scrcpy-vwr- '/proc/4321/cmdline' 2>/dev/null && kill -TERM '4321'; " +
                    "rm -f '/data/misc/perfetto-traces/scrcpy-vwr-'* '/data/local/tmp/scrcpy-vwr-'*.pbtx",
            ),
            cleans(),
        )
        withTimeout(10_000) { while (settings.settings.value.tracePids.isNotEmpty()) delay(10) }
        assertTrue(threads.all { it.startsWith("trace-leftovers-io") }, "off the UI thread: $threads")

        // Another emission for a phone still connected (its info arrived): not cleaned again.
        devices.value = listOf(device(SERIAL).copy(info = DeviceInfo("Pixel 8", "14", 34)))
        delay(300)
        assertEquals(1, cleans().size)

        // It goes and comes back, with no pid stored: the files are still removed.
        devices.value = emptyList()
        delay(100)
        devices.value = listOf(device(SERIAL))
        awaitCleans(2)
        assertEquals(
            "rm -f '/data/misc/perfetto-traces/scrcpy-vwr-'* '/data/local/tmp/scrcpy-vwr-'*.pbtx",
            cleans()[1],
        )
        // SELinux lets the shell send perfetto only TERM.
        assertTrue(adb.shells.none { "kill -0" in it || "kill -KILL" in it || "kill -9" in it }, "${adb.shells}")
    }

    @Test
    fun onlyReadyPhonesAreCleaned() = runBlocking<Unit> {
        leftovers.start()
        devices.value = listOf(device(SERIAL).copy(state = DeviceState.Unauthorized, rawState = "unauthorized"))
        delay(300)
        assertEquals(emptyList(), cleans())
        // Authorized: now it is connected.
        devices.value = listOf(device(SERIAL))
        awaitCleans(1)
    }

    @Test
    fun recordingPhoneIsNotCleaned() = runBlocking<Unit> {
        val pixel = device(SERIAL).copy(info = DeviceInfo("Pixel 8", "14", 34))
        jobs.start(pixel, TraceRecordOptions())
        withTimeout(10_000) { while (adb.polls() == 0) delay(10) }
        val before = cleans().size
        leftovers.start()
        devices.value = listOf(pixel)
        delay(300)
        assertEquals(before, cleans().size, "a running job's files stay: ${adb.shells}")
    }

    private fun device(serial: String) = Device(
        serial = serial, state = DeviceState.Device, rawState = "device", model = "Pixel_8",
        product = null, transportId = 1, isTcp = false, info = null,
    )

    private companion object {
        const val SERIAL = "R5CX12GDWPZ"
    }
}
