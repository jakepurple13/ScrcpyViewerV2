package com.programmersbox.scrcpyviewer.capture.remote

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AndroidIrohAbiTest {
    @Test fun shipsForEveryAbiTheIrohAarHas() {
        assertEquals(setOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86"), AndroidIroh.ABIS)
    }

    @Test fun thirtyTwoBitWatchesAndEmulatorsHaveRemoteAccess() {
        // Many watches run a 32-bit userspace on a 64-bit CPU: Android installs the armeabi-v7a set there.
        assertTrue(AndroidIroh.availableOn(arrayOf("armeabi-v7a", "armeabi")))
        assertTrue(AndroidIroh.availableOn(arrayOf("x86")))
        assertTrue(AndroidIroh.availableOn(arrayOf("arm64-v8a", "armeabi-v7a", "armeabi")))
    }

    @Test fun onlyOldArmAndMipsAreLeftOut() {
        assertFalse(AndroidIroh.availableOn(arrayOf("armeabi")))
        assertFalse(AndroidIroh.availableOn(arrayOf("mips")))
        assertFalse(AndroidIroh.availableOn(emptyArray()))
    }

    @Test fun theMessageNamesWhatIsUnsupported() {
        assertFalse("64-bit" in REMOTE_UNAVAILABLE)
        assertTrue("armeabi" in REMOTE_UNAVAILABLE && "MIPS" in REMOTE_UNAVAILABLE, REMOTE_UNAVAILABLE)
    }
}
