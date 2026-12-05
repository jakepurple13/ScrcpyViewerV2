package com.programmersbox.scrcpyviewer.remote

import com.programmersbox.scrcpyviewer.adb.AdbOutcome
import com.programmersbox.scrcpyviewer.adb.FakeWirelessAdb
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class RemoteShutdownTest {
    @Test
    fun quitClosesTheBridgeThenDropsEveryRemoteSerialFromAdb(): Unit = runBlocking {
        val events = ArrayList<String>()
        val adb = object : FakeWirelessAdb() {
            override suspend fun disconnect(serial: String): AdbOutcome {
                events += "disconnect $serial"
                return AdbOutcome.Ok
            }
        }
        closeRemoteAccess({ events += "close bridge" }, listOf("127.0.0.1:41000", "127.0.0.1:41001"), adb)
        // The bridge first, so its connector can't dial again: then adb devices no longer lists 127.0.0.1:4100x.
        assertEquals(listOf("close bridge", "disconnect 127.0.0.1:41000", "disconnect 127.0.0.1:41001"), events)
    }

    @Test
    fun oneFailureDoesNotStopTheRest(): Unit = runBlocking {
        val events = ArrayList<String>()
        val adb = object : FakeWirelessAdb() {
            override suspend fun disconnect(serial: String): AdbOutcome {
                events += "disconnect $serial"
                if (serial.endsWith("41000")) error("adb gone")
                return AdbOutcome.Ok
            }
        }
        closeRemoteAccess({ error("endpoint close failed") }, listOf("127.0.0.1:41000", "127.0.0.1:41001"), adb)
        assertEquals(listOf("disconnect 127.0.0.1:41000", "disconnect 127.0.0.1:41001"), events)
    }
}
