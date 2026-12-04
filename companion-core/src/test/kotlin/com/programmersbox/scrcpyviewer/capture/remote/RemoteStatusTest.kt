package com.programmersbox.scrcpyviewer.capture.remote

import android.net.NetworkCapabilities
import com.programmersbox.scrcpyviewer.remote.PeerId
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

class RemoteStatusTest {
    @Test fun serviceGoneReadsOff() {
        val id = PeerId("a".repeat(64))
        RemoteStatus.publish(RemoteState.InSession(id, LinkedComputer(id, "Studio", 1, LinkVia.Usb), 2))
        assertEquals(RemoteState.InSession::class, RemoteStatus.state.value::class)
        RemoteStatus.publish(RemoteState.Off)
        assertEquals(RemoteState.Off, RemoteStatus.state.value)
    }

    @Test fun initialViewNeedsNoDisk() {
        val id = PeerId("a".repeat(64))
        assertEquals(
            RemoteView(RemoteState.Online(id), false, false, null, emptyList(), emptyList(), true),
            initialView(RemoteState.Online(id), available = true),
        )
    }

    @Test fun networkLabels() {
        assertEquals("Wi-Fi", networkLabel(setOf(NetworkCapabilities.TRANSPORT_WIFI)))
        assertEquals("Mobile data", networkLabel(setOf(NetworkCapabilities.TRANSPORT_CELLULAR)))
        assertEquals("Ethernet", networkLabel(setOf(NetworkCapabilities.TRANSPORT_ETHERNET)))
        assertNull(networkLabel(emptySet()))
        assertEquals(
            "Wi-Fi",
            networkLabel(setOf(NetworkCapabilities.TRANSPORT_CELLULAR, NetworkCapabilities.TRANSPORT_WIFI)),
        )
    }

    @Test fun refreshRereadsWithoutWaitingForTheTick(): Unit = runBlocking {
        var value = 0
        val refresh = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        val seen = async {
            withTimeout(5.seconds) { probes(refresh, 60.seconds) { value }.take(2).toList() }
        }
        delay(200) // first read done, now waiting on a 60 s tick
        value = 7
        refresh.tryEmit(Unit)
        assertEquals(listOf(0, 7), seen.await())
    }
}
