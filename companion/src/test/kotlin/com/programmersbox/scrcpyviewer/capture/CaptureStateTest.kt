package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import com.programmersbox.scrcpyviewer.capture.protocol.ControlMessage
import kotlin.test.Test
import kotlin.test.assertEquals

class CaptureStateTest {
    private val watching = CaptureState.Watching(listOf("a", "b"), "Mac", mapOf("a" to 3, "b" to 1))

    @Test fun startWatches() {
        assertEquals(
            CaptureState.Watching(listOf("a", "b"), "Mac", mapOf("a" to 0, "b" to 0)),
            reduce(CaptureState.Idle, ControlMessage.Start(listOf("a", "b"), "Mac"), now = 1),
        )
    }

    @Test fun startAfterDisconnectWatchesAgain() {
        val s = reduce(CaptureState.Disconnected(5, listOf("a")), ControlMessage.Start(listOf("a"), "Mac"), now = 9)
        assertEquals(CaptureState.Watching(listOf("a"), "Mac", mapOf("a" to 0)), s)
    }

    @Test fun updateKeepsCountsForKeptPackages() {
        assertEquals(
            CaptureState.Watching(listOf("b", "c"), "Mac", mapOf("b" to 1, "c" to 0)),
            reduce(watching, ControlMessage.Update(listOf("b", "c")), now = 1),
        )
    }

    @Test fun startWithNoAppsWatchesWithoutAVpn() {
        val s = reduce(CaptureState.Idle, ControlMessage.Start(emptyList(), "Mac"), now = 1)
        assertEquals(CaptureState.Watching(emptyList(), "Mac", emptyMap()), s)
        assertEquals(false, wantsVpn(s))
    }

    @Test fun updateFromNoAppsToOneWantsTheVpn() {
        val empty = CaptureState.Watching(emptyList(), "Mac", emptyMap())
        val s = reduce(empty, ControlMessage.Update(listOf("a")), now = 1)
        assertEquals(CaptureState.Watching(listOf("a"), "Mac", mapOf("a" to 0)), s)
        assertEquals(true, wantsVpn(s))
        assertEquals(false, wantsVpn(reduce(s, ControlMessage.Update(emptyList()), now = 2)))
        assertEquals(false, wantsVpn(CaptureState.Idle))
    }

    @Test fun updateWhileIdleIsIgnored() {
        assertEquals(CaptureState.Idle, reduce(CaptureState.Idle, ControlMessage.Update(listOf("a")), now = 1))
    }

    @Test fun stopGoesIdle() {
        assertEquals(CaptureState.Idle, reduce(watching, ControlMessage.Stop, now = 1))
        assertEquals(CaptureState.Idle, reduce(watching, ControlMessage.StoppedOnPhone, now = 1))
    }

    @Test fun heartbeatChangesNothing() {
        assertEquals(watching, reduce(watching, ControlMessage.Heartbeat(5), now = 1))
    }

    @Test fun expiryDisconnectsKeepingPackages() {
        assertEquals(CaptureState.Disconnected(42, listOf("a", "b")), expire(watching, now = 42))
        assertEquals(CaptureState.Idle, expire(CaptureState.Idle, now = 42))
        val all = CaptureState.Watching(emptyList(), "Mac", emptyMap(), CaptureMode.All)
        assertEquals(CaptureState.Disconnected(42, emptyList(), CaptureMode.All), expire(all, now = 42))
    }

    @Test fun countsOnlyWatchedPackages() {
        val s = countRequest(watching, "a")
        assertEquals(mapOf("a" to 4, "b" to 1), (s as CaptureState.Watching).counts)
        assertEquals(watching, countRequest(watching, "zzz"))
        assertEquals(CaptureState.Idle, countRequest(CaptureState.Idle, "a"))
    }

    @Test fun allAppsWantsTheVpnWithNoPackage() {
        val s = reduce(CaptureState.Idle, ControlMessage.Start(emptyList(), "Mac", mode = CaptureMode.All), now = 1)
        assertEquals(CaptureMode.All, (s as CaptureState.Watching).mode)
        assertEquals(true, wantsVpn(s))
    }

    @Test fun updateKeepsTheMode() {
        val all = reduce(CaptureState.Idle, ControlMessage.Start(listOf("a"), "Mac", mode = CaptureMode.All), now = 1)
        assertEquals(CaptureMode.All, (reduce(all, ControlMessage.Update(listOf("b")), now = 2) as CaptureState.Watching).mode)
    }

    @Test fun allAppsCountsAnyPackage() {
        val all = CaptureState.Watching(emptyList(), "Mac", emptyMap(), CaptureMode.All)
        assertEquals(mapOf("zzz" to 1), (countRequest(all, "zzz") as CaptureState.Watching).counts)
    }
}
