package com.programmersbox.scrcpyviewer.actions.macros

import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.Position
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class StepInputTest {
    private val commands = mutableListOf<String>()
    private val adb = AdbStepInput({ commands += it; "" }, { IntSize(1080, 2340) })

    private val sent = mutableListOf<ControlMessage>()
    private var open = true
    private var frame: IntSize? = IntSize(540, 1170)
    private var signature: Long? = 0L
    private val session = SessionStepInput({ if (open) sent.add(it) else false }, { frame }, { signature })

    @Test
    fun adbCommands() = runTest {
        adb.tap(Point(0.5f, 0.25f))
        adb.swipe(Point(0.5f, 0.8f), Point(0.5f, 0.2f), 300)
        adb.longPress(Point(0.5f, 0.5f), 600)
        adb.key(4)
        assertEquals(
            listOf("input tap 540 585", "input swipe 540 1872 540 468 300", "input swipe 540 1170 540 1170 600", "input keyevent 4"),
            commands,
        )
        assertFalse(adb.viaSession)
    }

    @Test
    fun adbTextEscaping() = runTest {
        adb.type("it's a test")
        assertEquals(listOf("input text 'it'\\''s%sa%stest'"), commands)
    }

    @Test
    fun adbCanType() {
        assertTrue(adb.canType("hello@x.com"))
        assertFalse(adb.canType("héllo"))
        assertFalse(adb.canType("hi 👋"))
    }

    @Test
    fun sessionTapSendsDownUp() = runTest {
        session.tap(Point(0.5f, 0.5f))
        val touches = sent.filterIsInstance<ControlMessage.InjectTouch>()
        assertEquals(listOf(0, 1), touches.map { it.action })
        touches.forEach {
            assertEquals(Position(270, 585, 540, 1170), it.position)
            assertEquals(ControlMessage.POINTER_ID_VIRTUAL_FINGER, it.pointerId)
        }
        assertTrue(session.viaSession)
    }

    @Test
    fun sessionCanTypeAnything() = runTest {
        assertTrue(session.canType("hi 👋"))
        val text = "a".repeat(99) + "👋" + "b".repeat(149)
        session.type(text)
        val chunks = sent.filterIsInstance<ControlMessage.InjectText>().map { it.text }
        assertEquals(text, chunks.joinToString(""))
        chunks.forEach { assertTrue(it.length <= 100); assertFalse(Character.isHighSurrogate(it.last())) }
    }

    @Test
    fun sessionInputReportsClosed() = runTest {
        open = false
        assertFailsWith<InputClosedException> { session.tap(Point(0.5f, 0.5f)) }
        open = true
        frame = null
        assertFailsWith<InputClosedException> { session.tap(Point(0.5f, 0.5f)) }
    }

    @Test
    fun stopMidSwipeLiftsTheFinger() = runTest {
        val job = launch { session.swipe(Point(0.5f, 0.8f), Point(0.5f, 0.2f), 1000) }
        advanceTimeBy(200)
        job.cancel()
        job.join()
        val last = sent.last() as ControlMessage.InjectTouch
        assertEquals(1, last.action)
    }

    @Test
    fun sessionSettleWaitsForQuiet() = runTest {
        // scrcpy re-sends a still screen every 100 ms: settle looks at what the frame shows, not at new frames.
        signature = 1L
        val start = testScheduler.currentTime
        session.settle()
        assertTrue(testScheduler.currentTime - start in 300..500, "still screen settled at ${testScheduler.currentTime - start} ms")

        val changing = launch { repeat(10) { signature = 100L + it; delay(100) } }
        val s1 = testScheduler.currentTime
        session.settle()
        val took = testScheduler.currentTime - s1
        assertTrue(took in 1000..1500, "settled at $took ms")
        changing.join()

        val endless = launch { var i = 1000L; while (true) { signature = i++; delay(100) } }
        val s2 = testScheduler.currentTime
        session.settle()
        assertEquals(5_000, testScheduler.currentTime - s2)
        endless.cancel()
    }

    @Test
    fun adbRefusalIsAnError() = runTest {
        val refusing = AdbStepInput({ "java.lang.SecurityException: Injecting to another application requires INJECT_EVENTS permission\n" }, { IntSize(1080, 2340) })
        val e = assertFailsWith<InputRefusedException> { refusing.tap(Point(0.5f, 0.5f)) }
        assertTrue("INJECT_EVENTS" in e.message.orEmpty(), e.message)
    }
}
