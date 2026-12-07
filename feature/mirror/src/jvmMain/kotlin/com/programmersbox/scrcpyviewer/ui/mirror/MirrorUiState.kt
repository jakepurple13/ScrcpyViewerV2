package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.foundation.background
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Android
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.media.Screenshot
import com.programmersbox.scrcpyviewer.media.VideoDecoder
import com.programmersbox.scrcpyviewer.options.OptionType
import com.programmersbox.scrcpyviewer.options.OptionValues
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.SessionStatus
import com.programmersbox.scrcpyviewer.scrcpy.StreamProtocol
import kotlinx.coroutines.flow.first

/** Side toolbar buttons; [keycode] buttons send that Android key down and up. */
enum class MirrorAction(val label: String, val keycode: Int? = null) {
    Back("Back", InputMapper.KEYCODE_BACK),
    Home("Home", InputMapper.KEYCODE_HOME),
    Recents("Recents", InputMapper.KEYCODE_APP_SWITCH),
    VolumeUp("Volume up", InputMapper.KEYCODE_VOLUME_UP),
    VolumeDown("Volume down", InputMapper.KEYCODE_VOLUME_DOWN),
    Rotate("Rotate"),
    Power("Power", InputMapper.KEYCODE_POWER),
    QuickActions("Quick actions"),
    Screenshot("Screenshot"),
    Record("Record"),
    InstallApk("Install APK…"),
    PushFile("Push file…"),
}

/** Control messages for a toolbar action; Screenshot, Record, QuickActions, InstallApk and PushFile send nothing (the window handles them). */
fun MirrorAction.messages(): List<ControlMessage> = when {
    keycode != null -> listOf(
        ControlMessage.InjectKeycode(InputMapper.KEY_ACTION_DOWN, keycode, 0, 0),
        ControlMessage.InjectKeycode(InputMapper.KEY_ACTION_UP, keycode, 0, 0),
    )
    this == MirrorAction.Rotate -> listOf(ControlMessage.RotateDevice)
    else -> emptyList()
}

data class MirrorUiState(
    val model: String,
    /** "Android 15 · USB". */
    val details: String,
    val status: SessionStatus,
    val error: String? = null,
    val frameSize: IntSize? = null,
    val maxSize: Int? = null,
    val codec: String = "H.264",
    val bitRate: String = "8 Mbps",
    val fps: Double = 0.0,
    /** Zoom of the image (1 = one frame pixel per screen pixel); null is "Fit to window". */
    val zoom: Float? = null,
    /** On-screen scale of the image while fitted, for the percent label and the first zoom step. */
    val fittedScale: Float = 1f,
    val stretch: Boolean = false,
    val canReconnect: Boolean = false,
    val command: String = "scrcpy",
    val background: Color? = null,
    val actionsEnabled: Boolean = true,
    /** Set while the UHID mouse holds the pointer: "Mouse captured — press <key> to release". */
    val captureHint: String? = null,
    /** "No audio from device" when the device sent no audio stream, "No audio output device" when it cannot play. */
    val audioNote: String? = null,
    /** A frame is shown, so a screenshot can be taken. */
    val screenshotEnabled: Boolean = false,
    /** Recording can be started (session running) or stopped. */
    val recordEnabled: Boolean = false,
    /**
     * "● REC mm:ss" while recording. With [StatusReadouts] the status line shows the ticking label from there, and
     * this one only marks that a recording runs.
     */
    val recordingLabel: String? = null,
    /**
     * "Recording trace 0:12" while a Perfetto trace records on this phone (red, after [recordingLabel] when both run).
     * With [StatusReadouts] the status line shows the label from there instead.
     */
    val traceLabel: String? = null,
    /** `display-orientation`: how the frame is turned on screen. */
    val orientation: DisplayOrientation = DisplayOrientation.R0,
    /** Install APK… and Push file… can be used (adb available, device connected). */
    val transferEnabled: Boolean = false,
    /** "Installing app.apk…" / "Pushing 2 of 3: photo.jpg…" while the install/push queue runs. */
    val transferLabel: String? = null,
    /** Set while files are dragged over the window. */
    val dropHint: DropHint? = null,
    /**
     * The quick actions sheet right of the toolbar. The window puts only what it and the toolbar read here (open,
     * enabled, tab, widths) and gives the panel the full state through [MirrorContent]'s `quickActionsPanelState`.
     */
    val quickActions: QuickActionsUiState = QuickActionsUiState(),
) {
    val fit: Boolean get() = zoom == null

    /** The session ended (or failed): the stage shows its last frame, greyed, under the Disconnected card. */
    val disconnected: Boolean get() = status == SessionStatus.Disconnected || status == SessionStatus.Failed
}

/**
 * The status line's readouts that change every second (the decoded fps, the REC timer), as state read by the status
 * line alone: carried in [MirrorUiState] they would recompose the whole window content on every tick.
 */
@Stable
class StatusReadouts(
    val fps: State<Double>,
    val recordingLabel: State<String?>,
    /** "Recording trace 0:12" while a trace records on this phone. */
    val traceLabel: State<String?> = mutableStateOf(null),
)

/** Milliseconds on the monotonic clock the click dots use. */
internal fun monotonicMillis(): Long = System.nanoTime() / 1_000_000

/** "● REC mm:ss" for a recording running for [elapsedNanos]. */
fun recordingLabel(elapsedNanos: Long): String {
    val seconds = (elapsedNanos / 1_000_000_000L).coerceAtLeast(0)
    return "● REC %02d:%02d".format(seconds / 60, seconds % 60)
}

/** `<model> · <serial>`, or the `window-title` option. */
fun mirrorTitle(model: String, serial: String, values: OptionValues): String =
    values.entries["window-title"]?.takeIf { it.isNotBlank() } ?: "$model · $serial"

/** "8 Mbps" from the `video-bit-rate` value (default 8M). */
fun bitRateLabel(value: String?): String {
    val bits = value?.let { OptionType.BitRate.toBitsPerSecond(it) } ?: 8_000_000L
    return when {
        bits >= 1_000_000 && bits % 1_000_000 == 0L -> "${bits / 1_000_000} Mbps"
        bits >= 1_000_000 -> "%.1f Mbps".format(bits / 1e6)
        else -> "${bits / 1000} Kbps"
    }
}

fun codecLabel(value: String?): String = VideoDecoder.codecName(
    when (value) {
        "h265" -> StreamProtocol.CODEC_H265
        "av1" -> StreamProtocol.CODEC_AV1
        "vp8" -> StreamProtocol.CODEC_VP8
        "vp9" -> StreamProtocol.CODEC_VP9
        else -> StreamProtocol.CODEC_H264
    }
)

/** "#RGB" / "#RRGGBB" (with or without #) as a color. */
fun parseHexColor(value: String?): Color? {
    val hex = value?.removePrefix("#") ?: return null
    val full = when (hex.length) {
        3 -> hex.map { "$it$it" }.joinToString("")
        6 -> hex
        else -> return null
    }
    return full.toLongOrNull(16)?.let { Color(0xFF000000 or it) }
}
