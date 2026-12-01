package com.programmersbox.scrcpyviewer.capture.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class VersionsTest {
    @Test
    fun mapsSemverToVersionCode() {
        assertEquals(1029000, companionVersionCode("1.29.0"))
        assertEquals(2000013, companionVersionCode("2.0.13"))
        assertEquals(1028000, companionVersionCode("1.28.0"))
    }

    @Test
    fun rejectsNonNumericParts() {
        assertFailsWith<IllegalArgumentException> { companionVersionCode("1.29.0-beta") }
    }
}
