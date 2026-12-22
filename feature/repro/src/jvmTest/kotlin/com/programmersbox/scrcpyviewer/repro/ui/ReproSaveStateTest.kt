package com.programmersbox.scrcpyviewer.repro.ui

import com.programmersbox.scrcpyviewer.repro.KeptMessage
import com.programmersbox.scrcpyviewer.repro.KeptPacket
import com.programmersbox.scrcpyviewer.repro.KeptStream
import com.programmersbox.scrcpyviewer.repro.ReproPart
import com.programmersbox.scrcpyviewer.repro.ReproSnapshot
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.MediaPacket
import com.programmersbox.scrcpyviewer.scrcpy.VideoCodecMeta
import com.programmersbox.scrcpyviewer.state.ReproSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ReproSaveStateTest {
    private val video = KeptStream(
        MediaPacket(0, true, false, ByteArray(100)),
        listOf(KeptPacket(MediaPacket(0, false, true, ByteArray(5_000)), 1_000)), 1_000, 1_000,
    )
    private val snap = ReproSnapshot(
        "S", video, null, VideoCodecMeta(1, 1080, 2400), null,
        listOf(KeptMessage(ControlMessage.BackOrScreenOn(0), 2_000)), 3_000,
    )

    private fun ReproSaveState.row(p: ReproPart) = rows.single { it.part == p }

    @Test
    fun theSheetCannotBeDismissedWhileSaving() {
        val state = ReproSaveState(snap, ReproSettings(), networkCapturing = false)
        assertTrue(state.canDismiss)
        state.phase = SavePhase.Saving
        assertFalse(state.canDismiss)
        state.phase = SavePhase.Failed("x")
        assertTrue(state.canDismiss)
    }

    @Test
    fun offInSettingsIsGreyed() {
        val s = ReproSaveState(snap, ReproSettings(logcat = false), networkCapturing = true)
        val row = s.row(ReproPart.Logcat)
        assertFalse(row.enabled)
        assertFalse(row.ticked)
        assertEquals(OFF_IN_SETTINGS, row.reason)
        assertTrue(row.turnOn)
    }

    @Test
    fun networkNotCapturing() {
        val s = ReproSaveState(snap, ReproSettings(), networkCapturing = false)
        assertEquals("The Network tab isn't capturing", s.row(ReproPart.Network).reason)
        assertFalse(s.row(ReproPart.Network).enabled)
        assertFalse(s.row(ReproPart.Network).turnOn)
    }

    @Test
    fun untickingLeavesOutOfThisFileOnly() {
        val s = ReproSaveState(snap, ReproSettings(), networkCapturing = true)
        val before = s.totalBytes
        assertTrue(s.row(ReproPart.Video).ticked)
        s.toggle(ReproPart.Video)
        assertFalse(s.row(ReproPart.Video).ticked)
        assertSame(video, snap.video, "the keeper's minute is untouched")
        assertEquals(before - 5_100, s.totalBytes)
        assertFalse(ReproPart.Video in s.ticked())
    }

    @Test
    fun deviceHasATickBoxAndNoSetting() {
        val s = ReproSaveState(snap, ReproSettings(), networkCapturing = true)
        assertTrue(s.row(ReproPart.Device).enabled)
        assertTrue(s.row(ReproPart.Device).ticked)
        s.toggle(ReproPart.Device)
        assertFalse(s.row(ReproPart.Device).ticked)
    }

    @Test
    fun aDisabledRowDoesNotToggle() {
        val s = ReproSaveState(snap, ReproSettings(layout = false), networkCapturing = true)
        s.toggle(ReproPart.Layout)
        assertFalse(s.row(ReproPart.Layout).ticked)
    }
}
