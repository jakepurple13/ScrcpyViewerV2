package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.DeviceWindow
import com.programmersbox.scrcpyviewer.agent.DeviceWindows
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.error
import com.programmersbox.scrcpyviewer.agent.ok
import com.programmersbox.scrcpyviewer.agent.text
import com.programmersbox.scrcpyviewer.agent.withSwitch
import com.programmersbox.scrcpyviewer.media.RecordResult
import com.programmersbox.scrcpyviewer.scrcpy.RecordingInfo
import com.programmersbox.scrcpyviewer.ui.mirror.network.AgentAnswer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RecordingToolsTest {
    private var harness: AgentHarness? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val captureDir: Path = Files.createTempDirectory("agent-rec")

    @AfterTest
    fun tearDown() {
        harness?.close()
        scope.cancel()
        captureDir.toFile().deleteRecursively()
    }

    private val device = Device("serial", DeviceState.Device, "device", "Pixel", "p", 1, false)

    private fun mirror(open: Boolean = true) = FakeAgentMirror(open = if (open) mutableSetOf("serial") else mutableSetOf(), modelName = "Pixel 8")

    private fun harness(
        mirror: FakeAgentMirror,
        settings: AgentSettings? = null,
        recordings: AgentRecordings = AgentRecordings(mirror, System::currentTimeMillis, scope),
    ) = AgentHarness(
        PhoneDeps(
            FakeAgentAdb(), { listOf(device) }, null, { Path.of("") }, { Path.of("") }, { emptyList() }, LogcatBuffers { null },
            mirror = mirror, captureDir = { captureDir },
        ),
        settings,
        recordings = recordings,
    ).also { harness = it }

    @Test
    fun startRecordsIntoTheCaptureDir(): Unit = runBlocking {
        val mirror = mirror()
        val h = harness(mirror)
        val client = h.connect(h.start(), "claude-code")
        val text = client.call("recording_start", "serial" to "serial").ok().text
        val (serial, file) = mirror.started.single()
        assertEquals("serial", serial)
        assertEquals(captureDir, file.parent)
        assertTrue(file.fileName.toString().matches(Regex("""Pixel_8-\d{8}-\d{6}\.mp4""")), "$file")
        assertEquals("Recording to $file. Call recording_stop when you're done; it stops by itself after 30 minutes.", text)
        assertEquals("serial · mp4", h.activity.events.value.single().summary)

        client.call("recording_stop", "serial" to "serial").ok()
        client.call("recording_start", "serial" to "serial", "format" to "mkv").ok()
        assertTrue(mirror.started.last().second.toString().endsWith(".mkv"))
        assertEquals("format must be \"mp4\" or \"mkv\".", client.call("recording_start", "format" to "gif").error())
    }

    @Test
    fun needsTheWindow(): Unit = runBlocking {
        val mirror = mirror(open = false)
        val h = harness(mirror)
        val client = h.connect(h.start(), "claude-code")
        assertEquals(
            "Screen recording needs the phone's mirror window open in Scrcpy Vwr. Ask the user to open it.",
            client.call("recording_start", "serial" to "serial").error(),
        )
        assertTrue(mirror.started.isEmpty())
    }

    @Test
    fun alreadyRecordingIsAnError(): Unit = runBlocking {
        val mirror = mirror()
        mirror.recordings["serial"] = RecordingInfo(captureDir.resolve("mine.mp4"), 0L)
        val h = harness(mirror)
        val client = h.connect(h.start(), "claude-code")
        assertEquals("serial is already recording to mine.mp4.", client.call("recording_start", "serial" to "serial").error())
        mirror.recordings.clear()
        val path = client.call("recording_start", "serial" to "serial").ok().let { mirror.started.single().second }
        assertEquals(
            "serial is already recording to ${path.fileName}.",
            client.call("recording_start", "serial" to "serial").error(),
        )
    }

    @Test
    fun stopReturnsTheSavedFile(): Unit = runBlocking {
        val mirror = mirror()
        val h = harness(mirror)
        val client = h.connect(h.start(), "claude-code")
        client.call("recording_start", "serial" to "serial").ok()
        val file = mirror.started.single().second
        assertEquals("Saved the recording to $file.", client.call("recording_stop", "serial" to "serial").ok().text)
        assertEquals(listOf("serial"), mirror.stopped)
        assertEquals("Nothing is recording on serial.", client.call("recording_stop", "serial" to "serial").error())

        mirror.stopResult = { RecordResult.Failed(it, "Disk full") }
        client.call("recording_start", "serial" to "serial").ok()
        assertEquals("The recording failed: Disk full", client.call("recording_stop", "serial" to "serial").error())
    }

    @Test
    fun stopThatOutlastsTheWaitSaysTheFileIsStillSaving(): Unit = runBlocking {
        val mirror = mirror()
        mirror.stopResult = { null } // the window never reports within the wait
        val h = harness(mirror, recordings = AgentRecordings(mirror, System::currentTimeMillis, scope, stopWaitMs = 100))
        val client = h.connect(h.start(), "claude-code")
        client.call("recording_start", "serial" to "serial").ok()
        val file = mirror.started.single().second
        assertEquals(
            "Stopped; the file is still saving to $file. Check it in a moment.",
            client.call("recording_stop", "serial" to "serial").ok().text,
        )
        assertEquals("serial · still saving", h.activity.events.value.last().summary)
    }

    @Test
    fun stopAfterTheUserStoppedItNamesTheFile(): Unit = runBlocking {
        val mirror = mirror()
        val recordings = AgentRecordings(mirror, System::currentTimeMillis, scope)
        val h = harness(mirror, recordings = recordings)
        val port = h.start()
        val client = h.connect(port, "claude-code")
        client.call("recording_start", "serial" to "serial").ok()
        val file = mirror.started.single().second
        mirror.userStop("serial")
        h.until { recordings.ownedBy("serial") == null }
        // Another session learns nothing of it.
        assertEquals("Nothing is recording on serial.", h.connect(port, "codex").call("recording_stop", "serial" to "serial").error())
        assertEquals("The user stopped it; saved to $file.", client.call("recording_stop", "serial" to "serial").ok().text)
        assertEquals("Nothing is recording on serial.", client.call("recording_stop", "serial" to "serial").error())
        assertTrue(mirror.stopped.isEmpty(), "the agent's call stopped nothing")
    }

    @Test
    fun agentCannotStopTheUsersRecording(): Unit = runBlocking {
        val mirror = mirror()
        mirror.recordings["serial"] = RecordingInfo(captureDir.resolve("mine.mp4"), 0L)
        val h = harness(mirror)
        val port = h.start()
        val claude = h.connect(port, "claude-code")
        assertEquals(
            "The user started this recording; only they can stop it.",
            claude.call("recording_stop", "serial" to "serial").error(),
        )
        assertTrue(mirror.stopped.isEmpty())

        mirror.recordings.clear()
        claude.call("recording_start", "serial" to "serial").ok()
        val other = h.connect(port, "codex")
        assertEquals(
            "Another agent started this recording; only it or the user can stop it.",
            other.call("recording_stop", "serial" to "serial").error(),
        )
        assertTrue(mirror.stopped.isEmpty())
    }

    @Test
    fun switchOffRefuses(): Unit = runBlocking {
        val base = AgentSettings(enabled = true, key = "k")
        val h = harness(mirror(), settings = base.withSwitch(AgentSwitch.ScreenRecording, false))
        val client = h.connect(h.start(), "claude-code")
        val msg = "\"Screen recording\" is off in Scrcpy Vwr Settings › AI › Phone. Ask the user to turn it on."
        assertEquals(msg, client.call("recording_start", "serial" to "serial").error())
        assertEquals(msg, client.call("recording_stop", "serial" to "serial").error())
    }

    @Test
    fun recordingStopsWhenTheSessionCloses(): Unit = runBlocking {
        val mirror = mirror()
        val recordings = AgentRecordings(mirror, System::currentTimeMillis, scope)
        val h = harness(mirror, recordings = recordings)
        val client = h.connect(h.start(), "claude-code")
        client.call("recording_start", "serial" to "serial").ok()
        assertNotNull(recordings.ownedBy("serial"))
        h.transports.getValue(client).terminateSession()
        h.until { mirror.stopped.isNotEmpty() && recordings.ownedBy("serial") == null }
        assertEquals(listOf("serial"), mirror.stopped)
    }

    @Test
    fun recordingStopsAfterThirtyMinutes() = runTest {
        val mirror = mirror()
        val window = FakeWindow("serial")
        val recordings = AgentRecordings(mirror, { testScheduler.currentTime }, backgroundScope, windows = FakeWindows(window))
        val file = captureDir.resolve("a.mp4")
        assertIs<AgentRecordings.Result.Started>(recordings.start("serial", "claude-code", "s1", file))
        assertEquals(AgentRecordings.Owner("claude-code", "s1", file, 0L), recordings.ownedBy("serial"))
        assertEquals(listOf<Pair<String, Long?>>("claude-code" to 0L), window.notes)

        advanceTimeBy(30 * 60_000L - 1)
        runCurrent()
        assertTrue(mirror.stopped.isEmpty())
        assertNotNull(recordings.ownedBy("serial"))

        settle { advanceTimeBy(2) }
        assertEquals(listOf("serial"), mirror.stopped)
        assertNull(recordings.ownedBy("serial"))
        assertEquals("claude-code" to null, window.notes.last())
    }

    @Test
    fun userStopClearsTheOwner() = runTest {
        val mirror = mirror()
        val window = FakeWindow("serial")
        val recordings = AgentRecordings(mirror, { testScheduler.currentTime }, backgroundScope, windows = FakeWindows(window))
        recordings.start("serial", "claude-code", "s1", captureDir.resolve("a.mp4"))
        settle { mirror.userStop("serial") }
        assertNull(recordings.ownedBy("serial"))
        assertEquals("claude-code" to null, window.notes.last())
        assertTrue(mirror.stopped.isEmpty(), "the user's stop, not the agent's")
        // The timer went with it: nothing stops later.
        settle { advanceTimeBy(31 * 60_000L) }
        assertTrue(mirror.stopped.isEmpty())
    }

    /** Runs [block], then lets the watcher (subscribed on the test dispatcher) see what it caused. */
    private fun TestScope.settle(block: () -> Unit) {
        block()
        runCurrent()
    }

    private class FakeWindow(override val serial: String) : DeviceWindow {
        val notes: MutableList<Pair<String, Long?>> = Collections.synchronizedList(mutableListOf())
        override suspend fun askAgentChange(tool: String, action: String, app: String?, phrase: String, everyTime: Boolean) =
            AgentAnswer.Allowed
        override suspend fun askAgentWholePhone(tool: String) = AgentAnswer.Allowed
        override suspend fun noteAgentGranted(tool: String) = Unit
        override suspend fun noteAgentCall(tool: String, action: String) = Unit
        override suspend fun noteAgentRecording(tool: String, startedAtMillis: Long?) {
            notes += tool to startedAtMillis
        }
    }

    private class FakeWindows(private val window: DeviceWindow) : DeviceWindows {
        override fun window(serial: String): DeviceWindow? = window.takeIf { it.serial == serial }
        override fun onClosed(listener: (serial: String) -> Unit) = Unit
    }
}
