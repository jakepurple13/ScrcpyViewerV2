package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import kotlin.test.Test
import kotlin.test.assertEquals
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

    private val all = CaptureMode.All
    private val picked = CaptureMode.Picked

    @Test
    fun anAllStartRaisesThePhoneModeAtOnce() {
        val t = PhoneModeTracker()
        assertEquals(null, t.mode)
        t.sent(picked, 1)
        t.confirmed(picked, 1)
        assertEquals(picked, t.mode)
        t.sent(all, 2)
        assertEquals(all, t.mode, "flows of the All window may arrive before the phone says so")
    }

    @Test
    fun aStatusConfirmsOnlyTheStartsUpToItsSeq() {
        val t = PhoneModeTracker()
        t.sent(picked, 1)
        t.confirmed(picked, 1)
        t.sent(all, 2)
        t.confirmed(picked, 1) // sent before the phone applied All#2
        assertEquals(all, t.mode)
        t.sent(picked, 3)
        t.confirmed(all, 2)
        assertEquals(all, t.mode, "the phone has only now applied the All Start")
        t.confirmed(picked, 3)
        assertEquals(picked, t.mode, "the Picked Start is applied")
    }

    @Test
    fun repeatedStaleAllStatusesDoNotConfirmALaterAllStart() {
        // The review's sequence: count updates from All#1's window are Watching(All) too.
        val t = PhoneModeTracker()
        t.sent(all, 1)
        t.confirmed(all, 1)
        t.sent(picked, 2)
        t.sent(all, 3)
        t.confirmed(all, 1)
        t.confirmed(all, 1)
        t.sent(picked, 4)
        t.confirmed(picked, 2)
        assertEquals(all, t.mode, "All#2 (seq 3) is not applied yet")
        t.confirmed(all, 3)
        t.confirmed(all, 3)
        assertEquals(all, t.mode)
        t.confirmed(picked, 4)
        assertEquals(picked, t.mode)
    }

    @Test
    fun withAnOlderCompanionOnlyAChangeOfModeConfirms() {
        // No seq: a repeat of the reported mode never confirms anything.
        val t = PhoneModeTracker()
        t.sent(all, 1)
        t.confirmed(all, null)
        t.sent(picked, 2)
        t.sent(all, 3)
        t.confirmed(all, null)
        t.confirmed(all, null)
        t.sent(picked, 4)
        t.confirmed(picked, null) // Picked#2 applied
        assertEquals(all, t.mode, "All#2 is still in flight")
        t.confirmed(picked, null)
        assertEquals(all, t.mode, "a repeat confirms nothing")
        t.confirmed(all, null) // All#2 applied
        assertEquals(all, t.mode)
        t.confirmed(picked, null) // Picked#4 applied
        assertEquals(picked, t.mode)
    }

    @Test
    fun aRefusedAllStartIsNoLongerInFlight() {
        val t = PhoneModeTracker()
        t.sent(all, 1)
        t.refused()
        assertEquals(all, t.mode, "stays permissive until the phone confirms Picked")
        t.sent(picked, 2)
        t.confirmed(picked, 2)
        assertEquals(picked, t.mode)
    }
}
