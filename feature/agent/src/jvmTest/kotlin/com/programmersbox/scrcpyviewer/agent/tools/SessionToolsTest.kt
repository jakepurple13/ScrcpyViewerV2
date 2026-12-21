package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.mode
import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.BackgroundSessions
import com.programmersbox.scrcpyviewer.agent.ChangeMode
import com.programmersbox.scrcpyviewer.agent.Notice
import com.programmersbox.scrcpyviewer.agent.Notifier
import com.programmersbox.scrcpyviewer.agent.PermissionGate
import com.programmersbox.scrcpyviewer.agent.SessionMode
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.error
import com.programmersbox.scrcpyviewer.agent.ok
import com.programmersbox.scrcpyviewer.agent.text
import com.programmersbox.scrcpyviewer.agent.withSwitch
import com.programmersbox.scrcpyviewer.options.OptionValues
import com.programmersbox.scrcpyviewer.scrcpy.ConnectionStarter
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.ScrcpySession
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorController
import io.modelcontextprotocol.kotlin.sdk.client.Client
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.CoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** `start_session` and `stop_session`: a phone runs in a mirror window or in the background, as the user picks. */
class SessionToolsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var harness: AgentHarness? = null
    private val device = Device("serial", DeviceState.Device, "device", "SM_A156U1", "a15", 1, false)
    private val devices = MutableStateFlow(listOf(device))

    /** Sessions that never connect, and never fail: they run until closed. */
    private val mirrors = MirrorController(
        scope, devices,
        optionsFor = { OptionValues(emptyMap()) },
        newSession = { serial, values ->
            ScrcpySession(serial, values, ConnectionStarter { _, _ -> awaitCancellation() }, { _, _ -> null }, { _, _ -> null }, scope)
        },
    )

    /** Records every notice; [press] runs a button of the last one. */
    private class FakeNotifier : Notifier {
        val notices = CopyOnWriteArrayList<Notice>()

        override fun show(notice: Notice): (() -> Unit) {
            notices += notice
            return {}
        }

        fun press(label: String) = notices.last().buttons.single { it.label == label }.onClick()
    }

    /** Never runs what is dispatched to it: a collector on it never catches up. */
    private object Held : CoroutineDispatcher() {
        override fun dispatch(context: CoroutineContext, block: Runnable) = Unit
    }

    /** Every [AgentSessions.open] the tools made. */
    private val opens = CopyOnWriteArrayList<Pair<String, Boolean>>()

    private inner class Counting(private val real: AgentSessions) : AgentSessions by real {
        override fun open(serial: String, window: Boolean) {
            opens += serial to window
            real.open(serial, window)
        }
    }

    private val notifier = FakeNotifier()
    private val mirror = FakeAgentMirror(open = mutableSetOf("serial"), modelName = "Galaxy A15")

    @AfterTest
    fun tearDown() {
        harness?.close()
        runBlocking { mirrors.closeAll() }
        scope.cancel()
    }

    /**
     * A client for [name] on a server whose gate sees the mirror windows and the background sessions. With [held] the
     * background sessions' own list never updates: the gate must still find a session right after it opens.
     */
    private suspend fun client(
        mode: ChangeMode = ChangeMode.Ask,
        held: Boolean = false,
        name: String = "claude-code",
        configure: (AgentSettings) -> AgentSettings = { it },
    ): Client {
        val sessionScope = if (held) CoroutineScope(SupervisorJob() + Held) else scope
        val background = BackgroundSessions(mirrors, { "Galaxy A15" }, notifier, {}, sessionScope)
        val adb = FakeAgentAdb("wm size" to "Physical size: 1080x2340\n")
        val h = AgentHarness(
            PhoneDeps(adb, { listOf(device) }, null, { Path.of("") }, { Path.of("") }, { emptyList() }, LogcatBuffers { null }, mirror = mirror),
            sessions = Counting(MirrorAgentSessions(lazyOf(mirrors), background) { "Galaxy A15" }),
            background = background,
        ).also { harness = it }
        h.settings = configure(h.settings.mode(mode))
        return h.connect(h.start(), name)
    }

    private suspend fun eventually(check: () -> Boolean) = withTimeout(5_000) { while (!check()) delay(10) }

    @Test
    fun startInTheBackground(): Unit = runBlocking {
        val c = client()
        val started = scope.async { c.call("start_session", "serial" to "serial", "window" to false) }
        eventually { notifier.notices.size == 1 }
        assertEquals("Let Claude Code control Galaxy A15 in the background?", notifier.notices.single().title)
        notifier.press("Allow")
        assertEquals("Running in the background on Galaxy A15.", started.await().ok().text)
        assertEquals(setOf("serial"), mirrors.background.value)
        assertTrue("serial" in mirrors.open.value)
    }

    @Test
    fun startAsksAtOnceBeforeTheSessionListCatchesUp(): Unit = runBlocking {
        val c = client(held = true)
        val started = scope.async { c.call("start_session", "serial" to "serial", "window" to false) }
        eventually { notifier.notices.size == 1 || started.isCompleted }
        assertFalse(started.isCompleted, "refused: ${if (started.isCompleted) started.await().text else ""}")
        notifier.press("Allow")
        assertEquals("Running in the background on Galaxy A15.", started.await().ok().text)
    }

    @Test
    fun aRefusalEndsTheSessionItOpened(): Unit = runBlocking {
        val c = client()
        val started = scope.async { c.call("start_session", "serial" to "serial", "window" to false) }
        eventually { notifier.notices.size == 1 }
        notifier.press("Don't allow")
        assertTrue("didn't allow" in started.await().error())
        eventually { "serial" !in mirrors.open.value }
        assertTrue(mirrors.background.value.isEmpty())
    }

    @Test
    fun showWindowDuringTheQuestionSaysAWindowOpened(): Unit = runBlocking {
        val c = client()
        val started = scope.async { c.call("start_session", "serial" to "serial", "window" to false) }
        eventually { notifier.notices.size == 1 }
        mirrors.showWindow("serial")
        notifier.press("Allow")
        assertEquals("Opened a mirror window on Galaxy A15.", started.await().ok().text)
        assertTrue("serial" in mirrors.open.value, "the session goes on in its window")
        assertTrue(mirrors.background.value.isEmpty())
    }

    @Test
    fun aCallCancelledDuringTheQuestionEndsTheSessionItOpened(): Unit = runBlocking {
        val c = client()
        val started = scope.async { runCatching { c.call("start_session", "serial" to "serial", "window" to false) } }
        eventually { notifier.notices.size == 1 }
        assertTrue("serial" in mirrors.background.value)
        // The agent goes away mid-question: its call is cancelled.
        harness!!.transports.getValue(c).terminateSession()
        c.close()
        // Wait on the background list: the session was never in the open one, so waiting on that passed at once.
        eventually { mirrors.background.value.isEmpty() }
        assertTrue("serial" !in mirrors.open.value)
        withTimeout(10_000) { started.await() }
    }

    @Test
    fun startSessionWithTheSwitchOffIsRefused(): Unit = runBlocking {
        val c = client { it.withSwitch(AgentSwitch.Sessions, false) }
        assertEquals(
            AgentToolsImpl.switchOff(AgentSwitch.Sessions),
            c.call("start_session", "serial" to "serial", "window" to false).error(),
        )
        assertEquals(AgentToolsImpl.switchOff(AgentSwitch.Sessions), c.call("start_session", "serial" to "serial", "window" to true).error())
        assertTrue(opens.isEmpty(), "nothing started")
        assertTrue(notifier.notices.isEmpty(), "nothing asked")
        assertTrue("serial" !in mirrors.open.value)
    }

    @Test
    fun aRetryInTheDontAllowMinuteOpensNothing(): Unit = runBlocking {
        val c = client()
        val started = scope.async { c.call("start_session", "serial" to "serial", "window" to false) }
        eventually { notifier.notices.size == 1 }
        notifier.press("Don't allow")
        val refused = started.await().error()
        eventually { "serial" !in mirrors.open.value }

        assertEquals(refused, c.call("start_session", "serial" to "serial", "window" to false).error())
        assertEquals(listOf("serial" to false), opens.toList(), "no second session started")
        assertEquals(1, notifier.notices.size, "not asked again")
        assertTrue("serial" !in mirrors.open.value)
    }

    @Test
    fun startWithAWindow(): Unit = runBlocking {
        val c = client()
        assertEquals("Opened a mirror window on Galaxy A15.", c.call("start_session", "serial" to "serial", "window" to true).ok().text)
        assertTrue("serial" in mirrors.open.value)
        assertTrue(mirrors.background.value.isEmpty())
        assertTrue(notifier.notices.isEmpty(), "a window needs no question")
        assertTrue(mirrors.takeFrontRequest("serial"), "the new window comes to the front")
    }

    @Test
    fun underAskAMissingWindowIsRefused(): Unit = runBlocking {
        val c = client()
        assertEquals("Pass window: true for a mirror window, false for the background.", c.call("start_session", "serial" to "serial").error())
        assertTrue(opens.isEmpty(), "nothing started")
    }

    @Test
    fun theWindowSettingOverridesTheAgent(): Unit = runBlocking {
        val c = client { it.copy(sessionMode = SessionMode.Window) }
        assertEquals(
            "Opened a mirror window on Galaxy A15 (your Settings › AI picks Mirror window).",
            c.call("start_session", "serial" to "serial", "window" to false).ok().text,
        )
        assertEquals(listOf("serial" to true), opens.toList())
        assertTrue(mirrors.background.value.isEmpty())
        assertTrue(notifier.notices.isEmpty(), "a window needs no question")
    }

    @Test
    fun theBackgroundSettingOverridesTheAgentAndStillAsks(): Unit = runBlocking {
        val c = client { it.copy(sessionMode = SessionMode.Background) }
        val started = scope.async { c.call("start_session", "serial" to "serial", "window" to true) }
        eventually { notifier.notices.size == 1 }
        notifier.press("Allow")
        assertEquals("Running in the background on Galaxy A15 (your Settings › AI picks Background).", started.await().ok().text)
        assertEquals(setOf("serial"), mirrors.background.value)
    }

    @Test
    fun aSetSessionModeNeedsNoWindowArgument(): Unit = runBlocking {
        val c = client(ChangeMode.Allow) { it.copy(sessionMode = SessionMode.Background) }
        assertEquals("Running in the background on Galaxy A15 (your Settings › AI picks Background).", c.call("start_session", "serial" to "serial").ok().text)
        assertTrue(notifier.notices.isEmpty(), "Allow needs no prompt")
        assertEquals(setOf("serial"), mirrors.background.value)
    }

    @Test
    fun startWithAWindowShowsABackgroundSession(): Unit = runBlocking {
        val c = client(ChangeMode.Allow)
        c.call("start_session", "serial" to "serial", "window" to false).ok()
        val session = mirrors.open.value.getValue("serial")
        assertEquals("Opened a mirror window on Galaxy A15.", c.call("start_session", "serial" to "serial", "window" to true).ok().text)
        assertTrue(mirrors.background.value.isEmpty())
        assertTrue(mirrors.open.value.getValue("serial") === session, "the same session goes on in the window")
        assertTrue(mirrors.takeFrontRequest("serial"))
    }

    @Test
    fun startSessionWithAWindowOpenSaysSo(): Unit = runBlocking {
        val c = client()
        mirrors.open("serial")
        val session = mirrors.open.value.getValue("serial")
        assertEquals("Galaxy A15 already has a mirror window; use it.", c.call("start_session", "serial" to "serial", "window" to false).ok().text)
        assertEquals("Galaxy A15 already has a mirror window; use it.", c.call("start_session", "serial" to "serial", "window" to true).ok().text)
        assertTrue(mirrors.background.value.isEmpty())
        assertTrue(mirrors.open.value.getValue("serial") === session)
        assertTrue(notifier.notices.isEmpty())
    }

    @Test
    fun stopEndsOnlyItsOwnBackgroundSession(): Unit = runBlocking {
        val claude = client()
        val codex = harness!!.connect("codex")
        val started = scope.async { claude.call("start_session", "serial" to "serial", "window" to false) }
        eventually { notifier.notices.size == 1 }
        notifier.press("Allow")
        started.await().ok()

        assertEquals(
            "Another agent runs the background session on Galaxy A15. Ask the user to end it in Agents.",
            codex.call("stop_session", "serial" to "serial").error(),
        )
        assertTrue("serial" in mirrors.background.value)
        assertEquals("Ended the background session on Galaxy A15.", claude.call("stop_session", "serial" to "serial").ok().text)
        eventually { "serial" !in mirrors.open.value }
        assertEquals("No session runs on Galaxy A15.", claude.call("stop_session", "serial" to "serial").ok().text)

        mirrors.open("serial")
        assertEquals("Close the mirror window from the app.", claude.call("stop_session", "serial" to "serial").error())
        assertTrue("serial" in mirrors.open.value)
        assertEquals(1, notifier.notices.size, "stopping never asks")
    }

    @Test
    fun listDevicesSaysHowEachPhoneRuns(): Unit = runBlocking {
        val c = client(ChangeMode.Allow)
        suspend fun session(): String? = Json.parseToJsonElement(c.call("list_devices").ok().text).jsonArray
            .single().jsonObject["session"]?.jsonPrimitive?.content
        assertNull(session())
        c.call("start_session", "serial" to "serial", "window" to false).ok()
        assertEquals("background", session())
        mirrors.showWindow("serial")
        assertEquals("window", session())
    }

    @Test
    fun toolsWithoutASessionSayToStartOne(): Unit = runBlocking {
        val c = client(ChangeMode.Allow)
        assertEquals(
            "No session on serial. Ask the user whether to run it in the background or open a window, then call start_session.",
            c.call("tap", "serial" to "serial", "x" to 10, "y" to 10).error(),
        )
        assertEquals(PermissionGate.noSession("serial"), c.call("press_key", "serial" to "serial", "key" to "back").error())
        assertTrue(mirror.sent.isEmpty())
    }

    @Test
    fun typingOnABackgroundSessionIsNotCutShort(): Unit = runBlocking {
        mirror.frameSizes["serial"] = IntSize(540, 1170)
        val c = client(ChangeMode.Allow)
        c.call("start_session", "serial" to "serial", "window" to false).ok()
        val text = "a".repeat(250)
        assertTrue(c.call("type_text", "serial" to "serial", "text" to text).ok().text.startsWith("Typed 250 characters"))
        assertEquals(text, mirror.sent.map { (it.second as ControlMessage.InjectText).text }.joinToString(""))
    }
}
