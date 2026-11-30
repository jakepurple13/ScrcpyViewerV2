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
    fun anUnknownUidIsNot() {
        // Only an app outside the phone's VPN gets -1, never one the user picked.
        assertFalse(relayUidAllowed(-1, setOf("com.android.chrome"), byUid))
        assertFalse(relayUidAllowed(-1, setOf("com.android.chrome"), emptyMap()))
    }

    @Test
    fun unreadPackagesAllowAKnownUid() {
        // The companion's own uid filter still applies.
        assertTrue(relayUidAllowed(10999, setOf("com.android.chrome"), emptyMap()))
    }
}
