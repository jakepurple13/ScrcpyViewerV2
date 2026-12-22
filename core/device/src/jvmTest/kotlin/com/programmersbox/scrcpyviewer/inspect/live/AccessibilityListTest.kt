package com.programmersbox.scrcpyviewer.inspect.live

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccessibilityListTest {
    @Test
    fun aMalformedValueIsNeverRewritten() {
        assertNull(withLayoutService("cmd: Can't find service: settings"))
        assertFalse(hasLayoutService("Exception occurred while executing 'get': $LAYOUT_SERVICE"), "unreadable: turn off leaves it alone")
        assertEquals(LAYOUT_SERVICE, withLayoutService("null"))
    }

    private val long = "com.programmersbox.scrcpyviewer.capture/com.programmersbox.scrcpyviewer.capture.layout.LayoutService"
    private val talkBack = "com.google.android.marvin.talkback/.TalkBackService"

    @Test
    fun nullOrEmptyGivesOursAlone() {
        listOf(null, "", "null", "  ").forEach { assertEquals(LAYOUT_SERVICE, withLayoutService(it), "for [$it]") }
    }

    @Test
    fun keepsTalkBack() = assertEquals("$talkBack:$LAYOUT_SERVICE", withLayoutService(talkBack))

    @Test
    fun alreadyThereIsNotAddedTwice() {
        assertEquals("$talkBack:$LAYOUT_SERVICE", withLayoutService("$talkBack:$LAYOUT_SERVICE"))
        assertEquals("$long:$talkBack", withLayoutService("$long:$talkBack"))
    }

    @Test
    fun offRemovesOnlyOurs() {
        assertEquals("a/.A:b/.B", withoutLayoutService("a/.A:$long:b/.B"))
        assertEquals("a/.A", withoutLayoutService("a/.A:$LAYOUT_SERVICE"))
    }

    @Test
    fun offWhenOnlyOursDeletes() {
        assertNull(withoutLayoutService(LAYOUT_SERVICE))
        assertNull(withoutLayoutService(long))
        assertNull(withoutLayoutService("null"))
    }

    @Test
    fun hasFindsLongForm() {
        assertTrue(hasLayoutService("$talkBack:$long"))
        assertTrue(hasLayoutService(LAYOUT_SERVICE))
        assertFalse(hasLayoutService(talkBack))
        assertFalse(hasLayoutService(null))
    }
}
