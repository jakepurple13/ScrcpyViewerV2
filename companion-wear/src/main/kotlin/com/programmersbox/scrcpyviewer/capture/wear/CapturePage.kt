package com.programmersbox.scrcpyviewer.capture.wear

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalScrollCaptureInProgress
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.ScrollIndicator
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import com.programmersbox.scrcpyviewer.capture.CaptureState
import com.programmersbox.scrcpyviewer.capture.ui.watchCapture

/** The Capture page: what is watched, each app with its request count, and Stop watching. */
@Composable
internal fun CapturePage(capture: CaptureState, onStop: () -> Unit, appLabel: (String) -> String) {
    val lines = remember(capture) { watchCapture(capture, label = appLabel) }
    val list = rememberTransformingLazyColumnState()
    KeepAtTop(list)
    val spec = rememberTransformationSpec()
    val colors = MaterialTheme.colorScheme
    ScreenScaffold(
        scrollState = list,
        scrollIndicator = { if (!LocalScrollCaptureInProgress.current) ScrollIndicator(list, Modifier.align(Alignment.CenterEnd)) },
    ) { padding ->
        TransformingLazyColumn(state = list, contentPadding = roundListPadding(padding)) {
            item(key = "header") {
                Text(
                    lines.header,
                    Modifier.fillMaxWidth().padding(horizontal = sidePadding(TITLE_SIDE)).transformedHeight(this, spec),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.primary,
                    textAlign = TextAlign.Center,
                )
            }
            item(key = "title") {
                AnimatedContent(
                    lines.title,
                    Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transitionSpec = { fadeIn(tween(200)).togetherWith(fadeOut(tween(120))) },
                    label = "captureTitle",
                ) { title ->
                    Box(Modifier.fillMaxWidth().padding(horizontal = sidePadding(TITLE_SIDE)), contentAlignment = Alignment.Center) {
                        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                    }
                }
            }
            lines.body?.let { body ->
                item(key = "body") {
                    Text(
                        body,
                        Modifier.fillMaxWidth().padding(horizontal = sidePadding(BODY_SIDE)).transformedHeight(this, spec).animateItem(),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            items(lines.apps, key = { "app:" + it.pkg }) { app ->
                Row(
                    Modifier.fillMaxWidth().transformedHeight(this, spec).animateItem()
                        .clip(RoundedCornerShape(18.dp)).background(colors.surfaceContainer)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.size(20.dp).clip(CircleShape).background(colors.primaryContainer), Alignment.Center) {
                        Text(app.name.take(1), style = MaterialTheme.typography.labelSmall, color = colors.onPrimaryContainer)
                    }
                    Text(app.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    AnimatedContent(
                        app.count,
                        transitionSpec = { fadeIn(tween(200)).togetherWith(fadeOut(tween(120))) },
                        label = "count",
                    ) { count -> Text(count, style = MaterialTheme.typography.labelMedium, color = colors.primary) }
                }
            }
            lines.stop?.let { stop ->
                item(key = "stop") {
                    Button(
                        onClick = onStop,
                        modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).animateItem(),
                        colors = ButtonDefaults.filledTonalButtonColors(),
                        transformation = SurfaceTransformation(spec),
                    ) { Text(stop, Modifier.fillMaxWidth(), textAlign = TextAlign.Center) }
                }
            }
        }
    }
}
