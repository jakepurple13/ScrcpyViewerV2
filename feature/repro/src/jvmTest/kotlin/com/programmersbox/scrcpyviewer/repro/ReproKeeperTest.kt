package com.programmersbox.scrcpyviewer.repro

import com.programmersbox.scrcpyviewer.scrcpy.InputSender
import com.programmersbox.scrcpyviewer.scrcpy.SentInput

import com.programmersbox.scrcpyviewer.scrcpy.AudioSink
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.MediaPacket
import com.programmersbox.scrcpyviewer.scrcpy.VideoCodecMeta
import com.programmersbox.scrcpyviewer.scrcpy.VideoSink
import com.programmersbox.scrcpyviewer.state.KeepWindow
import com.programmersbox.scrcpyviewer.state.ReproSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ReproKeeperTest {
    private class FakeSource : ReproSource {
        val videoSinks = mutableListOf<VideoSink>()
        val audioSinks = mutableListOf<AudioSink>()
        override val sent = MutableSharedFlow<SentInput>(extraBufferCapacity = 64)
        override fun addVideoSink(sink: VideoSink) {
            videoSinks += sink
            sink.onMeta(VideoCodecMeta(1, 1080, 2400))
        }
        override fun removeVideoSink(sink: VideoSink) { videoSinks -= sink }
        override fun addAudioSink(sink: AudioSink) {
            audioSinks += sink
            sink.onCodec(2)
        }
        override fun removeAudioSink(sink: AudioSink) { audioSinks -= sink }

        fun video(ms: Long, key: Boolean = false) = videoSinks.forEach { it.onPacket(MediaPacket(ms * 1000, false, key, ByteArray(1_000))) }
        fun audio(ms: Long) = audioSinks.forEach { it.onPacket(MediaPacket(ms * 1000, false, false, ByteArray(100))) }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val settings = MutableStateFlow(ReproSettings())
    private var now = 10_000L
    private fun keeper() = ReproKeeper("SER", settings, scope) { now }

    @AfterTest
    fun tearDown() = scope.cancel()

    @Test
    fun attachKeepsVideoAndSteps() {
        val k = keeper()
        val src = FakeSource()
        k.attach(src)
        src.video(0, key = true)
        src.audio(0)
        assertTrue(src.sent.tryEmit(SentInput(ControlMessage.InjectKeycode(0, 4, 0, 0), InputSender.You)))
        val s = k.snapshot()
        assertEquals(1, assertNotNull(s.video).packets.size)
        assertEquals(1, assertNotNull(s.audio).packets.size)
        assertEquals(VideoCodecMeta(1, 1080, 2400), s.videoMeta)
        assertEquals(2, s.audioCodec)
        assertEquals(1, s.steps.size)
        assertEquals(10_000L, s.steps.single().atMs)
        assertEquals(10_000L, s.video!!.startMs, "pts mapped to the computer clock")
        assertTrue(k.bytes >= 1_100)
    }

    @Test
    fun aSameSizeSessionItemKeepsTheMinute() {
        val k = keeper()
        val src = FakeSource()
        k.attach(src)
        src.video(0, key = true)
        src.videoSinks.forEach { it.onSession(1080, 2400) } // the size the meta already has: a capture reset
        src.video(100)
        assertEquals(2, assertNotNull(k.snapshot().video).packets.size, "delta frame after a same-size item still kept")
        src.videoSinks.forEach { it.onSession(720, 1600) } // a real change restarts at the next key frame
        src.video(200)
        assertEquals(2, k.snapshot().video!!.packets.size, "delta frame after a real size change is left out")
        assertEquals(720, k.snapshot().videoMeta!!.width)
    }

    @Test
    fun videoOffRemovesTheSinkAndFreesBytes() {
        val k = keeper()
        val src = FakeSource()
        k.attach(src)
        src.video(0, key = true)
        settings.value = ReproSettings(video = false)
        assertTrue(src.videoSinks.isEmpty() && src.audioSinks.isEmpty())
        assertNull(k.snapshot().video)
        assertEquals(0, k.bytes)
        settings.value = ReproSettings()
        assertEquals(1, src.videoSinks.size, "back on: the sink returns")
    }

    @Test
    fun windowOffClearsEverything() {
        val k = keeper()
        val src = FakeSource()
        k.attach(src)
        src.video(0, key = true)
        src.sent.tryEmit(SentInput(ControlMessage.InjectKeycode(0, 4, 0, 0), InputSender.You))
        settings.value = ReproSettings(window = KeepWindow.Off)
        val s = k.snapshot()
        assertNull(s.video)
        assertTrue(s.steps.isEmpty())
        src.sent.tryEmit(SentInput(ControlMessage.InjectKeycode(0, 4, 0, 0), InputSender.You))
        assertTrue(k.snapshot().steps.isEmpty(), "no longer listening")
    }

    @Test
    fun reattachMovesToTheNewSession() {
        val k = keeper()
        val old = FakeSource()
        val new = FakeSource()
        k.attach(old)
        k.attach(new)
        assertTrue(old.videoSinks.isEmpty() && old.audioSinks.isEmpty())
        assertEquals(1, new.videoSinks.size)
        old.sent.tryEmit(SentInput(ControlMessage.InjectKeycode(0, 4, 0, 0), InputSender.You))
        assertTrue(k.snapshot().steps.isEmpty(), "the old session's input isn't kept")
    }

    @Test
    fun aReconnectKeepsTheLastMinute() {
        val k = keeper()
        val old = FakeSource()
        k.attach(old)
        old.video(0, key = true)
        old.audio(0)
        old.sent.tryEmit(SentInput(ControlMessage.InjectKeycode(0, 4, 0, 0), InputSender.You))
        k.detach()
        val new = FakeSource()
        k.attach(new)
        new.video(500, key = true)
        val s = k.snapshot()
        assertEquals(1, s.steps.size, "taps from before the Reconnect stay")
        val before = assertNotNull(s.previous, "the old session's video stays")
        assertEquals(1, assertNotNull(before.video).packets.size)
        assertEquals(1, assertNotNull(before.audio).packets.size)
        assertEquals(VideoCodecMeta(1, 1080, 2400), before.videoMeta)
        assertEquals(1, assertNotNull(s.video).packets.size, "the new session keeps its own stream")
        now += 61_000
        assertNull(k.snapshot().previous, "it leaves the window like any packet")
    }

    @Test
    fun disposeFreesAll() {
        val k = keeper()
        val src = FakeSource()
        k.attach(src)
        src.video(0, key = true)
        src.sent.tryEmit(SentInput(ControlMessage.InjectKeycode(0, 4, 0, 0), InputSender.You))
        k.detach()
        k.dispose()
        assertTrue(src.videoSinks.isEmpty())
        assertEquals(0, k.bytes)
        val s = k.snapshot()
        assertNull(s.video)
        assertNull(s.previous)
        assertTrue(s.steps.isEmpty())
    }

    @Test
    fun aPacketDeliveredAfterDetachIsDropped() {
        val k = keeper()
        val src = FakeSource()
        k.attach(src)
        val late = src.videoSinks.single()
        settings.value = ReproSettings(video = false)
        late.onPacket(MediaPacket(0, false, true, ByteArray(1_000)))
        assertEquals(0, k.bytes, "a packet already on its way when the sink left")
    }

    @Test
    fun keepersCloseOnlyTheirOwn() {
        val keepers = ReproKeepers(settings, scope)
        val first = keepers.open("SER")
        val second = keepers.open("SER")
        keepers.close("SER", first)
        assertSame(second, keepers.keeper("SER"))
        keepers.close("SER", second)
        assertNull(keepers.keeper("SER"))
    }

    @Test
    fun stepsKeepTheirSender() {
        val k = keeper()
        val src = FakeSource()
        k.attach(src)
        src.sent.tryEmit(SentInput(ControlMessage.InjectKeycode(0, 4, 0, 0), InputSender.Agent("X")))
        assertEquals(InputSender.Agent("X"), k.snapshot().steps.single().by)
    }
}
