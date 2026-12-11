package com.programmersbox.scrcpyviewer.ui.common

import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.TextButton

/** A button at the end of a dialog card: [danger] fills it with the error color; [initialFocus] marks where focus starts. */
class DialogButton(val label: String, val danger: Boolean = false, val initialFocus: Boolean = false, val onClick: () -> Unit)

/** Shows [button]: a filled error-colored button when it is a danger one, a text button otherwise. */
@Composable
fun DialogButtonView(button: DialogButton, modifier: Modifier = Modifier) {
    if (button.danger) {
        val colors = MaterialTheme.colorScheme
        Button(
            onClick = button.onClick, modifier = modifier,
            colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError),
        ) { Text(button.label) }
    } else {
        TextButton(onClick = button.onClick, modifier = modifier) { Text(button.label) }
    }
}
