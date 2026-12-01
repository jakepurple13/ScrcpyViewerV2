package com.programmersbox.scrcpyviewer.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class AccessKeyTest {
    @Test
    fun `generate makes long distinct sv_ keys`() {
        val a = AccessKey.generate()
        assertTrue(a.startsWith("sv_"))
        assertTrue(a.length >= 43, a)
        assertNotEquals(a, AccessKey.generate())
    }

    @Test
    fun `matches only the Bearer form of the same key`() {
        assertTrue(AccessKey.matches("sv_x", "Bearer sv_x"))
        assertFalse(AccessKey.matches("sv_x", "Bearer sv_y"))
        assertFalse(AccessKey.matches("sv_x", null))
        assertFalse(AccessKey.matches("sv_x", "sv_x"))
    }

    @Test
    fun `port validation`() {
        assertTrue(validPort(1024))
        assertTrue(validPort(65535))
        assertFalse(validPort(1023))
        assertFalse(validPort(65536))
        assertEquals(47321, AgentSettings().port)
    }

    @Test
    fun `blank expected key never matches`() {
        assertFalse(AccessKey.matches("", "Bearer "))
        assertFalse(AccessKey.matches("  ", "Bearer   "))
    }
}
