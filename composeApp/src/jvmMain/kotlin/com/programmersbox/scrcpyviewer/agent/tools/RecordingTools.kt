package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.str
import com.programmersbox.scrcpyviewer.agent.BadArgs
import com.programmersbox.scrcpyviewer.agent.PermissionGate
import com.programmersbox.scrcpyviewer.media.RecordResult
import com.programmersbox.scrcpyviewer.media.Screenshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val FORMATS = listOf("mp4", "mkv")
private const val USER_STARTED = "The user started this recording; only they can stop it."
private const val OTHER_AGENT = "Another agent started this recording; only it or the user can stop it."

/**
 * `recording_start` and `recording_stop`: the mirror window's screen recording, into the user's Recordings folder.
 * An agent's recording stops by itself ([AgentRecordings]); the user's is never touched.
 */
internal fun AgentToolsImpl.recordingTools(reg: AgentToolsImpl.Registrar) {
    val minutes = AgentRecordings.MAX_MS / 60_000
    reg.session.onClose { reg.session.sessionId?.let(recordings::stopAllFor) }
    reg.tool(
        "recording_start",
        "Starts recording the phone's screen from its session (mirror window or background) into the user's " +
            "Recordings folder, and returns the file's path. Needs a session (start_session). One recording at a " +
            "time per phone. It stops by itself " +
            "after $minutes minutes or when this session ends; the file is kept.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "format" to str("The file type: mp4 (default) or mkv.", enum = FORMATS),
        ),
        readOnly = false, switch = AgentSwitch.ScreenRecording,
    ) {
        val serial = phoneSerial()
        val format = string("format")?.lowercase() ?: FORMATS.first()
        if (format !in FORMATS) throw BadArgs("format must be \"mp4\" or \"mkv\".")
        if (!phone.mirror.isOpen(serial)) return@tool AgentToolsImpl.Reply.Refused(PermissionGate.noSession(serial))
        phone.mirror.recording(serial)?.let { return@tool alreadyRecording(serial, it.file.fileName.toString()) }
        val sessionId = checkNotNull(session.sessionId) { "The session has no id" }
        val file = withContext(Dispatchers.IO) {
            Screenshot.captureFile(phone.captureDir(), phone.mirror.model(serial) ?: serial, format)
        }
        when (val r = recordings.start(serial, tool, sessionId, file)) {
            AgentRecordings.Result.NoWindow -> AgentToolsImpl.Reply.Refused(PermissionGate.noSession(serial))
            is AgentRecordings.Result.AlreadyRecording -> alreadyRecording(serial, r.file.fileName.toString())
            is AgentRecordings.Result.Started -> AgentToolsImpl.Reply.Ok(
                "Recording to ${r.owner.file}. Call recording_stop when you're done; it stops by itself after $minutes minutes.",
                "$serial · $format",
            )
        }
    }
    reg.tool(
        "recording_stop",
        "Stops the recording you started with recording_start and returns the saved file's path. Waits up to " +
            "${AgentRecordings.STOP_WAIT_MS / 1000} seconds for the file to be written. Never stops a recording the " +
            "user started.",
        schema(AgentToolsImpl.SERIAL to serialProp),
        readOnly = false, switch = AgentSwitch.ScreenRecording,
    ) {
        val serial = phoneSerial()
        val owner = recordings.ownedBy(serial)
        val endedByUser = if (owner == null) session.sessionId?.let { recordings.takeEndedByUser(serial, it) } else null
        when {
            endedByUser is RecordResult.Saved ->
                AgentToolsImpl.Reply.Ok("The user stopped it; saved to ${endedByUser.file}.", "$serial · user stopped")
            endedByUser is RecordResult.Failed -> failed(serial, endedByUser)
            owner == null && phone.mirror.recording(serial) == null ->
                AgentToolsImpl.Reply.Error("Nothing is recording on $serial.", "$serial · nothing recording")
            owner == null -> AgentToolsImpl.Reply.Refused(USER_STARTED)
            owner.sessionId != session.sessionId -> AgentToolsImpl.Reply.Refused(OTHER_AGENT)
            else -> when (val r = recordings.stop(serial, owner.sessionId)) {
                null -> AgentToolsImpl.Reply.Error("Nothing is recording on $serial.", "$serial · nothing recording")
                is AgentRecordings.Stop.StillSaving -> AgentToolsImpl.Reply.Ok(
                    "Stopped; the file is still saving to ${r.file}. Check it in a moment.", "$serial · still saving",
                )
                is AgentRecordings.Stop.Ended -> when (val result = r.result) {
                    is RecordResult.Saved -> AgentToolsImpl.Reply.Ok("Saved the recording to ${result.file}.", "$serial · saved")
                    is RecordResult.Failed -> failed(serial, result)
                }
            }
        }
    }
}

private fun failed(serial: String, r: RecordResult.Failed) =
    AgentToolsImpl.Reply.Error("The recording failed: ${r.message}", "$serial · failed")

private fun alreadyRecording(serial: String, fileName: String) =
    AgentToolsImpl.Reply.Error("$serial is already recording to $fileName.", "$serial · already recording")
