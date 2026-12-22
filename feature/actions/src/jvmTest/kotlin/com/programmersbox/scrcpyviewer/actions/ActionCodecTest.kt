package com.programmersbox.scrcpyviewer.actions

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ActionCodecTest {
    private val example = """
        {
          "format": "scrcpy-viewer.actions",
          "version": 1,
          "actions": [
            { "id": "a1", "name": "Stay awake", "type": "toggle", "icon": "battery_full",
              "on": "svc power stayon true", "off": "svc power stayon false",
              "read": "settings get global stay_on_while_plugged_in",
              "onWhen": { "mode": "equals", "value": "7" } },
            { "id": "a2", "name": "Clear app data", "type": "once",
              "command": "pm clear {package}", "output": "toast", "confirm": true,
              "variables": { "package": { "label": "App to clear", "kind": "app" } } }
          ]
        }
    """.trimIndent()

    @Test
    fun `round trips both kinds`() {
        val actions = listOf(
            ToggleAction(
                "a1", "Stay awake", "battery_full", "svc power stayon true", "svc power stayon false",
                "settings get global stay_on_while_plugged_in", OnWhen(MatchMode.Equals, "7"),
            ),
            RunOnceAction(
                "a2", "Clear app data", "delete", "pm clear {package}", OutputTarget.Toast, true,
                mapOf("package" to Variable("App to clear", VariableKind.App)),
            ),
        )
        assertEquals(actions, ActionCodec.decode(ActionCodec.encode(actions)))
    }

    @Test
    fun `source defaults to user when absent`() {
        assertEquals(ActionSource.User, ActionCodec.decode(example)[0].source)
    }

    @Test
    fun `source ai round trips`() {
        val a = RunOnceAction("x", "X", command = "echo", source = ActionSource.Ai)
        assertEquals(listOf(a), ActionCodec.decode(ActionCodec.encode(listOf(a))))
        assertTrue("\"source\": \"ai\"" in ActionCodec.encode(listOf(a)))
    }

    @Test
    fun `decodes the spec example file`() {
        val actions = ActionCodec.decode(example)
        val toggle = assertIs<ToggleAction>(actions[0])
        assertEquals("settings get global stay_on_while_plugged_in", toggle.read)
        assertEquals(OnWhen(MatchMode.Equals, "7"), toggle.onWhen)
        val once = assertIs<RunOnceAction>(actions[1])
        assertEquals(VariableKind.App, once.variables["package"]!!.kind)
        assertEquals("play_arrow", once.icon)
    }

    @Test
    fun `rejects newer version`() {
        val e = assertFailsWith<ActionFileException> {
            ActionCodec.decode(example.replace("\"version\": 1", "\"version\": 2"))
        }
        assertEquals("This file is from a newer version of Scrcpy Vwr", e.message)
    }

    @Test
    fun `rejects wrong format`() {
        val e = assertFailsWith<ActionFileException> {
            ActionCodec.decode(example.replace("scrcpy-viewer.actions", "x"))
        }
        assertEquals("Not a Scrcpy Vwr actions file", e.message)
    }

    @Test
    fun `rejects non json`() {
        val e = assertFailsWith<ActionFileException> { ActionCodec.decode("nope") }
        assertEquals("Not a Scrcpy Vwr actions file", e.message)
    }

    @Test
    fun `names the bad action`() {
        val e = assertFailsWith<ActionFileException> {
            ActionCodec.decode(example.replace("\"command\": \"pm clear {package}\",", ""))
        }
        assertTrue(e.message!!.startsWith("Action 2:"), e.message)
    }

    @Test
    fun `ignores unknown fields`() {
        val text = example.replace("\"version\": 1,", "\"version\": 1, \"extra\": true,")
            .replace("\"name\": \"Stay awake\",", "\"name\": \"Stay awake\", \"future\": 1,")
        assertEquals(2, ActionCodec.decode(text).size)
    }

    @Test
    fun `decodeInbox reads author`() {
        val file = ActionCodec.decodeInbox(example.replace("\"version\": 1,", "\"version\": 1, \"author\": \"Claude Code\","))
        assertEquals("Claude Code", file.author)
        assertEquals(2, file.actions.size)
    }

    @Test
    fun `decodeInbox without author is null`() {
        assertEquals(null, ActionCodec.decodeInbox(example).author)
    }

    @Test
    fun stepsRoundTrip() {
        val macro = StepsAction(
            "m1", "Add a tent",
            steps = listOf(
                com.programmersbox.scrcpyviewer.actions.macros.Tap(
                    com.programmersbox.scrcpyviewer.actions.macros.Point(0.5f, 0.2f),
                    com.programmersbox.scrcpyviewer.actions.macros.StepTarget(resourceId = "com.x:id/add", text = "Add"),
                ),
                com.programmersbox.scrcpyviewer.actions.macros.Type(null),
            ),
        )
        val text = ActionCodec.encode(listOf(macro))
        kotlin.test.assertTrue("\"type\": \"steps\"" in text, text)
        kotlin.test.assertEquals(listOf<CustomAction>(macro), ActionCodec.decode(text))
    }

    private fun file(vararg actions: String) =
        """{"format": "scrcpy-viewer.actions", "version": 1, "actions": [${actions.joinToString(",")}]}"""

    private val once = """{"id": "o", "name": "Reboot", "type": "once", "command": "reboot"}"""
    private val timer = """{"id": "t", "name": "Later", "type": "timer", "seconds": 5}"""
    private val pinchMacro = """{"id": "p", "name": "Zoom", "type": "steps", "steps": [{"type": "pinch", "scale": 2.0}]}"""

    @Test
    fun `unknown kinds are skipped and counted`() {
        val d = ActionCodec.decodeAll(file(timer, pinchMacro, once))
        assertEquals(listOf("o"), d.actions.map { it.id })
        assertEquals("1 action and 1 macro need a newer Scrcpy Vwr", d.needsNewer)
        assertEquals("1 macro needs a newer Scrcpy Vwr", ActionCodec.decodeAll(file(pinchMacro, once)).needsNewer)
        assertEquals(
            "2 macros need a newer Scrcpy Vwr",
            ActionCodec.decodeAll(file(pinchMacro, pinchMacro.replace("\"p\"", "\"q\""))).needsNewer,
        )
        assertEquals(null, ActionCodec.decodeAll(file(once)).needsNewer)
    }

    @Test
    fun `a malformed action still fails the file`() {
        val e = assertFailsWith<ActionFileException> {
            ActionCodec.decodeAll(file(once, """{"id": "x", "type": "once", "command": "reboot"}"""))
        }
        assertTrue(e.message!!.startsWith("Action 2:"), e.message)
    }

    @Test
    fun `a missing type fails the file with its number, not as a newer app`() {
        val noType = assertFailsWith<ActionFileException> {
            ActionCodec.decodeAll(file(once, """{"id": "x", "name": "N", "command": "reboot"}"""))
        }
        assertEquals("Action 2: missing \"type\"", noType.message)
        val noStepType = assertFailsWith<ActionFileException> {
            ActionCodec.decodeAll(file("""{"id": "m", "name": "M", "type": "steps", "steps": [{"type": "key", "keycode": 4}, {"keycode": 4}]}"""))
        }
        assertEquals("Action 1, step 2: missing \"type\"", noStepType.message)
    }

    @Test
    fun `decode clamps step times`() {
        val m = com.programmersbox.scrcpyviewer.actions.macros.Point(1.7f, -0.2f)
        val raw = StepsAction(
            "m", "Times",
            steps = listOf(
                com.programmersbox.scrcpyviewer.actions.macros.WaitFor(900_000),
                com.programmersbox.scrcpyviewer.actions.macros.WaitForText("Hi", timeoutMs = 0),
                com.programmersbox.scrcpyviewer.actions.macros.LongPress(com.programmersbox.scrcpyviewer.actions.macros.Point(0.5f, 0.5f), durationMs = 99_000),
                com.programmersbox.scrcpyviewer.actions.macros.Tap(m, delayMs = -5),
                com.programmersbox.scrcpyviewer.actions.macros.Key(4, delayMs = 500_000),
            ),
        )
        val back = assertIs<StepsAction>(ActionCodec.decode(ActionCodec.encode(listOf(raw))).single())
        assertEquals(
            listOf(
                com.programmersbox.scrcpyviewer.actions.macros.WaitFor(30_000),
                com.programmersbox.scrcpyviewer.actions.macros.WaitForText("Hi", timeoutMs = 1_000),
                com.programmersbox.scrcpyviewer.actions.macros.LongPress(com.programmersbox.scrcpyviewer.actions.macros.Point(0.5f, 0.5f), durationMs = 10_000),
                com.programmersbox.scrcpyviewer.actions.macros.Tap(com.programmersbox.scrcpyviewer.actions.macros.Point(1f, 0f), delayMs = 0),
                com.programmersbox.scrcpyviewer.actions.macros.Key(4, delayMs = 60_000),
            ),
            back.steps,
        )
    }

    @Test
    fun `typed text can be left out`() {
        val macro = StepsAction(
            "m", "Login",
            steps = listOf(com.programmersbox.scrcpyviewer.actions.macros.Type("hunter2"), com.programmersbox.scrcpyviewer.actions.macros.Key(4)),
        )
        assertEquals(1, typedTextSteps(listOf(macro)))
        val text = ActionCodec.encode(listOf(macro), leaveTypedTextOut = true)
        assertTrue("hunter2" !in text, text)
        val back = assertIs<StepsAction>(ActionCodec.decode(text).single())
        assertEquals(com.programmersbox.scrcpyviewer.actions.macros.Type(null), back.steps[0])
        assertEquals(0, typedTextSteps(listOf(back)))
        assertTrue("hunter2" in ActionCodec.encode(listOf(macro)), "kept by default")
    }
}
