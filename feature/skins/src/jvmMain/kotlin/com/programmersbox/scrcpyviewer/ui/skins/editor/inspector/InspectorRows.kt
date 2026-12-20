package com.programmersbox.scrcpyviewer.ui.skins.editor.inspector

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.theme.Slider
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import kotlin.math.roundToInt

/** The widest a row's control grows: a wider pane gives the label room instead of stretching the control. */
private val ControlMax = 320.dp

/**
 * A labeled inspector row: the label (with `inherited` under it while the value isn't set) beside [content], which
 * is followed by `Reset` once [set]. [controlMin] is the least width [content] asks for. Stacks the label above on narrow panes.
 */
@Composable
fun InspectorRow(
    label: String,
    set: Boolean,
    onReset: () -> Unit,
    enabled: Boolean = true,
    controlMin: Dp = 200.dp,
    content: @Composable () -> Unit,
) {
    AdaptiveRow(
        text = {
            Column {
                Text(label, style = MaterialTheme.typography.bodyMedium)
                if (!set) {
                    Text(
                        "inherited",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        control = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                // A slider or color field reports a tiny intrinsic width: [controlMin] keeps the row from going inline too early.
                Box(Modifier.weight(1f, fill = false).widthIn(min = controlMin, max = ControlMax)) { content() }
                if (set) TextButton(onClick = onReset, enabled = enabled) { Text("Reset") }
            }
        },
        textMin = 96.dp,
        fillControlWhenStacked = true,
    )
}

/**
 * A dp slider. A null [value] draws [inherited] dimmed. [onDone] ends a drag (`onValueChangeFinished`), so the
 * editor records one undo step per gesture. [format] writes the number beside the slider.
 */
@Composable
fun DpSlider(
    value: Float?,
    inherited: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    enabled: Boolean,
    onChange: (Float) -> Unit,
    onDone: () -> Unit,
    format: (Float) -> String = { it.roundToInt().toString() },
) {
    val shown = value ?: inherited
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Slider(
            value = shown.coerceIn(range),
            onValueChange = onChange,
            modifier = Modifier.weight(1f).alpha(if (value == null) 0.5f else 1f),
            enabled = enabled,
            valueRange = range,
            steps = steps,
            onValueChangeFinished = onDone,
        )
        Text(
            format(shown),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}
