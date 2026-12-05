package com.programmersbox.scrcpyviewer.capture.remote

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AndroidIrohAbiTest {
    @Test fun shipsForArmAndSixtyFourBitEmulators() {
        // 32-bit x86 is left out: only old emulator images use it, and it would add about 14 MB to each APK.
        assertEquals(setOf("arm64-v8a", "armeabi-v7a", "x86_64"), AndroidIroh.ABIS)
    }

    @Test fun thirtyTwoBitWatchesHaveRemoteAccess() {
        // Many watches run a 32-bit userspace on a 64-bit CPU: Android installs the armeabi-v7a set there.
        assertTrue(AndroidIroh.availableOn(arrayOf("armeabi-v7a", "armeabi")))
        assertTrue(AndroidIroh.availableOn(arrayOf("arm64-v8a", "armeabi-v7a", "armeabi")))
    }

    @Test fun onlyOldArmThirtyTwoBitX86AndMipsAreLeftOut() {
        assertFalse(AndroidIroh.availableOn(arrayOf("armeabi")))
        assertFalse(AndroidIroh.availableOn(arrayOf("x86")))
        assertFalse(AndroidIroh.availableOn(arrayOf("mips")))
        assertFalse(AndroidIroh.availableOn(emptyArray()))
    }

    @Test fun theMessageNamesWhatIsUnsupported() {
        assertFalse("64-bit" in REMOTE_UNAVAILABLE)
        assertTrue("armeabi" in REMOTE_UNAVAILABLE && "32-bit x86" in REMOTE_UNAVAILABLE && "MIPS" in REMOTE_UNAVAILABLE, REMOTE_UNAVAILABLE)
    }
}
