package com.programmersbox.scrcpyviewer.repro

import com.programmersbox.scrcpyviewer.media.StreamClock
import com.programmersbox.scrcpyviewer.scrcpy.AudioSink
import com.programmersbox.scrcpyviewer.scrcpy.SentInput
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
    val sent: Flow<SentInput>
}

fun ScrcpySession.asReproSource(): ReproSource = object : ReproSource {
    override fun addVideoSink(sink: VideoSink) = this@asReproSource.addVideoSink(sink)
    override fun removeVideoSink(sink: VideoSink) = this@asReproSource.removeVideoSink(sink)
    override fun addAudioSink(sink: AudioSink) = this@asReproSource.addAudioSink(sink)
    override fun removeAudioSink(sink: AudioSink) = this@asReproSource.removeAudioSink(sink)
    override val sent: Flow<SentInput> get() = this@asReproSource.sent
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
    /** The session before the last Reconnect, while any of it is inside the window. */
    val previous: ReproSegment? = null,
)

/** One session's streams, kept when a Reconnect replaced it. */
class ReproSegment(val video: KeptStream?, val audio: KeptStream?, val videoMeta: VideoCodecMeta?, val audioCodec: Int?)

/**
 * One mirror window's last minute: video and audio packets and the input it sent, as [settings] say. [attach] moves
 * it to a session (a Reconnect gives the window a new one); the steps carry over, and the old session's streams stay
 * as [ReproSnapshot.previous] until they leave the window, so a repro saved after a Reconnect still shows the bug.
 * Settings changes apply at once, and a source turned off frees what it held. [dispose] when the window closes.
 */
class ReproKeeper(
    val serial: String,
    private val settings: StateFlow<ReproSettings>,
    private val scope: CoroutineScope,
    /** The phone's name in a saved file. */
    internal val model: () -> String = { serial },
    /** The window's latest frame, for the screenshot of a save without the sheet. */
    internal val frame: () -> androidx.compose.ui.graphics.ImageBitmap? = { null },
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
    @Volatile private var previous: ReproSegment? = null

    private val settingsJob = scope.launch { settings.collect { apply(it) } }

    /** Bytes held by the video and audio rings, and the session before a Reconnect. */
    val bytes: Long get() = videoRing.bytes + audioRing.bytes + previousBytes()

    private fun previousBytes(): Long = previous?.let { seg ->
        listOfNotNull(seg.video, seg.audio).sumOf { st -> st.packets.sumOf { it.packet.data.size.toLong() } + (st.config?.data?.size ?: 0) }
    } ?: 0L

    fun attach(source: ReproSource) = synchronized(lock) {
        detachLocked()
        this.source = source
        apply(settings.value)
    }

    fun detach() = synchronized(lock) { detachLocked() }

    /** Stops for good: the window closed. Frees everything. */
    fun dispose() {
        settingsJob.cancel()
        synchronized(lock) {
            detachLocked()
            previous = null
            stepRing.clear()
        }
    }

    fun snapshot(): ReproSnapshot = ReproSnapshot(
        serial, videoRing.snapshot(), audioRing.snapshot(), videoMeta, audioCodec, stepRing.snapshot(), nowMs(),
        currentPrevious(),
    )

    /** The previous session, or null once all of it has left the window (which also frees it). */
    private fun currentPrevious(): ReproSegment? = synchronized(lock) {
        val seg = previous ?: return@synchronized null
        val end = listOfNotNull(seg.video?.endMs, seg.audio?.endMs).maxOrNull()
        if (end == null || end < nowMs() - windowMs) {
            previous = null
            null
        } else {
            seg
        }
    }

    private fun apply(s: ReproSettings) = synchronized(lock) {
        val ms = s.window.seconds * 1_000L
        videoRing.setWindow(ms)
        audioRing.setWindow(ms)
        stepRing.setWindow(ms)
        val src = source
        if (src != null && s.keepsVideo()) {
            if (videoSink == null) KeeperVideoSink().also { videoSink = it; src.addVideoSink(it) }
            if (audioSink == null) KeeperAudioSink().also { audioSink = it; src.addAudioSink(it) }
        } else if (!s.keepsVideo()) {
            dropVideo()
            previous = null
        }
        if (src != null && s.keepsSteps()) {
            if (stepsJob == null) stepsJob = scope.launch { src.sent.collect { stepRing.push(it.message, nowMs(), it.by) } }
        } else {
            stepsJob?.cancel()
            stepsJob = null
            if (!s.keepsSteps()) stepRing.clear()
        }
    }

    /** Leaves the session: its streams become [previous], and the steps stay for the next one. */
    private fun detachLocked() {
        val video = videoRing.snapshot()
        val audio = audioRing.snapshot()
        if (video != null || audio != null) previous = ReproSegment(video, audio, videoMeta, audioCodec)
        dropVideo()
        stepsJob?.cancel()
        stepsJob = null
        source = null
    }

    private fun dropVideo() {
        // Stop first: a packet already on its way must not land after the clear.
        videoSink?.active = false
        audioSink?.active = false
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
        @Volatile var active = true
        private val clock = Clock(nowMs)
        override fun onMeta(meta: VideoCodecMeta) {
            if (active) videoMeta = meta
        }
        override fun onSession(width: Int, height: Int) {
            if (!active) return
            val meta = videoMeta
            // A session item with the size the stream already has (a capture reset) keeps the kept minute.
            if (meta != null && meta.width == width && meta.height == height) return
            videoMeta = meta?.copy(width = width, height = height)
            videoRing.sizeChanged()
        }
        override fun onPacket(p: MediaPacket) {
            if (active) videoRing.push(p, clock.at(p))
        }
        override fun close() {}
    }

    private inner class KeeperAudioSink : AudioSink {
        @Volatile var active = true
        private val clock = Clock(nowMs)
        override fun onCodec(codecId: Int) {
            if (active) audioCodec = codecId
        }
        override fun onPacket(p: MediaPacket) {
            if (active) audioRing.push(p, clock.at(p))
        }
        override fun close() {}
    }
}
