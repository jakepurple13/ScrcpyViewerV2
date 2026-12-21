package com.programmersbox.scrcpyviewer.agent.tools

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.media.RecordResult
import com.programmersbox.scrcpyviewer.media.Screenshot
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.InputSender
import com.programmersbox.scrcpyviewer.scrcpy.Position
import com.programmersbox.scrcpyviewer.scrcpy.RecordingInfo
import com.programmersbox.scrcpyviewer.ui.devices.deviceTitle
import com.programmersbox.scrcpyviewer.ui.mirror.InputMapper
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorController
import com.programmersbox.scrcpyviewer.ui.mirror.follow.FollowedTouch
import com.programmersbox.scrcpyviewer.ui.mirror.follow.InputFollowing
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import java.nio.file.Path
import kotlin.math.roundToInt

/** The open mirror windows as the phone tools use them: what a window shows and its screen recording. */
interface AgentMirror {
    fun isOpen(serial: String): Boolean

    /** A copy of the frame the window shows now; null when no window is open or no frame has arrived. */
    fun latestFrame(serial: String): ImageBitmap?

    fun recording(serial: String): RecordingInfo?

    /** Starts recording to [file]. Does file I/O: call it off the UI thread. Throws when one is running or the window is closed. */
    fun startRecording(serial: String, file: Path)

    fun stopRecording(serial: String)

    /** How each recording of [serial]'s window ends. */
    fun results(serial: String): Flow<RecordResult>

    /** The name the window shows for the phone. */
    fun model(serial: String): String?

    /**
     * Sends [msg] through [serial]'s mirror session, as the window's own input does. False when no session is open,
     * it has no control (`no-control`), or it ended. [by] names the agent, for a repro's steps.
     */
    fun send(serial: String, msg: ControlMessage, by: InputSender): Boolean

    /** The size of the video frame [serial]'s window shows (the coordinates touches are sent in); null before one. */
    fun frameSize(serial: String): IntSize?

    /** Shows the window's click ring at [devicePoint] (in [frameSize] coordinates), where an agent's tap landed. */
    fun showTap(serial: String, devicePoint: Offset)
}

/**
 * [AgentMirror] over [MirrorController.open]. Agent taps show the click ring through [following]'s touches, as a
 * followed window shows its leader's.
 */
class MirrorControllerAgentMirror(controller: Lazy<MirrorController>, following: Lazy<InputFollowing>) : AgentMirror {
    private val mirrors by controller
    private val follow by following

    private fun session(serial: String) = mirrors.open.value[serial]

    override fun send(serial: String, msg: ControlMessage, by: InputSender): Boolean = session(serial)?.offer(msg, by) == true

    override fun frameSize(serial: String): IntSize? = session(serial)?.frameSize?.value

    override fun showTap(serial: String, devicePoint: Offset) {
        val size = frameSize(serial) ?: return
        val at = Position(devicePoint.x.roundToInt(), devicePoint.y.roundToInt(), size.width, size.height)
        follow.touched(FollowedTouch(serial, InputMapper.ACTION_DOWN, at))
        follow.touched(FollowedTouch(serial, InputMapper.ACTION_UP, at))
    }

    override fun isOpen(serial: String): Boolean = session(serial) != null

    override fun latestFrame(serial: String): ImageBitmap? {
        val session = session(serial) ?: return null
        return Screenshot.copyLatest { session.frames.value }
    }

    override fun recording(serial: String): RecordingInfo? = session(serial)?.recording?.value

    override fun startRecording(serial: String, file: Path) {
        checkNotNull(session(serial)) { "No mirror window is open for $serial" }
        mirrors.startAgentRecording(serial, file)
    }

    override fun stopRecording(serial: String) {
        session(serial)?.stopRecording()
    }

    // The controller's relay, never the session's own flow: that one has a single collector (the relay).
    override fun results(serial: String): Flow<RecordResult> =
        mirrors.recordingResults.filter { it.serial == serial }.map { it.result }

    override fun model(serial: String): String? = mirrors.devices.value.firstOrNull { it.serial == serial }?.let(::deviceTitle)
}
