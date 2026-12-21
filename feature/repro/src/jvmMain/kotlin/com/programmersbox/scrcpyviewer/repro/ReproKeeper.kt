package com.programmersbox.scrcpyviewer.repro

import com.programmersbox.scrcpyviewer.media.StreamClock
import com.programmersbox.scrcpyviewer.scrcpy.AudioSink
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.MediaPacket
import com.programmersbox.scrcpyviewer.scrcpy.ScrcpySession
import com.programmersbox.scrcpyviewer.scrcpy.VideoCodecMeta
import com.programmersbox.scrcpyviewer.scrcpy.VideoSink
import com.programmersbox.scrcpyviewer.state.ReproSettings
import com.programmersbox.scrcpyviewer.state.keepsSteps
import com.programmersbox.scrcpyviewer.state.keepsVideo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** What a keeper listens to: a mirror session's streams and the input it sends. */
interface ReproSource {
    fun addVideoSink(sink: VideoSink)
    fun removeVideoSink(sink: VideoSink)
    fun addAudioSink(sink: AudioSink)
    fun removeAudioSink(sink: AudioSink)
    val sent: Flow<ControlMessage>
}

fun ScrcpySession.asReproSource(): ReproSource = object : ReproSource {
    override fun addVideoSink(sink: VideoSink) = this@asReproSource.addVideoSink(sink)
    override fun removeVideoSink(sink: VideoSink) = this@asReproSource.removeVideoSink(sink)
    override fun addAudioSink(sink: AudioSink) = this@asReproSource.addAudioSink(sink)
    override fun removeAudioSink(sink: AudioSink) = this@asReproSource.removeAudioSink(sink)
    override val sent: Flow<ControlMessage> get() = this@asReproSource.sent
}

/** A keeper's contents at one moment, for a save. */
class ReproSnapshot(
    val serial: String,
    val video: KeptStream?,
    val audio: KeptStream?,
    val videoMeta: VideoCodecMeta?,
    val audioCodec: Int?,
    val steps: List<KeptMessage>,
    val takenAtMs: Long,
)

/**
 * One mirror window's last minute: video and audio packets and the input it sent, as [settings] say. [attach] moves
 * it to a session (a Reconnect gives the window a new one); settings changes apply at once, and a source turned off
 * frees what it held. [dispose] when the window closes.
 */
class ReproKeeper(
    val serial: String,
    private val settings: StateFlow<ReproSettings>,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val windowMs get() = settings.value.window.seconds * 1_000L
    private val videoRing = PacketRing(windowMs, video = true)
    private val audioRing = PacketRing(windowMs, video = false)
    private val stepRing = StepRing(windowMs)

    private var source: ReproSource? = null
    private var videoSink: KeeperVideoSink? = null
    private var audioSink: KeeperAudioSink? = null
    private var stepsJob: Job? = null
    @Volatile private var videoMeta: VideoCodecMeta? = null
    @Volatile private var audioCodec: Int? = null

    private val settingsJob = scope.launch { settings.collect { apply(it) } }

    /** Bytes held by the video and audio rings. */
    val bytes: Long get() = videoRing.bytes + audioRing.bytes

    fun attach(source: ReproSource) = synchronized(lock) {
        detachLocked()
        this.source = source
        apply(settings.value)
    }

    fun detach() = synchronized(lock) { detachLocked() }

    /** Stops for good: the window closed. */
    fun dispose() {
        settingsJob.cancel()
        detach()
    }

    fun snapshot(): ReproSnapshot = ReproSnapshot(
        serial, videoRing.snapshot(), audioRing.snapshot(), videoMeta, audioCodec, stepRing.snapshot(), nowMs(),
    )

    private fun apply(s: ReproSettings) = synchronized(lock) {
        val ms = s.window.seconds * 1_000L
        videoRing.setWindow(ms)
        audioRing.setWindow(ms)
        stepRing.setWindow(ms)
        val src = source
        if (src != null && s.keepsVideo()) {
            if (videoSink == null) KeeperVideoSink().also { videoSink = it; src.addVideoSink(it) }
            if (audioSink == null) KeeperAudioSink().also { audioSink = it; src.addAudioSink(it) }
        } else {
            dropVideo()
        }
        if (src != null && s.keepsSteps()) {
            if (stepsJob == null) stepsJob = scope.launch { src.sent.collect { stepRing.push(it, nowMs()) } }
        } else {
            stepsJob?.cancel()
            stepsJob = null
            stepRing.clear()
        }
    }

    private fun detachLocked() {
        dropVideo()
        stepsJob?.cancel()
        stepsJob = null
        stepRing.clear()
        source = null
    }

    private fun dropVideo() {
        videoSink?.let { source?.removeVideoSink(it) }
        audioSink?.let { source?.removeAudioSink(it) }
        videoSink = null
        audioSink = null
        videoRing.clear()
        audioRing.clear()
        videoMeta = null
        audioCodec = null
    }

    /** Maps a packet's pts to the computer's clock, as the session's video buffer does. */
    private class Clock(private val nowMs: () -> Long) {
        private val clock = StreamClock()

        fun at(p: MediaPacket): Long {
            if (p.isConfig) return nowMs()
            clock.update(nowMs() * 1_000, p.ptsUs)
            return clock.toSystem(p.ptsUs) / 1_000
        }
    }

    private inner class KeeperVideoSink : VideoSink {
        private val clock = Clock(nowMs)
        override fun onMeta(meta: VideoCodecMeta) {
            videoMeta = meta
        }
        override fun onSession(width: Int, height: Int) {
            videoMeta = videoMeta?.copy(width = width, height = height)
            videoRing.sizeChanged()
        }
        override fun onPacket(p: MediaPacket) = videoRing.push(p, clock.at(p))
        override fun close() {}
    }

    private inner class KeeperAudioSink : AudioSink {
        private val clock = Clock(nowMs)
        override fun onCodec(codecId: Int) {
            audioCodec = codecId
        }
        override fun onPacket(p: MediaPacket) = audioRing.push(p, clock.at(p))
        override fun close() {}
    }
}
