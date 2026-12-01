package com.programmersbox.scrcpyviewer.capture

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ControlPeerTest {
    @Test fun onlyShellAndRootAreTrusted() {
        assertTrue(isTrustedControlPeer(2000))
        assertTrue(isTrustedControlPeer(0))
        assertFalse(isTrustedControlPeer(10243))
        assertFalse(isTrustedControlPeer(1000))
        assertFalse(isTrustedControlPeer(-1))
    }
}
