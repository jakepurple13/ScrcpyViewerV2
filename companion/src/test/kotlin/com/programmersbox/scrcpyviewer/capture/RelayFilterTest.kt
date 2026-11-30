package com.programmersbox.scrcpyviewer.capture

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RelayFilterTest {
    private val watched = setOf(10243, 10500)

    @Test fun watchedAppsAreRelayed() {
        assertTrue(relayable(10243, watched))
        assertTrue(relayable(10500, watched))
    }

    @Test fun otherAppsConnectingToTheProxyPortAreNot() {
        // Any app can connect to 127.0.0.1:8899 itself; only the VPN's allowed apps may be relayed.
        assertFalse(relayable(10999, watched))
        assertFalse(relayable(0, watched))
        assertFalse(relayable(10243, emptySet()))
    }

    @Test fun anUnknownUidIsRelayed() {
        // The phone couldn't tell the app (rare); the desktop drops it from storage.
        assertTrue(relayable(-1, watched))
    }
}
