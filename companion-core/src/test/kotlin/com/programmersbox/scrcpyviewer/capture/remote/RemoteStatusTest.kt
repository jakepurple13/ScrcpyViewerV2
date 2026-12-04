package com.programmersbox.scrcpyviewer.capture.remote

import android.net.NetworkCapabilities
import com.programmersbox.scrcpyviewer.remote.PeerId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RemoteStatusTest {
    @Test fun serviceGoneReadsOff() {
        val id = PeerId("a".repeat(64))
        RemoteStatus.publish(RemoteState.InSession(id, LinkedComputer(id, "Studio", 1, LinkVia.Usb), 2))
        assertEquals(RemoteState.InSession::class, RemoteStatus.state.value::class)
        RemoteStatus.publish(RemoteState.Off)
        assertEquals(RemoteState.Off, RemoteStatus.state.value)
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
}
