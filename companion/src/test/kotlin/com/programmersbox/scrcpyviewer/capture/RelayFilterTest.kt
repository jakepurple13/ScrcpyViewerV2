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

    @Test fun anUnknownUidIsNotRelayed() {
        // Android answers -1 for any connection whose owner isn't under our VPN, so a watched app always resolves;
        // -1 is an unwatched app connecting to 127.0.0.1:8899 itself.
        assertFalse(relayable(-1, watched))
        assertFalse(relayable(-1, emptySet()))
    }
}
