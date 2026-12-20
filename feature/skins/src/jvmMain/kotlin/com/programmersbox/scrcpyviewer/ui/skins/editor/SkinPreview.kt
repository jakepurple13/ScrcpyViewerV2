package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import com.programmersbox.scrcpyviewer.skins.SkinLooks
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.theme.ThemeStyle
import com.programmersbox.scrcpyviewer.ui.theme.styleBackdrop

/**
 * The draft skin drawn on [AllPartsSheet], in light or [dark]. [looks] null draws Material. The sheet's wrapper
 * consumes every pointer event but the wheel, so nothing in the preview acts on a click and the sheet still scrolls. Its open menu is drawn inside the
 * preview's own box, not in a popup, so it stays clear of the editor around it.
 */
@Composable
fun SkinPreview(looks: SkinLooks?, dark: Boolean, userTheme: AppTheme, modifier: Modifier = Modifier) =
    SkinPreview(looks, dark, userTheme, modifier, onUnconsumedPointer = {})

/** [onUnconsumedPointer] is a test hook: it runs for a press the preview's layer didn't consume. */
@Composable
internal fun SkinPreview(
    looks: SkinLooks?,
    dark: Boolean,
    userTheme: AppTheme,
    modifier: Modifier = Modifier,
    onUnconsumedPointer: () -> Unit,
) {
    val theme = userTheme.copy(
        style = ThemeStyle.Custom,
        skin = looks,
        mode = if (dark) ThemeMode.Dark else ThemeMode.Light,
    )
    val unconsumed by rememberUpdatedState(onUnconsumedPointer)
    ScrcpyViewerTheme(theme) {
        Box(
            modifier.clipToBounds().styleBackdrop()
                // Sees the press after the layer below had its turn; a consumed press never reaches the count.
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            if (event.changes.any { it.pressed && !it.previousPressed && !it.isConsumed }) unconsumed()
                        }
                    }
                },
        ) {
            // The sheet's ancestor eats presses and releases before the sheet sees them (it sees them consumed, so
            // no click acts); wheel scrolling is left alone and still moves the sheet. Hover moves are consumed too,
            // but hover looks may still show on the controls. The wrapper is a focus group that cancels any
            // move of focus into it, so Tab never lands on a control and Space and Enter have none to act on.
            Box(
                Modifier.fillMaxSize().focusProperties { onEnter = { cancelFocusChange() } }.focusGroup().pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type != PointerEventType.Scroll) event.changes.forEach { it.consume() }
                        }
                    }
                },
            ) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    AllPartsSheet(SampleSnackbarData, popups = false)
                }
            }
        }
    }
}
