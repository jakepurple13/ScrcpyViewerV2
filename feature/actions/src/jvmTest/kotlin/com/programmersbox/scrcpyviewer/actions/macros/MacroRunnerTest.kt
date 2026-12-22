package com.programmersbox.scrcpyviewer.actions.macros

import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MacroRunnerTest {
    private val commands = mutableListOf<String>()
    private val shell: suspend (String, String) -> String = { _, cmd ->
        commands += cmd
        when {
            "uiautomator dump" in cmd -> screenXml(xmlNode("[0,100][1080,200]", text = "Hi"))
            cmd == "dumpsys window displays" -> "  Display: mDisplayId=0\n    init=1080x2340 440dpi cur=2340x1080 app=2340x1080 rng=1080x1017-2340x2277\n"
            else -> ""
        }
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
        // The phone is turned: the current display is 2340x1080, and no layout read is needed for a position.
        assertTrue("input tap 1170 540" in commands, commands.toString())
        assertTrue(commands.none { "uiautomator" in it }, commands.toString())
    }

    @Test
    fun viewOnlySessionPlaysOverAdb(): Unit = runBlocking {
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        val viewOnly = com.programmersbox.scrcpyviewer.scrcpy.ScrcpySession(
            "s1", com.programmersbox.scrcpyviewer.options.OptionValues(mapOf("no-control" to null)),
            { _, _ -> error("not started") }, { _, _ -> null }, { _, _ -> null }, scope,
        )
        assertEquals(null, viewOnly.stepInputOrNull())
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    @Test
    fun playingListsTheSerial() = kotlinx.coroutines.test.runTest {
        val runner = MacroRunner({ null }, shell)
        val play = backgroundScope.launch { runner.play("s", listOf(WaitFor(1_000)), PlayTiming.KeepMyTiming) }
        testScheduler.runCurrent()
        assertEquals(setOf("s"), runner.playing.value)
        testScheduler.advanceTimeBy(1_100); play.join()
        assertEquals(emptySet(), runner.playing.value)
        val stopped = backgroundScope.launch { runner.play("s", listOf(WaitFor(5_000)), PlayTiming.KeepMyTiming) }
        testScheduler.runCurrent()
        stopped.cancel(); stopped.join()
        assertEquals(emptySet(), runner.playing.value)
    }

    @Test
    fun readsTheScreenThroughTheDumper(): Unit = runBlocking {
        val asked = mutableListOf<String>()
        val dumper = com.programmersbox.scrcpyviewer.inspect.ScreenDumper { asked += it; screenXml(xmlNode("[0,100][1080,200]", text = "Live")) }
        val runner = MacroRunner({ null }, shell, dumper = dumper)
        val result = runner.play("s1", listOf(WaitForText("Live", timeoutMs = 2_000)), PlayTiming.KeepMyTiming)
        assertEquals(PlayResult.Done, result)
        assertEquals("s1", asked.first())
        assertTrue(commands.none { "uiautomator" in it }, commands.toString())
    }
}
