package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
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

    @Test
    fun tunnelKeepsUnknownUidsInEveryMode() {
        // Only watched apps reach the tunnel, so -1 is one of them whose owner the phone couldn't find.
        assertTrue(tunnelUidAllowed(-1, CaptureMode.Picked, setOf("com.android.chrome"), byUid))
        assertTrue(tunnelUidAllowed(-1, CaptureMode.All, emptySet(), byUid))
    }

    @Test
    fun tunnelRefusesUnwatchedUidsOnlyInPickedMode() {
        assertTrue(tunnelUidAllowed(10243, CaptureMode.Picked, setOf("com.android.chrome"), byUid))
        assertFalse(tunnelUidAllowed(10999, CaptureMode.Picked, setOf("com.android.chrome"), byUid))
        assertTrue(tunnelUidAllowed(10999, CaptureMode.All, setOf("com.android.chrome"), byUid))
    }

    @Test
    fun flowsMayBeAnyAppsUntilThePhoneConfirmsPicked() {
        val all = CaptureMode.All
        val picked = CaptureMode.Picked
        assertTrue(mayBeAnyApp(sent = all, wanted = all, phone = all))
        assertTrue(mayBeAnyApp(sent = all, wanted = picked, phone = all), "debounce: the All apps Start is still in force")
        assertTrue(mayBeAnyApp(sent = picked, wanted = picked, phone = all), "Picked sent, the phone's VPN not rebuilt yet")
        assertFalse(mayBeAnyApp(sent = picked, wanted = picked, phone = picked))
        assertFalse(mayBeAnyApp(sent = picked, wanted = picked, phone = null), "a run started in Picked")
        assertTrue(mayBeAnyApp(sent = picked, wanted = all, phone = picked), "switching to All")
    }
}
