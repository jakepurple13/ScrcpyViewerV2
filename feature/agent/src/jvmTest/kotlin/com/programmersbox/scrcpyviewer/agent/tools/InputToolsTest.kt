package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.withLevel
import com.programmersbox.scrcpyviewer.agent.ChangeLevel
import com.programmersbox.scrcpyviewer.agent.mode
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.ChangeMode
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.error
import com.programmersbox.scrcpyviewer.agent.ok
import com.programmersbox.scrcpyviewer.agent.text
import com.programmersbox.scrcpyviewer.agent.withSwitch
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage.Companion.POINTER_ID_VIRTUAL_FINGER
import com.programmersbox.scrcpyviewer.scrcpy.Position
import com.programmersbox.scrcpyviewer.ui.mirror.InputMapper
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetConfirm
import io.modelcontextprotocol.kotlin.sdk.client.Client
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InputToolsTest {
    private var harness: AgentHarness? = null

    @AfterTest
    fun tearDown() {
        harness?.close()
    }

    private val device = Device("serial", DeviceState.Device, "device", "Pixel", "p", 1, false)
    private val dump = checkNotNull(javaClass.getResource("/agent/window_dump.xml")).readText()

    /** The phone is 1080x2340; the mirror window shows it at half size. */
    private val mirror = FakeAgentMirror(open = mutableSetOf("serial"), modelName = "Galaxy A15").apply {
        frameSizes["serial"] = IntSize(540, 1170)
    }

    private fun adb(screen: String = dump) = FakeAgentAdb("wm size" to "Physical size: 1080x2340\n", "uiautomator dump" to screen)

    private suspend fun client(
        adb: AgentAdb = adb(),
        mode: ChangeMode = ChangeMode.Allow,
        devices: () -> List<Device> = { listOf(device) },
        configure: (AgentSettings) -> AgentSettings = { it },
    ): Client {
        val h = AgentHarness(
            PhoneDeps(adb, devices, null, { Path.of("") }, { Path.of("") }, { emptyList() }, LogcatBuffers { null }, mirror = mirror),
        ).also { harness = it }
        h.settings = configure(h.settings.mode(mode))
        val port = h.start()
        h.openWindow()
        return h.connect(port, "claude-code")
    }

    private val h get() = harness!!

    private fun touch(action: Int, x: Int, y: Int, pressure: Float) =
        ControlMessage.InjectTouch(action, POINTER_ID_VIRTUAL_FINGER, Position(x, y, 540, 1170), pressure, 0, 0)

    private fun sent() = mirror.sent.map { it.second }

    @Test
    fun tapConvertsDevicePixels(): Unit = runBlocking {
        val c = client()
        c.call("tap", "x" to 540, "y" to 1170).ok()
        assertEquals(listOf(touch(InputMapper.ACTION_DOWN, 270, 585, 1f), touch(InputMapper.ACTION_UP, 270, 585, 0f)), sent())
        assertEquals(listOf("serial" to Offset(270f, 585f)), mirror.taps)
        assertEquals("serial · tapped 540, 1170", h.activity.events.value.single().summary)

        assertTrue("outside the screen" in c.call("tap", "x" to 1080, "y" to 10).error())
        assertTrue("outside the screen" in c.call("tap", "x" to -1, "y" to 10).error())
        assertTrue("exactly one" in c.call("tap", "x" to 10).error())
        assertTrue("exactly one" in c.call("tap", "x" to 10, "y" to 10, "text" to "Save").error())
        assertTrue("exactly one" in c.call("tap").error())
        assertEquals(2, mirror.sent.size, "nothing more sent")
    }

    @Test
    fun tapByTextTapsTheCenter(): Unit = runBlocking {
        val c = client()
        // "Save" is [40,300][500,420]: its center (270, 360) is (135, 180) on the frame.
        c.call("tap", "text" to "save").ok()
        assertEquals(listOf(touch(InputMapper.ACTION_DOWN, 135, 180, 1f), touch(InputMapper.ACTION_UP, 135, 180, 0f)), sent())
        mirror.sent.clear()
        // A description counts as text: "More options" is [960,63][1080,210].
        c.call("tap", "text" to "More options").ok()
        assertEquals(touch(InputMapper.ACTION_DOWN, 510, 68, 1f), sent().first())
        mirror.sent.clear()
        // By id: the part after ":id/", or the whole id.
        c.call("tap", "resource_id" to "title").ok()
        assertEquals(touch(InputMapper.ACTION_DOWN, 270, 68, 1f), sent().first())
        mirror.sent.clear()
        c.call("tap", "resource_id" to "com.example.app:id/save").ok()
        assertEquals(touch(InputMapper.ACTION_DOWN, 135, 180, 1f), sent().first())
        mirror.sent.clear()
        assertEquals("Nothing on screen matches text \"Cancel\". Call ui_tree to see what is there.", c.call("tap", "text" to "Cancel").error())
        assertTrue(mirror.sent.isEmpty())
        assertTrue(h.activity.events.value.none { "Save" in it.summary }, "summaries carry no screen text")
    }

    @Test
    fun ambiguousTextIsRefused(): Unit = runBlocking {
        val two = dump.replace("text=\"Wi-Fi\"", "text=\"Save\"")
        val c = client(adb(two))
        val e = c.call("tap", "text" to "Save").error()
        assertTrue("2 elements match" in e, e)
        assertTrue("[40,300][500,420]" in e && "[40,440][500,560]" in e, e)
        assertTrue(mirror.sent.isEmpty(), "nothing tapped")
        assertTrue(mirror.taps.isEmpty())
    }

    @Test
    fun swipeSendsDownMovesUp(): Unit = runBlocking {
        val c = client()
        c.call("swipe", "x1" to 100, "y1" to 2000, "x2" to 100, "y2" to 400, "duration_ms" to 160).ok()
        val m = sent().map { it as ControlMessage.InjectTouch }
        assertEquals(touch(InputMapper.ACTION_DOWN, 50, 1000, 1f), m.first())
        assertEquals(touch(InputMapper.ACTION_UP, 50, 200, 0f), m.last())
        val moves = m.drop(1).dropLast(1)
        assertEquals(10, moves.size, "one move every 16 ms")
        assertTrue(moves.all { it.action == InputMapper.ACTION_MOVE && it.pressure == 1f })
        assertEquals(Position(50, 200, 540, 1170), moves.last().position)
        assertTrue(moves.zipWithNext().all { (a, b) -> b.position.y < a.position.y }, "moves along the line")
        assertTrue("duration_ms" in c.call("swipe", "x1" to 1, "y1" to 1, "x2" to 2, "y2" to 2, "duration_ms" to 10).error())
        assertTrue("duration_ms" in c.call("swipe", "x1" to 1, "y1" to 1, "x2" to 2, "y2" to 2, "duration_ms" to 5001).error())
        assertTrue("outside the screen" in c.call("swipe", "x1" to 1, "y1" to 1, "x2" to 2, "y2" to 2340).error())
    }

    @Test
    fun typeChunksBy100(): Unit = runBlocking {
        val c = client()
        val text = "a".repeat(250)
        c.call("type_text", "text" to text).ok()
        assertEquals(listOf(100, 100, 50), sent().map { (it as ControlMessage.InjectText).text.length })
        assertEquals(text, sent().joinToString("") { (it as ControlMessage.InjectText).text })
        assertEquals("serial · 250 chars", h.activity.events.value.single().summary)
        mirror.sent.clear()
        // A pair of surrogates never splits across two messages.
        val emoji = "a".repeat(99) + "😀" + "b"
        c.call("type_text", "text" to emoji).ok()
        assertEquals(listOf(99, 3), sent().map { (it as ControlMessage.InjectText).text.length })
        mirror.sent.clear()
        assertTrue("2000" in c.call("type_text", "text" to "a".repeat(2001)).error())
        assertTrue(mirror.sent.isEmpty())
    }

    @Test
    fun pressKeyNames(): Unit = runBlocking {
        val c = client()
        val names = mapOf(
            "back" to 4, "home" to 3, "recents" to 187, "enter" to 66, "delete" to 67, "tab" to 61, "escape" to 111,
            "space" to 62, "menu" to 82, "search" to 84, "power" to 26, "volume_up" to 24, "volume_down" to 25,
            "volume_mute" to 164, "dpad_up" to 19, "dpad_down" to 20, "dpad_left" to 21, "dpad_right" to 22, "dpad_center" to 23,
        )
        for ((name, code) in names) {
            mirror.sent.clear()
            c.call("press_key", "key" to name.uppercase()).ok()
            assertEquals(
                listOf(
                    ControlMessage.InjectKeycode(InputMapper.KEY_ACTION_DOWN, code, 0, 0),
                    ControlMessage.InjectKeycode(InputMapper.KEY_ACTION_UP, code, 0, 0),
                ),
                sent(), name,
            )
        }
    }

    @Test
    fun unknownKeyListsNames(): Unit = runBlocking {
        val c = client()
        val e = c.call("press_key", "key" to "launch_rockets").error()
        assertTrue("Unknown key \"launch_rockets\"" in e && "back" in e && "dpad_center" in e, e)
        assertTrue(mirror.sent.isEmpty())
    }

    @Test
    fun inputToolsSayTheyWorkOnAnySession(): Unit = runBlocking {
        val tools = client().listTools().tools.associateBy { it.name }
        for (name in listOf("tap", "swipe", "type_text", "press_key")) {
            val d = tools.getValue(name).description.orEmpty()
            assertTrue("through its session (mirror window or background)" in d, "$name: $d")
            assertFalse("through its mirror window" in d, "$name: $d")
        }
    }

    @Test
    fun viewOnlyWindowIsAnError(): Unit = runBlocking {
        val c = client()
        mirror.control = false
        val msg = "The phone's session isn't accepting input (it may be view-only)."
        assertEquals(msg, c.call("tap", "x" to 10, "y" to 10).error())
        assertEquals(msg, c.call("press_key", "key" to "back").error())
        assertEquals(msg, c.call("type_text", "text" to "hi").error())
        assertEquals(msg, c.call("swipe", "x1" to 1, "y1" to 1, "x2" to 2, "y2" to 2, "duration_ms" to 50).error())
        assertTrue(mirror.taps.isEmpty())
    }

    @Test
    fun offWhileThePromptWaitsRefusesTheAllow(): Unit = runBlocking {
        val c = client(mode = ChangeMode.Ask)
        val tap = h.bg().async { c.call("tap", "x" to 10, "y" to 10) }
        h.until { h.controller.confirm is NetConfirm.AgentControl }
        h.settings = h.settings.withLevel(AgentSwitch.Input, ChangeLevel.Off)
        h.onUi { h.controller.allowAgentControl(h.controller.confirm!!) }
        assertEquals(AgentToolsImpl.switchOff(AgentSwitch.Input), withTimeout(10_000) { tap.await() }.error())
        assertTrue(mirror.sent.isEmpty(), "nothing sent once the tool is Off")
    }

    @Test
    fun theFirstCallAsks(): Unit = runBlocking {
        val c = client(mode = ChangeMode.Ask)
        val tap = h.bg().async { c.call("tap", "x" to 10, "y" to 10) }
        h.until { h.controller.confirm is NetConfirm.AgentControl }
        assertEquals("Let Claude Code tap and type on Galaxy A15?", h.onUi { h.controller.confirm!!.title })
        assertTrue(mirror.sent.isEmpty(), "nothing sent before the user answers")
        h.onUi { h.controller.allowAgentControl(h.controller.confirm!!) }
        withTimeout(10_000) { tap.await() }.ok()
        assertEquals(2, mirror.sent.size)
        // The grant covers the next call: no second prompt.
        c.call("press_key", "key" to "back").ok()
        assertEquals(4, mirror.sent.size)
    }

    @Test
    fun switchOffRefuses(): Unit = runBlocking {
        val c = client { it.withSwitch(AgentSwitch.Input, false) }
        val e = c.call("tap", "x" to 10, "y" to 10).text
        assertEquals("\"Tap, swipe and type\" is Off in Scrcpy Vwr Settings › AI › Phone. Ask the user to set it to Ask or Allow.", e)
        assertTrue(mirror.sent.isEmpty())
    }

    /** A dump of [nodes] (each `text|desc|bounds|clickable`), nested as given by [inner] for the first. */
    private fun screen(vararg nodes: String): String = "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>" +
        "<hierarchy rotation=\"0\">" + nodes.joinToString("") + "</hierarchy>"

    private fun node(text: String = "", desc: String = "", bounds: String, inner: String = ""): String =
        "<node text=\"$text\" resource-id=\"\" class=\"android.widget.TextView\" package=\"com.example.app\" " +
            "content-desc=\"$desc\" checkable=\"false\" clickable=\"true\" enabled=\"true\" scrollable=\"false\" " +
            "bounds=\"$bounds\">$inner</node>"

    @Test
    fun failedMoveStillLiftsTheFinger(): Unit = runBlocking {
        val c = client()
        var moves = 0
        mirror.accept = { m -> !(m is ControlMessage.InjectTouch && m.action == InputMapper.ACTION_MOVE && ++moves == 3) }
        c.call("swipe", "x1" to 100, "y1" to 2000, "x2" to 100, "y2" to 400, "duration_ms" to 160).error()
        val m = sent().map { it as ControlMessage.InjectTouch }
        assertEquals(InputMapper.ACTION_UP, m.last().action, "the finger is lifted")
        assertEquals(m[m.size - 2].position, m.last().position, "where the last move landed")
        assertEquals(listOf(InputMapper.ACTION_DOWN, InputMapper.ACTION_MOVE, InputMapper.ACTION_MOVE, InputMapper.ACTION_UP), m.map { it.action })
    }

    @Test
    fun cancelledSwipeStillLiftsTheFinger(): Unit = runBlocking {
        val sent = java.util.Collections.synchronizedList(mutableListOf<Pair<Int, Position>>())
        val points = (0..100).map { Position(10, 1000 - it, 540, 1170) }
        val job = launch(Dispatchers.Default) { liftedSwipe(points) { action, p -> sent += action to p; true } }
        withTimeout(10_000) { while (sent.size < 3) delay(5) }
        job.cancelAndJoin()
        val (action, at) = sent.last()
        assertEquals(InputMapper.ACTION_UP, action)
        assertEquals(sent[sent.size - 2].second, at)
        assertTrue(sent.size < 50, "stopped early")
    }

    @Test
    fun landscapeFrameTurnsTheDeviceSize(): Unit = runBlocking {
        mirror.frameSizes["serial"] = IntSize(1170, 540)
        val c = client()
        c.call("tap", "x" to 2000, "y" to 500).ok()
        assertEquals(Position(1000, 250, 1170, 540), (sent().first() as ControlMessage.InjectTouch).position)
        c.call("tap", "x" to 2339, "y" to 1079).ok()
        assertTrue("outside the screen" in c.call("tap", "x" to 2340, "y" to 0).error())
    }

    @Test
    fun matchesOffScreenOrEmptyAreLeftOut(): Unit = runBlocking {
        val c = client(adb(screen(node("Save", bounds = "[0,0][0,0]"), node("Save", bounds = "[40,300][500,420]"), node("Away", bounds = "[2000,3000][2100,3100]"))))
        c.call("tap", "text" to "Save").ok()
        assertEquals(touch(InputMapper.ACTION_DOWN, 135, 180, 1f), sent().first())
        mirror.sent.clear()
        assertTrue("outside the screen" in c.call("tap", "text" to "Away").error())
        assertTrue(mirror.sent.isEmpty())
    }

    @Test
    fun offScreenTapNeverAsks(): Unit = runBlocking {
        val c = client(mode = ChangeMode.Ask)
        assertTrue("outside the screen" in c.call("tap", "x" to 5000, "y" to 10).error())
        assertTrue("outside the screen" in c.call("swipe", "x1" to 1, "y1" to 1, "x2" to 1, "y2" to 9999).error())
        assertNull(h.onUi { h.controller.confirm })
        assertTrue(mirror.sent.isEmpty())
    }

    @Test
    fun exactBeatsContains(): Unit = runBlocking {
        val c = client(adb(screen(node("Save as", bounds = "[40,600][500,700]"), node("Save", bounds = "[40,300][500,420]"))))
        c.call("tap", "text" to "save").ok()
        assertEquals(touch(InputMapper.ACTION_DOWN, 135, 180, 1f), sent().first())
    }

    @Test
    fun aMatchInsideAnotherCountsOnce(): Unit = runBlocking {
        val nested = node(desc = "Save", bounds = "[0,300][540,420]", inner = node("Save", bounds = "[40,320][500,400]"))
        val c = client(adb(screen(nested)))
        c.call("tap", "text" to "Save").ok()
        // The outer element's center (270, 360).
        assertEquals(touch(InputMapper.ACTION_DOWN, 135, 180, 1f), sent().first())
    }

    @Test
    fun typingThatStopsSaysHowFarItGot(): Unit = runBlocking {
        val c = client()
        var chunks = 0
        mirror.accept = { m -> !(m is ControlMessage.InjectText && ++chunks == 3) }
        assertEquals(
            "Typed 200 of 250 characters before the phone's session stopped accepting input.",
            c.call("type_text", "text" to "a".repeat(250)).error(),
        )
    }

    private fun field(focused: Boolean, cls: String = "android.widget.EditText") =
        "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation=\"0\">" +
            "<node text=\"\" resource-id=\"com.example.app:id/name\" class=\"$cls\" package=\"com.example.app\" " +
            "content-desc=\"\" checkable=\"false\" clickable=\"true\" enabled=\"true\" focusable=\"true\" " +
            "focused=\"$focused\" scrollable=\"false\" bounds=\"[40,300][1040,420]\"/></hierarchy>"

    @Test
    fun typingWithNoFocusedFieldSaysSo(): Unit = runBlocking {
        val c = client(adb(field(focused = false)))
        assertEquals("Typed 2 characters, but couldn't confirm a text field had focus.", c.call("type_text", "text" to "hi").ok().text)
        assertEquals(listOf(ControlMessage.InjectText("hi")), sent(), "still typed")
    }

    @Test
    fun typingIntoAFocusedFieldIsPlain(): Unit = runBlocking {
        for (cls in listOf("android.widget.EditText", "android.widget.AutoCompleteTextView", "android.widget.SearchView\$SearchAutoComplete", "androidx.appcompat.widget.SearchView\$SearchAutoComplete")) {
            assertEquals("Typed 2 characters.", client(adb(field(focused = true, cls = cls))).call("type_text", "text" to "hi").ok().text, cls)
            harness?.close()
        }
        // A Compose or WebView field reads as EditText too; an unreadable screen says nothing about focus.
        val unreadable = FakeAgentAdb("wm size" to "Physical size: 1080x2340\n", "uiautomator dump" to "ERROR: null root node")
        assertEquals("Typed 2 characters.", client(unreadable).call("type_text", "text" to "hi").ok().text)
    }

    @Test
    fun aStuckScreenReadStillTypes(): Unit = runBlocking {
        val fake = adb()
        val stuck = object : AgentAdb by fake {
            override suspend fun shell(serial: String, cmd: String): String =
                if (cmd.startsWith("uiautomator dump")) awaitCancellation() else fake.shell(serial, cmd)
        }
        val c = client(stuck)
        val started = System.nanoTime()
        assertEquals("Typed 2 characters.", c.call("type_text", "text" to "hi").ok().text)
        assertTrue(System.nanoTime() - started < 10_000_000_000L, "the read gives up after a few seconds")
        assertEquals(listOf(ControlMessage.InjectText("hi")), sent())
    }

    /** A label [40,620][540,780] (center 290, 700) inside a clickable container at [outer]. */
    private fun labelIn(outer: String, enabled: Boolean = true) =
        "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation=\"0\">" +
            "<node text=\"\" resource-id=\"\" class=\"android.widget.LinearLayout\" package=\"com.example.app\" content-desc=\"\" " +
            "checkable=\"false\" clickable=\"true\" enabled=\"$enabled\" scrollable=\"false\" bounds=\"$outer\">" +
            "<node text=\"\" resource-id=\"\" class=\"android.widget.FrameLayout\" package=\"com.example.app\" content-desc=\"\" " +
            "checkable=\"false\" clickable=\"false\" enabled=\"true\" scrollable=\"false\" bounds=\"[0,600][600,800]\">" +
            "<node text=\"Network\" resource-id=\"\" class=\"android.widget.TextView\" package=\"com.example.app\" content-desc=\"\" " +
            "checkable=\"false\" clickable=\"false\" enabled=\"true\" scrollable=\"false\" bounds=\"[40,620][540,780]\"/>" +
            "</node></node></hierarchy>"

    @Test
    fun tapByTextTapsTheClickableRowAroundIt(): Unit = runBlocking {
        val c = client(adb(labelIn("[0,600][1080,800]")))
        val r = c.call("tap", "text" to "Network").ok().text
        // The row's center (540, 700) is (270, 350) on the frame, not the label's (145, 350).
        assertEquals(touch(InputMapper.ACTION_DOWN, 270, 350, 1f), sent().first())
        assertTrue("[0,600][1080,800]" in r, r)
    }

    @Test
    fun aHugeOrDisabledContainerIsNotTapped(): Unit = runBlocking {
        for (screen in listOf(labelIn("[0,0][1080,2340]"), labelIn("[0,600][1080,800]", enabled = false))) {
            val c = client(adb(screen))
            val r = c.call("tap", "text" to "Network").ok().text
            assertEquals(touch(InputMapper.ACTION_DOWN, 145, 350, 1f), sent().first(), screen)
            assertTrue("[40,620][540,780]" in r, r)
            mirror.sent.clear()
            harness?.close()
        }
    }

    @Test
    fun typeTextKeepsSpaces(): Unit = runBlocking {
        val c = client()
        c.call("type_text", "text" to "  two words  ").ok()
        c.call("type_text", "text" to "   ").ok()
        assertEquals(listOf("  two words  ", "   "), sent().map { (it as ControlMessage.InjectText).text })
        assertTrue("text" in c.call("type_text", "text" to "").error())
    }

    @Test
    fun actsOnThePhoneTheUserApproved(): Unit = runBlocking {
        // serial left out: the gate asks about "serial", the only phone with a window.
        val other = Device("other", DeviceState.Device, "device", "Pixel", "p", 1, false)
        var attached = listOf(device, other)
        mirror.open += "other"
        mirror.frameSizes["other"] = IntSize(540, 1170)
        val c = client(mode = ChangeMode.Ask, devices = { attached })
        val call = h.bg().async { c.call("type_text", "text" to "hi") }
        h.until { h.controller.confirm is NetConfirm.AgentControl }
        // While the user decides, a second window opens and "serial" is unplugged: resolving again would pick "other".
        h.openWindowFor("other")
        attached = listOf(other)
        h.onUi { h.controller.allowAgentControl(h.controller.confirm!!) }
        withTimeout(10_000) { call.await() }
        assertTrue(mirror.sent.none { it.first == "other" }, "never the phone the user wasn't asked about")
        assertEquals(listOf("serial"), mirror.sent.map { it.first }.distinct())
    }

    @Test
    fun typingStopsWhenTheWindowCloses(): Unit = runBlocking {
        val c = client()
        var chunks = 0
        mirror.accept = { m ->
            if (m is ControlMessage.InjectText && ++chunks == 2) mirror.open.remove("serial")
            true
        }
        val e = c.call("type_text", "text" to "a".repeat(250)).error()
        assertEquals("Typed 200 of 250 characters, then stopped: The session on serial ended (its mirror window closed or its background session ended).", e)
        assertEquals(2, sent().size)
    }

    @Test
    fun aClosedWindowIsNotViewOnly(): Unit = runBlocking {
        val c = client()
        mirror.accept = {
            mirror.open.remove("serial")
            false
        }
        val closed = "The session on serial ended (its mirror window closed or its background session ended)."
        assertEquals(closed, c.call("press_key", "key" to "back").error())
        mirror.open += "serial"
        assertEquals(closed, c.call("type_text", "text" to "hi").error())
        mirror.open += "serial"
        assertEquals(closed, c.call("tap", "x" to 10, "y" to 10).error())
    }

    @Test
    fun typingStopsWhenTheUserTakesBack(): Unit = runBlocking {
        val c = client(mode = ChangeMode.Ask)
        var chunks = 0
        mirror.accept = { m ->
            if (m is ControlMessage.InjectText && ++chunks == 1) h.gate.takeBack("serial", "claude-code")
            true
        }
        val call = h.bg().async { c.call("type_text", "text" to "a".repeat(250)) }
        h.until { h.controller.confirm is NetConfirm.AgentControl }
        h.onUi { h.controller.allowAgentControl(h.controller.confirm!!) }
        val e = withTimeout(10_000) { call.await() }.error()
        assertEquals("Typed 100 of 250 characters, then stopped: The user took back control of serial, so the rest wasn't sent.", e)
        assertEquals(1, sent().size)
    }

    @Test
    fun swipeStopsWhenTheWindowCloses(): Unit = runBlocking {
        val c = client()
        var moves = 0
        mirror.accept = { m ->
            if (m is ControlMessage.InjectTouch && m.action == InputMapper.ACTION_MOVE && ++moves == 2) mirror.open.remove("serial")
            true
        }
        val e = c.call("swipe", "x1" to 100, "y1" to 2000, "x2" to 100, "y2" to 400, "duration_ms" to 160).error()
        assertEquals("Stopped the swipe: The session on serial ended (its mirror window closed or its background session ended).", e)
        // The lift can't reach a closed window; nothing more was sent.
        val actions = sent().map { (it as ControlMessage.InjectTouch).action }
        assertEquals(listOf(InputMapper.ACTION_DOWN, InputMapper.ACTION_MOVE, InputMapper.ACTION_MOVE), actions)
    }

    @Test
    fun swipeStopsWhenTheUserTakesBackAndLifts(): Unit = runBlocking {
        val c = client(mode = ChangeMode.Ask)
        var moves = 0
        mirror.accept = { m ->
            if (m is ControlMessage.InjectTouch && m.action == InputMapper.ACTION_MOVE && ++moves == 2) h.gate.takeBack("serial", "claude-code")
            true
        }
        val call = h.bg().async { c.call("swipe", "x1" to 100, "y1" to 2000, "x2" to 100, "y2" to 400, "duration_ms" to 160) }
        h.until { h.controller.confirm is NetConfirm.AgentControl }
        h.onUi { h.controller.allowAgentControl(h.controller.confirm!!) }
        val e = withTimeout(10_000) { call.await() }.error()
        assertEquals("Stopped the swipe: The user took back control of serial, so the rest wasn't sent.", e)
        val m = sent().map { it as ControlMessage.InjectTouch }
        val actions = listOf(InputMapper.ACTION_DOWN, InputMapper.ACTION_MOVE, InputMapper.ACTION_MOVE, InputMapper.ACTION_UP)
        assertEquals(actions, m.map { it.action })
        assertEquals(m[2].position, m.last().position, "lifted where the last move landed")
    }
}
