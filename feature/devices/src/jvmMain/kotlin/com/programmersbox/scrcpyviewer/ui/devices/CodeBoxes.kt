package com.programmersbox.scrcpyviewer.ui.devices

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner

/**
 * Six boxes for a 6-digit code over one hidden text field, so typing, Backspace and pasting "123 456" all work. Only
 * digits get through ([onDigits] gets the raw text; the caller filters). The box the next digit goes in is outlined in
 * primary while the field has focus, which it takes when it first shows.
 */
@Composable
internal fun CodeBoxes(digits: String, onDigits: (String) -> Unit, modifier: Modifier = Modifier) {
    val focus = remember { FocusRequester() }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    LaunchedEffect(focus) { runCatching { focus.requestFocus() } }
    BasicTextField(
        value = digits,
        onValueChange = onDigits,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        interactionSource = interaction,
        modifier = modifier.focusRequester(focus),
        decorationBox = { field ->
            Box {
                // The real field stays in the layout (it takes the keys) but draws nothing.
                Box(Modifier.width(1.dp).alpha(0f)) { field() }
                Row(Modifier.fillMaxWidth().widthIn(max = 372.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(6) { i ->
                        val caret = focused && i == digits.length
                        val color by animateColorAsState(
                            when {
                                caret -> MaterialTheme.colorScheme.primary
                                i < digits.length -> MaterialTheme.colorScheme.outline
                                else -> MaterialTheme.colorScheme.outlineVariant
                            },
                            tween(120),
                            label = "code box",
                        )
                        Box(
                            Modifier.weight(1f).height(56.dp).testTag("code-box")
                                .border(if (caret) 2.dp else 1.dp, color, styledCorner(10.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                digits.getOrNull(i)?.toString() ?: "",
                                style = MaterialTheme.typography.headlineSmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        },
    )
}
