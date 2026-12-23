package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import kotlin.math.floor
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.CropSquare
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.media.Screenshot
import kotlinx.coroutines.flow.first

private val toolbarIcons: Map<MirrorAction, ImageVector> = mapOf(
    MirrorAction.Back to Icons.AutoMirrored.Filled.ArrowBack,
    MirrorAction.Home to Icons.Outlined.Circle,
    MirrorAction.Recents to Icons.Outlined.CropSquare,
    MirrorAction.VolumeUp to Icons.AutoMirrored.Filled.VolumeUp,
    MirrorAction.VolumeDown to Icons.AutoMirrored.Filled.VolumeDown,
    MirrorAction.Rotate to Icons.Filled.ScreenRotation,
    MirrorAction.Power to Icons.Filled.PowerSettingsNew,
    MirrorAction.QuickActions to Icons.Filled.Bolt,
    MirrorAction.Screenshot to Icons.Filled.PhotoCamera,
    MirrorAction.Record to Icons.Filled.FiberManualRecord,
    MirrorAction.InstallApk to Icons.Filled.Android,
    MirrorAction.PushFile to Icons.Filled.UploadFile,
)

/** The side toolbar's width, between the stage and the quick actions sheet. */
internal val SIDE_TOOLBAR_WIDTH = 64.dp

/** The Rotate button's icon spins once over this long when pressed. */
private const val ROTATE_SPIN_MILLIS = 500

@Composable
internal fun SideToolbar(
    state: MirrorUiState,
    onAction: (MirrorAction) -> Unit,
    screenshotButton: ScreenBoundsRef? = null,
    modifier: Modifier = Modifier,
    /** How often Rotate was pressed: its icon spins once for each. */
    rotatePresses: Int = 0,
) {
    val colors = MaterialTheme.colorScheme
    val spin = remember { Animatable(0f) }
    val reduceMotion = LocalReduceMotion.current
    LaunchedEffect(rotatePresses) {
        if (rotatePresses == 0 || reduceMotion) return@LaunchedEffect
        // A press during a spin goes on from there to the next full turn.
        spin.animateTo((floor(spin.value / 360f) + 1f) * 360f, tween(ROTATE_SPIN_MILLIS, easing = EmphasizedDecelerate))
        spin.snapTo(0f)
    }
    Column(
        modifier.width(SIDE_TOOLBAR_WIDTH).fillMaxHeight().background(colors.surfaceContainer).verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        val groups = listOf(
            listOf(MirrorAction.Back, MirrorAction.Home, MirrorAction.Recents),
            listOf(MirrorAction.VolumeUp, MirrorAction.VolumeDown, MirrorAction.Rotate, MirrorAction.Power, MirrorAction.QuickActions),
            listOf(MirrorAction.Screenshot, MirrorAction.Record),
            listOf(MirrorAction.InstallApk, MirrorAction.PushFile),
        )
        groups.forEachIndexed { i, group ->
            if (i > 0) HorizontalDivider(Modifier.width(28.dp).padding(vertical = 4.dp), color = colors.outlineVariant)
            group.forEach { action ->
                val recording = action == MirrorAction.Record && state.recordingLabel != null
                val enabled = when (action) {
                    MirrorAction.Screenshot -> state.screenshotEnabled
                    MirrorAction.Record -> state.recordEnabled
                    MirrorAction.InstallApk, MirrorAction.PushFile -> state.transferEnabled
                    MirrorAction.QuickActions -> state.quickActions.enabled
                    else -> state.actionsEnabled
                }
                ToolbarButton(
                    action, enabled,
                    label = if (recording) "Stop recording" else action.label,
                    tint = if (recording) colors.error else null,
                    selected = action == MirrorAction.QuickActions && state.quickActions.open,
                    modifier = if (action == MirrorAction.Screenshot && screenshotButton != null) Modifier.screenBoundsOf(screenshotButton) else Modifier,
                    iconModifier = if (action == MirrorAction.Rotate) Modifier.graphicsLayer { rotationZ = spin.value } else Modifier,
                ) { onAction(action) }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ToolbarButton(
    action: MirrorAction,
    enabled: Boolean,
    label: String,
    tint: Color?,
    selected: Boolean = false,
    modifier: Modifier = Modifier,
    iconModifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    TooltipArea(
        tooltip = {
            LabelTooltip(label)
        },
    ) {
        val colors = MaterialTheme.colorScheme
        val buttonColors = if (selected) {
            IconButtonDefaults.iconButtonColors(containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer)
        } else {
            IconButtonDefaults.iconButtonColors()
        }
        IconButton(onClick = onClick, modifier = modifier, enabled = enabled, colors = buttonColors) {
            Icon(
                toolbarIcons.getValue(action),
                contentDescription = label,
                modifier = iconModifier,
                tint = if (enabled && tint != null) tint else LocalContentColor.current,
            )
        }
    }
}

@Composable
fun StatusLine(state: MirrorUiState, readouts: StatusReadouts? = null) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxWidth().background(colors.surfaceContainer)) {
        // Secondary readouts go first when narrow: the encoder, then the "shown at" suffix, then the fps.
        val showCodec = maxWidth >= 600.dp
        val showMax = maxWidth >= 480.dp
        val showFps = maxWidth >= 300.dp
        val transferMax = maxWidth * 0.6f
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val style = MaterialTheme.typography.labelMedium
            val recordingLabel = if (readouts != null) readouts.recordingLabel.value else state.recordingLabel
            recordingLabel?.let {
                Text(it, style = style, color = colors.error, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
            }
            // A trace recording on this phone: red like the screen recording's, after it when both run.
            val traceLabel = if (readouts != null) readouts.traceLabel.value else state.traceLabel
            traceLabel?.let {
                Text(it, style = style, color = colors.error, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
            }
            state.transferLabel?.let {
                // Measured before the weighted readouts, so the frame size ellipsizes first; capped for long names.
                Row(Modifier.widthIn(max = transferMax), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
                    Text(it, Modifier.weight(1f, fill = false), style = style, color = colors.primary, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            }
            val fs = state.frameSize
            val size = if (fs == null) "—" else "${fs.width} × ${fs.height}" + (if (showMax) state.maxSize?.let { " shown at $it max" } ?: "" else "")
            Text(size, Modifier.weight(1f, fill = false), style = style, color = colors.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            if (showCodec) Text("${state.codec} · ${state.bitRate}", style = style, color = colors.onSurfaceVariant, maxLines = 1, softWrap = false)
            if (showFps) Text("%.1f fps".format(readouts?.fps?.value ?: state.fps), style = style, color = colors.onSurfaceVariant, maxLines = 1, softWrap = false)
            state.audioNote?.let {
                Text(it, Modifier.weight(1f, fill = false), style = style, color = colors.onSurfaceVariant, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            state.captureHint?.let {
                Text(it, Modifier.weight(1f, fill = false), style = style, color = colors.primary, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
