package com.programmersbox.scrcpyviewer.actions.macros

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MacroRunnerTest {
    private val commands = mutableListOf<String>()
    private val shell: suspend (String, String) -> String = { _, cmd ->
        commands += cmd
        if ("uiautomator dump" in cmd) screenXml(xmlNode("[0,100][1080,200]", text = "Hi")) else ""
    }

    @Test
    fun sessionWhenOpen() {
        val runner = MacroRunner({ if (it == "s1") FakeStepInput(viaSession = true) else null }, shell)
        assertTrue(runner.inputFor("s1").viaSession)
        assertFalse(runner.inputFor("s2").viaSession)
    }

    @Test
    fun adbPathRunsInputCommands(): Unit = runBlocking {
        val runner = MacroRunner({ null }, shell)
        assertEquals(PlayResult.Done, runner.play("s2", listOf(Tap(Point(0.5f, 0.5f))), PlayTiming.KeepMyTiming))
        assertTrue("input tap 540 1170" in commands, commands.toString())
    }
}
