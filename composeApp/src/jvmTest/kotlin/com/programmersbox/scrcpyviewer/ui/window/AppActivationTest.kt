package com.programmersbox.scrcpyviewer.ui.window

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Raising a window above the app the user is in: activate, raise, raise again once active, else bounce the Dock. */
@OptIn(ExperimentalCoroutinesApi::class)
class AppActivationTest {
    private class FakeFocus(private val activeAfterChecks: Int?) : AppFocus {
        val calls = mutableListOf<String>()
        private var checks = 0

        override fun activate() {
            calls += "activate"
        }

        override suspend fun isActive(): Boolean {
            checks++
            return activeAfterChecks != null && checks > activeAfterChecks
        }

        override fun requestAttention() {
            calls += "attention"
        }
    }

    @Test
    fun anActivatedAppRaisesTheWindowAgain() = runTest {
        val focus = FakeFocus(activeAfterChecks = 2)
        raiseAboveOtherApps({ focus.calls += "toFront" }, focus)
        assertEquals(listOf("activate", "toFront", "toFront"), focus.calls)
    }

    @Test
    fun anAlreadyActiveAppNeedsNoWait() = runTest {
        val focus = FakeFocus(activeAfterChecks = 0)
        raiseAboveOtherApps({ focus.calls += "toFront" }, focus)
        assertEquals(listOf("activate", "toFront", "toFront"), focus.calls)
        assertEquals(0L, currentTime)
    }

    @Test
    fun aDeclinedActivationBouncesTheDockIcon() = runTest {
        val focus = FakeFocus(activeAfterChecks = null)
        raiseAboveOtherApps({ focus.calls += "toFront" }, focus)
        assertEquals(listOf("activate", "toFront", "attention"), focus.calls)
        assertTrue(currentTime >= ACTIVATION_WAIT_MS, "waited $currentTime ms")
    }

    @Test
    fun withoutAppFocusOnlyTheWindowRises() = runTest {
        val calls = mutableListOf<String>()
        raiseAboveOtherApps({ calls += "toFront" }, null)
        assertEquals(listOf("toFront"), calls)
    }
}
