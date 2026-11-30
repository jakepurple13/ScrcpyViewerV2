package com.programmersbox.scrcpyviewer.capture

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RelayUidTest {
    private val byUid = mapOf(10243 to listOf("com.android.chrome"), 1010243 to listOf("com.android.chrome"), 1000 to listOf("android", "com.android.settings"))

    @Test
    fun watchedPackagesUidIsAllowed() {
        assertTrue(relayUidAllowed(10243, setOf("com.android.chrome"), byUid))
        assertTrue(relayUidAllowed(1010243, setOf("com.android.chrome"), byUid))
        assertTrue(relayUidAllowed(1000, setOf("com.android.settings"), byUid))
    }

    @Test
    fun otherUidsAreNot() {
        assertFalse(relayUidAllowed(10243, setOf("com.example.other"), byUid))
        assertFalse(relayUidAllowed(10999, setOf("com.android.chrome"), byUid))
        assertFalse(relayUidAllowed(10243, emptySet(), byUid))
    }

    @Test
    fun unknownUidOrUnreadPackagesAreAllowed() {
        assertTrue(relayUidAllowed(-1, setOf("com.android.chrome"), byUid))
        assertTrue(relayUidAllowed(10999, setOf("com.android.chrome"), emptyMap()))
    }
}
