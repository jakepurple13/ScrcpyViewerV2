package com.programmersbox.scrcpyviewer.actions.macros

import com.programmersbox.scrcpyviewer.actions.StepsAction
import com.programmersbox.scrcpyviewer.ui.actions.actionTypeLine
import kotlin.test.Test
import kotlin.test.assertEquals

class StepSummaryTest {
    @Test
    fun summaries() {
        assertEquals("Tap “Add to cart”", stepSummary(Tap(Point(.5f, .2f), StepTarget(text = "Add to cart"))))
        assertEquals("Tap at 50%, 20%", stepSummary(Tap(Point(.5f, .2f))))
        assertEquals("Long press “Photo”", stepSummary(LongPress(Point(.5f, .2f), StepTarget(desc = "Photo"))))
        assertEquals("Swipe up", stepSummary(Swipe(Point(.5f, .8f), Point(.5f, .2f))))
        assertEquals("Swipe right", stepSummary(Swipe(Point(.1f, .5f), Point(.9f, .55f))))
        assertEquals("Key Back", stepSummary(Key(4)))
        assertEquals("Key Recents", stepSummary(Key(187)))
        assertEquals("Key 24", stepSummary(Key(24)))
        assertEquals("Type “hello”", stepSummary(Type("hello")))
        assertEquals("Type (text left out)", stepSummary(Type(null)))
        assertEquals("Wait until “Added” shows", stepSummary(WaitForText("Added")))
        assertEquals("Wait 2 s", stepSummary(WaitFor(2000)))
    }

    @Test
    fun typeLine() {
        assertEquals("Macro · 3 steps", actionTypeLine(StepsAction("m", "M", steps = listOf(Key(4), Key(4), Key(4)))))
        assertEquals("Macro · 1 step", actionTypeLine(StepsAction("m", "M", steps = listOf(Key(4)))))
    }
}
