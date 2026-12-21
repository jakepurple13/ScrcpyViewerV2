package com.programmersbox.scrcpyviewer.actions.macros

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MacroStepTest {
    private val json = Json
    private val list = ListSerializer(MacroStep.serializer())

    @Test
    fun stepsRoundTrip() {
        val steps = listOf(
            Tap(Point(0.5f, 0.2f), StepTarget(resourceId = "com.x:id/add", text = "Add"), delayMs = 300),
            LongPress(Point(0.1f, 0.9f), null, durationMs = 800),
            Swipe(Point(0.5f, 0.8f), Point(0.5f, 0.2f), 250),
            Key(4),
            Type("hello"),
            WaitForText("Added", 5000),
            WaitFor(1500),
        )
        val text = json.encodeToString(list, steps)
        assertEquals(steps, json.decodeFromString(list, text))
        assertTrue("\"type\":\"tap\"" in text, text)
        assertTrue("\"type\":\"wait_text\"" in text, text)
    }

    @Test
    fun leftOutTextIsNull() {
        val text = Json { explicitNulls = true }.encodeToString(list, listOf(Type(null)))
        assertTrue("\"text\":null" in text, text)
        assertEquals(listOf<MacroStep>(Type(null)), json.decodeFromString(list, text))
    }

    @Test
    fun waitTimeoutIsClamped() {
        assertEquals(30_000, WaitForText("x", 90_000).timeout)
        assertEquals(1, WaitForText("x", 0).timeout)
    }

    @Test
    fun positionOnly() {
        assertTrue((null as StepTarget?).positionOnly)
        assertTrue(StepTarget(cls = "android.view.View").positionOnly)
        assertFalse(StepTarget(text = "OK").positionOnly)
    }

    @Test
    fun labels() {
        assertEquals("add_btn", StepTarget(resourceId = "com.x:id/add_btn").label())
        assertEquals("Add to cart", StepTarget(text = "Add to cart", resourceId = "com.x:id/add").label())
    }
}
