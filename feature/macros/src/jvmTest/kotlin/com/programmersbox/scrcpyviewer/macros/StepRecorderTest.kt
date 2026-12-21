package com.programmersbox.scrcpyviewer.macros

import com.programmersbox.scrcpyviewer.scrcpy.InputSender

import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.actions.macros.Key
import com.programmersbox.scrcpyviewer.actions.macros.LongPress
import com.programmersbox.scrcpyviewer.actions.macros.Swipe
import com.programmersbox.scrcpyviewer.actions.macros.Tap
import com.programmersbox.scrcpyviewer.actions.macros.Type
import com.programmersbox.scrcpyviewer.actions.macros.WaitForText
import com.programmersbox.scrcpyviewer.actions.macros.screen
import com.programmersbox.scrcpyviewer.actions.macros.xmlNode
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.Position
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class StepRecorderTest {
    private val display = IntSize(1080, 2340)
    private val addTree = screen(xmlNode("[0,1800][1080,1900]", id = "com.x:id/add", text = "Add"))
    private val rec = StepRecorder()

    private fun touch(action: Int, x: Int, y: Int, pointer: Long = -1) =
        ControlMessage.InjectTouch(action, pointer, Position(x, y, 1080, 2340), if (action == 1) 0f else 1f, 0, 0)

    private fun tap(x: Int, y: Int, at: Long, gen: Long, latest: Snapshot?, held: Long = 80) {
        rec.onSent(touch(0, x, y), at, gen, latest)
        rec.onSent(touch(1, x, y), at + held, gen, latest)
    }

    @Test
    fun tapWithFreshReadGetsTarget() {
        tap(540, 1850, 0, 3, Snapshot(addTree, 3, display))
        val step = assertIs<Tap>(rec.steps.value.single())
        assertEquals(0.5f, step.at.x)
        assertEquals(1850f / 2340, step.at.y, 0.0001f)
        assertEquals("com.x:id/add", step.target?.resourceId)
        assertEquals("Add", step.target?.text)
    }

    @Test
    fun staleReadIsPositionOnly() {
        tap(540, 1850, 0, 4, Snapshot(addTree, 3, display))
        assertNull(assertIs<Tap>(rec.steps.value.single()).target)
    }

    @Test
    fun tapOnTextInsideButtonTargetsTheText() {
        val tree = screen(
            """<node index="0" text="" resource-id="com.x:id/buy" class="android.widget.LinearLayout" package="com.x" content-desc="" """ +
                """checkable="false" checked="false" clickable="true" enabled="true" focusable="true" focused="false" scrollable="false" """ +
                """long-clickable="false" password="false" selected="false" bounds="[0,1000][1080,1200]">""" +
                """<node index="0" text="Buy now" resource-id="" class="android.widget.TextView" package="com.x" content-desc="" """ +
                """checkable="false" checked="false" clickable="false" enabled="true" focusable="false" focused="false" scrollable="false" """ +
                """long-clickable="false" password="false" selected="false" bounds="[100,1050][980,1150]"></node></node>""",
        )
        tap(540, 1100, 0, 1, Snapshot(tree, 1, display))
        // The words under the finger find it again; the button's bare id would match any row sharing it.
        assertEquals("Buy now", assertIs<Tap>(rec.steps.value.single()).target?.text)
    }

    @Test
    fun settingsRowTargetsItsTitle() {
        // A Settings row: a clickable container with no id or words, its title a child TextView.
        val tree = screen(
            xmlNode(
                "[0,600][1080,800]", cls = "android.widget.LinearLayout",
                children = xmlNode("[200,640][900,700]", id = "android:id/title", text = "Network &amp; internet"),
            ).replace("clickable=\"true\" enabled=\"true\" focusable=\"true\" focused=\"false\" scrollable=\"false\" long-clickable=\"false\" password=\"false\" selected=\"false\" bounds=\"[200,640]", "clickable=\"false\" enabled=\"true\" focusable=\"false\" focused=\"false\" scrollable=\"false\" long-clickable=\"false\" password=\"false\" selected=\"false\" bounds=\"[200,640]"),
        )
        tap(540, 670, 0, 1, Snapshot(tree, 1, display))
        val t = assertIs<Tap>(rec.steps.value.single()).target
        assertEquals("Network & internet", t?.text)
        assertEquals("android:id/title", t?.resourceId)
    }

    @Test
    fun wordlessButtonKeepsTheClickable() {
        val tree = screen(xmlNode("[0,1000][1080,1200]", id = "com.x:id/fab", cls = "android.widget.ImageButton"))
        tap(540, 1100, 0, 1, Snapshot(tree, 1, display))
        assertEquals("com.x:id/fab", assertIs<Tap>(rec.steps.value.single()).target?.resourceId)
    }

    @Test
    fun longPressOver500() {
        tap(540, 1850, 0, 1, null, held = 700)
        assertEquals(700, assertIs<LongPress>(rec.steps.value.single()).durationMs)
        tap(540, 1850, 2000, 1, null, held = 400)
        assertIs<Tap>(rec.steps.value.last())
    }

    @Test
    fun dragIsSwipe() {
        rec.onSent(touch(0, 540, 1800), 0, 1, null)
        rec.onSent(touch(2, 540, 1000), 100, 1, null)
        rec.onSent(touch(1, 540, 400), 250, 1, null)
        val s = assertIs<Swipe>(rec.steps.value.single())
        assertEquals(1800f / 2340, s.from.y, 0.0001f)
        assertEquals(400f / 2340, s.to.y, 0.0001f)
        assertEquals(250, s.durationMs)
    }

    @Test
    fun secondFingerIgnored() {
        rec.onSent(touch(0, 300, 1000, pointer = 1), 0, 1, null)
        rec.onSent(touch(0, 800, 1000, pointer = 2), 10, 1, null)
        rec.onSent(touch(2, 900, 1200, pointer = 2), 20, 1, null)
        rec.onSent(touch(1, 900, 1200, pointer = 2), 30, 1, null)
        rec.onSent(touch(1, 300, 1000, pointer = 1), 60, 1, null)
        val t = assertIs<Tap>(rec.steps.value.single())
        assertEquals(300f / 1080, t.at.x, 0.0001f)
    }

    @Test
    fun keysAndBack() {
        rec.onSent(ControlMessage.InjectKeycode(0, 66, 0, 0), 0, 1, null)
        rec.onSent(ControlMessage.InjectKeycode(0, 66, 1, 0), 10, 1, null)
        rec.onSent(ControlMessage.InjectKeycode(1, 66, 0, 0), 20, 1, null)
        rec.onSent(ControlMessage.BackOrScreenOn(0), 30, 1, null)
        rec.onSent(ControlMessage.BackOrScreenOn(1), 40, 1, null)
        assertEquals(listOf(66, 4), rec.steps.value.map { assertIs<Key>(it).keycode })
    }

    @Test
    fun textMerges() {
        rec.onSent(ControlMessage.InjectText("he"), 0, 1, null)
        rec.onSent(ControlMessage.InjectText("llo"), 10, 1, null)
        assertEquals("hello", assertIs<Type>(rec.steps.value.single()).text)
    }

    @Test
    fun delays() {
        tap(540, 1850, 0, 1, null)
        tap(540, 1850, 80 + 1200, 1, null)
        assertEquals(0, rec.steps.value[0].delayMs)
        assertEquals(1200, rec.steps.value[1].delayMs)
    }

    @Test
    fun undoAndWait() {
        rec.addWait("Added")
        assertEquals(WaitForText("Added", 10_000), rec.steps.value.single())
        rec.undo()
        assertEquals(emptyList(), rec.steps.value)
    }

    @Test
    fun finishEndsHeldPress() {
        rec.onSent(touch(0, 540, 1850), 0, 1, null)
        assertEquals(900, assertIs<LongPress>(rec.finish(900).single()).durationMs)
    }

    private fun key(code: Int, meta: Int = 0) {
        rec.onSent(ControlMessage.InjectKeycode(0, code, 0, meta), 0, 1, null)
        rec.onSent(ControlMessage.InjectKeycode(1, code, 0, meta), 5, 1, null)
    }

    @Test
    fun mixedModeLettersBecomeText() {
        // Default (Mixed) key mode: letters and space go as keycodes with shift in the metastate, digits as text.
        key(59, 1) // shift down/up as its own key
        key(36, 1) // H with shift
        key(37) // i
        rec.onSent(ControlMessage.InjectText("2"), 6, 1, null)
        key(62) // space
        key(52, 0x100000) // x with caps lock: X
        assertEquals(listOf(Type("Hi2 X", 0)), rec.steps.value)
    }

    @Test
    fun shortcutsStayKeys() {
        key(29, 0x1000) // ctrl+A
        key(66) // enter
        assertEquals(listOf(29, 66), rec.steps.value.map { assertIs<Key>(it).keycode })
    }

    @Test
    fun lostUpDoesNotStopRecording() {
        rec.onSent(touch(0, 540, 1850), 0, 1, null) // its UP was dropped
        tap(540, 1000, 1000, 1, null)
        tap(540, 500, 2000, 1, null)
        assertEquals(3, rec.steps.value.size)
    }

    @Test
    fun stepsKeepTheirStartAndSender() {
        rec.onSent(touch(0, 540, 1170), 100, 0, null, InputSender.Macro)
        rec.onSent(touch(1, 540, 1170), 150, 0, null, InputSender.Macro)
        rec.onSent(ControlMessage.BackOrScreenOn(0), 400, 0, null, InputSender.You)
        rec.finish(500)
        assertEquals(listOf(StepInfo(100, InputSender.Macro), StepInfo(400, InputSender.You)), rec.info)
        rec.undo()
        assertEquals(1, rec.info.size)
    }
}
