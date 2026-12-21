package com.programmersbox.scrcpyviewer.capture

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RadioRepairTest {
    private val file = Files.createTempDirectory("radios").resolve("network-radios.json")

    @Test
    fun repairsOnlyWhatWasTurnedOffAndForgets() = runBlocking {
        RadioRepair(file).remember("R5CX", Radios(wifi = true, data = false))
        val radios = FakeRadios()
        // A new launch reads the file.
        val repair = RadioRepair(file)
        repair.repair("R5CX", radios)
        assertEquals(listOf("on wifi"), radios.calls)
        assertNull(RadioRepair(file).pending("R5CX"))
        repair.repair("R5CX", radios)
        assertEquals(listOf("on wifi"), radios.calls, "nothing left to repair")
    }

    @Test
    fun adbRadiosReadAndSwitch() = runBlocking {
        val ran = mutableListOf<String>()
        val radios = AdbPhoneRadios { cmd ->
            ran += cmd
            when (cmd) {
                "settings get global wifi_on" -> "1"
                "settings get global mobile_data" -> "0"
                else -> ""
            }
        }
        assertEquals(Radios(wifi = true, data = false), radios.snapshot())
        radios.off(Radios(wifi = true, data = false))
        radios.on(Radios(wifi = true, data = false))
        assertEquals(listOf("settings get global wifi_on", "settings get global mobile_data", "svc wifi disable", "svc wifi enable"), ran)
    }

    @Test
    fun airplaneModeWifiReadsAsOff() = runBlocking {
        val radios = AdbPhoneRadios { cmd -> if (cmd.endsWith("wifi_on")) "3" else "1" }
        assertEquals(Radios(wifi = false, data = true), radios.snapshot())
    }
}

/** Records what was switched: "off wifi", "on data". */
class FakeRadios(var now: Radios = Radios(wifi = true, data = true)) : PhoneRadios {
    val calls = mutableListOf<String>()
    override suspend fun snapshot(): Radios = now
    override suspend fun off(r: Radios) {
        if (r.wifi) calls += "off wifi"
        if (r.data) calls += "off data"
    }
    override suspend fun on(r: Radios) {
        if (r.wifi) calls += "on wifi"
        if (r.data) calls += "on data"
    }
}
