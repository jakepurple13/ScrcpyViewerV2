package com.programmersbox.scrcpyviewer.ui.settings

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.programmersbox.scrcpyviewer.ui.theme.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.skins.winamp.WinampRow
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.animateHeight
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.AlertDialog
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton
import kotlinx.coroutines.delay
import org.jetbrains.skia.Image as SkiaImage

/** How far into its entrance a summary row is, 0..1. Read by tests; nothing else uses it. */
internal val WinampRowAlpha = SemanticsPropertyKey<Float>("WinampRowAlpha")
private var SemanticsPropertyReceiver.winampRowAlpha by WinampRowAlpha

private const val StaggerMillis = 60L

/** The progress and summary of a Winamp import. Buttons come with the result; Esc or a click outside is [onClose]. */
@Composable
internal fun WinampImportDialog(dialog: SkinDialog.Winamp, onUse: () -> Unit, onOpen: () -> Unit, onClose: () -> Unit) {
    val done = dialog.result
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text((if (done != null) "Imported " else "Importing ") + dialog.fileName, maxLines = 2) },
        text = { WinampImportBody(dialog) },
        confirmButton = {
            if (done != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onOpen) { Text("Open in editor", maxLines = 1) }
                    Button(onUse) { Text("Use it", maxLines = 1) }
                }
            }
        },
    )
}

@Composable
private fun WinampImportBody(dialog: SkinDialog.Winamp) {
    val done = dialog.result
    val reduceMotion = LocalReduceMotion.current
    val progress by animateFloatAsState(dialog.progress, if (reduceMotion) snap() else tween(300))
    // The tag sits outside animateHeight, so a test reads the animated height. The card grows with a spring when rows arrive.
    Column(Modifier.fillMaxWidth().testTag("winampBody").animateHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LinearProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val preview = remember(done?.preview) {
                done?.preview?.let { bytes -> runCatching { SkiaImage.makeFromEncoded(bytes).use { it.toComposeImageBitmap() } }.getOrNull() }
            }
            if (preview != null) {
                Image(
                    preview, "Preview of the converted skin",
                    Modifier.sizeIn(maxWidth = 120.dp, maxHeight = 60.dp),
                    filterQuality = FilterQuality.Medium,
                )
            }
            Text(
                winampStatus(done),
                Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (done != null) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 280.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                done.rows.forEachIndexed { i, row -> SummaryRow(row, i, reduceMotion) }
            }
        }
    }
}

/** The line beside the preview. */
internal fun winampStatus(done: WinampDone?): String {
    if (done == null) return "Reading the skin's images…"
    val groups = done.rows.count { it.kind == WinampRow.Kind.Converted }
    val controls = done.rows.any { it.kind == WinampRow.Kind.Skipped && it.title.startsWith("Play, pause") }
    return "Converted $groups groups of parts" + if (controls) " · skipped player controls" else ""
}

/** One row of the summary: it rises 8 dp and fades in, [index] × 60 ms after the first. Under reduce motion it is just there. */
@Composable
private fun SummaryRow(row: WinampRow, index: Int, reduceMotion: Boolean) {
    var shown by remember { mutableStateOf(reduceMotion) }
    LaunchedEffect(Unit) {
        if (!reduceMotion) {
            delay(StaggerMillis * index)
            shown = true
        }
    }
    val alpha by animateFloatAsState(if (shown) 1f else 0f, if (reduceMotion) snap() else tween(180))
    val rise by animateDpAsState(if (shown) 0.dp else 8.dp, if (reduceMotion) snap() else layoutSpring())
    val error = row.kind == WinampRow.Kind.Warning
    val tint = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth()
            .graphicsLayer { translationY = rise.toPx() }
            .alpha(alpha.coerceIn(0f, 1f))
            .semantics(mergeDescendants = true) { winampRowAlpha = alpha.coerceIn(0f, 1f) },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            when (row.kind) { WinampRow.Kind.Converted -> "✓"; WinampRow.Kind.Skipped -> "–"; WinampRow.Kind.Warning -> "!" },
            color = if (error) tint else MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.bodyMedium,
        )
        Column(Modifier.weight(1f)) {
            Text(row.title, style = MaterialTheme.typography.bodyMedium, color = tint)
            Text(
                row.detail, Modifier.padding(top = 2.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
