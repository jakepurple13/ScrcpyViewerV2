package com.programmersbox.scrcpyviewer.ui.mirror.network

import com.programmersbox.scrcpyviewer.capture.ConditionPreset
import com.programmersbox.scrcpyviewer.capture.FakeRadios
import com.programmersbox.scrcpyviewer.capture.NetworkCondition
import com.programmersbox.scrcpyviewer.capture.OfflineScope
import com.programmersbox.scrcpyviewer.capture.RadioRepair
import com.programmersbox.scrcpyviewer.capture.Radios
import com.programmersbox.scrcpyviewer.capture.SetBy
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NetworkConditionsTest {
    private val wholePhone = NetworkCondition.of(ConditionPreset.Offline).copy(scope = OfflineScope.WholePhone)

    @Test
    fun startsAtNormalAndSurvivesCaptureStop() {
        val r = NetRig().watching()
        try {
            assertTrue(r.controller.conditionState.value.condition.isNormal)
            r.controller.setCondition(NetworkCondition.of(ConditionPreset.Slow3G))
            r.controller.stop()
            r.advance()
            r.controller.start()
            r.advance()
            assertEquals(ConditionPreset.Slow3G, r.controller.conditionState.value.condition.preset)
            assertEquals(ConditionPreset.Slow3G, r.controller.shaper.condition.preset)
            assertEquals(SetBy.User, r.controller.conditionState.value.setBy)
        } finally {
            r.close()
        }
    }

    @Test
    fun customValuesAreKeptForTheRun() {
        val r = NetRig()
        try {
            r.controller.setCondition(NetworkCondition.custom(900, 300, 200, 4))
            r.controller.setCondition(NetworkCondition.Normal)
            assertEquals(NetworkCondition.custom(900, 300, 200, 4), r.controller.lastCustom)
        } finally {
            r.close()
        }
    }

    @Test
    fun wholePhoneTurnsOffWhatWasOnAndCloseBringsItBack() {
        val radios = FakeRadios(Radios(wifi = true, data = false))
        val file = Files.createTempDirectory("radios").resolve("network-radios.json")
        val r = NetRig(radios = radios, repair = RadioRepair(file))
        try {
            r.controller.setCondition(wholePhone)
            r.advance()
            assertEquals(listOf("off wifi"), radios.calls)
            assertNotNull(RadioRepair(file).pending("serial"), "remembered in case the app dies")
            r.controller.close()
            r.advance()
            assertEquals(listOf("off wifi", "on wifi"), radios.calls)
            assertNull(RadioRepair(file).pending("serial"))
            assertTrue(r.controller.shaper.condition.isNormal)
        } finally {
            r.close()
        }
    }

    @Test
    fun leavingWholePhoneRestores() {
        val radios = FakeRadios()
        val r = NetRig(radios = radios)
        try {
            r.controller.setCondition(wholePhone)
            r.advance()
            r.controller.setCondition(NetworkCondition.of(ConditionPreset.Slow3G))
            r.advance()
            assertEquals(listOf("off wifi", "off data", "on wifi", "on data"), radios.calls)
        } finally {
            r.close()
        }
    }

    @Test
    fun wholePhoneNeedsUsb() {
        val radios = FakeRadios()
        val r = NetRig(radios = radios, onUsb = { false })
        try {
            assertFalse(r.controller.canWholePhone)
            r.controller.setCondition(wholePhone)
            r.advance()
            assertTrue(r.controller.conditionState.value.condition.isNormal, "refused")
            assertEquals(emptyList(), radios.calls)
        } finally {
            r.close()
        }
    }

    @Test
    fun aFailedRestoreLeavesTheRepairToTheNextConnect() {
        val radios = object : com.programmersbox.scrcpyviewer.capture.PhoneRadios {
            override suspend fun snapshot() = Radios(wifi = true, data = true)
            override suspend fun off(r: Radios) = Unit
            override suspend fun on(r: Radios) = throw java.io.IOException("device 'serial' not found")
        }
        val file = Files.createTempDirectory("radios").resolve("network-radios.json")
        val r = NetRig(radios = radios, repair = RadioRepair(file))
        try {
            r.controller.setCondition(wholePhone)
            r.advance()
            assertTrue(com.programmersbox.scrcpyviewer.capture.RadiosAtExit.holds("serial"))
            r.controller.close()
            r.advance()
            assertNotNull(RadioRepair(file).pending("serial"), "kept for the next time the phone shows up")
            assertFalse(com.programmersbox.scrcpyviewer.capture.RadiosAtExit.holds("serial"), "no window holds them off now")
        } finally {
            r.close()
        }
    }
}
