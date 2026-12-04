package com.programmersbox.scrcpyviewer.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.APP_VERSION
import com.programmersbox.scrcpyviewer.capture.ApkSaveState
import com.programmersbox.scrcpyviewer.capture.CompanionEdition
import com.programmersbox.scrcpyviewer.ui.bugreport.rememberSnackbarShareLauncher
import com.programmersbox.scrcpyviewer.ui.common.FlipNotingPolicy
import com.programmersbox.scrcpyviewer.ui.common.LayoutFlips
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.common.glideOnFlip
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.rememberShareAnchor
import com.programmersbox.scrcpyviewer.ui.common.revealLabel
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.OutlinedButton

const val COMPANION_APK_ENTRY_ID = "companion-app"
const val COMPANION_APK_TITLE = "Companion app"
const val COMPANION_APK_DESCRIPTION = "The Android app that lets this computer capture network traffic and reach a phone remotely. Save it, then install it on the device."
const val COMPANION_UNAVAILABLE = "Not included in this build"
const val APK_MIME_TYPE = "application/vnd.android.package-archive"

/** The line after a save: "scrcpy-vwr-companion-1.2.3.apk saved to Downloads". */
fun companionSavedLine(fileName: String): String = "$fileName saved to Downloads"

private fun CompanionEdition.title() = if (this == CompanionEdition.PhoneTablet) "Phone & tablet" else "Wear OS watch"

private fun CompanionEdition.floorLine() = (if (this == CompanionEdition.PhoneTablet) "Android 10+" else "Wear OS 3+") + " · v$APP_VERSION"

private val CardMinWidth = 240.dp
private val CardGap = 12.dp

/** One card per edition: side by side when both fit at [CardMinWidth], else stacked; the cards glide when that switches. */
@Composable
internal fun CompanionDownloadSection(b: SettingsBindings) {
    val flips = remember { LayoutFlips() }
    val glide = !LocalReduceMotion.current
    LookaheadScope {
        Layout(
            content = {
                for (edition in CompanionEdition.entries) {
                    Box(Modifier.glideOnFlip(this@LookaheadScope, flips, enabled = glide)) { CompanionCard(b, edition) }
                }
            },
            modifier = Modifier.fillMaxWidth(),
            measurePolicy = remember(flips) { CompanionCardsPolicy(flips) },
        )
    }
}

private class CompanionCardsPolicy(flips: LayoutFlips) : FlipNotingPolicy(flips) {
    override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
        val gap = CardGap.roundToPx()
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else CardMinWidth.roundToPx() * 2 + gap
        val sideBySide = width >= CardMinWidth.roundToPx() * measurables.size + gap * (measurables.size - 1)
        noteShape(sideBySide)
        val each = if (sideBySide) ((width - gap * (measurables.size - 1)) / measurables.size).coerceAtLeast(0) else width
        val placeables = measurables.map { it.measure(Constraints(minWidth = each, maxWidth = each)) }
        val height = if (sideBySide) placeables.maxOf { it.height } else placeables.sumOf { it.height } + gap * (placeables.size - 1)
        return layout(width, constraints.constrainHeight(height)) {
            var x = 0
            var y = 0
            placeables.forEach {
                it.placeRelative(x, y)
                if (sideBySide) x += it.width + gap else y += it.height + gap
            }
        }
    }
}

/** What a card's button slot shows now. */
private enum class SlotKind { Unavailable, Idle, Saving, Saved, Failed }

private fun slotKind(available: Boolean, save: ApkSaveState): SlotKind = when {
    save is ApkSaveState.Saved -> SlotKind.Saved
    save is ApkSaveState.Saving -> SlotKind.Saving
    save is ApkSaveState.Failed -> SlotKind.Failed
    !available -> SlotKind.Unavailable
    else -> SlotKind.Idle
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CompanionCard(b: SettingsBindings, edition: CompanionEdition) {
    val companion = b.state.companion
    val reduceMotion = LocalReduceMotion.current
    val shown = companion.save(edition)
    val kind = slotKind(companion.available(edition), shown)
    val launcher = rememberSnackbarShareLauncher()
    val anchor = rememberShareAnchor()
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (edition == CompanionEdition.PhoneTablet) Icons.Filled.PhoneAndroid else Icons.Filled.Watch,
                    contentDescription = null, modifier = Modifier.size(28.dp), tint = MaterialTheme.colorScheme.primary,
                )
                Column(Modifier.weight(1f)) {
                    Text(edition.title(), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        edition.floorLine(), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            AnimatedContent(
                targetState = shown,
                modifier = Modifier.fillMaxWidth(),
                contentKey = { slotKind(companion.available(edition), it) },
                transitionSpec = {
                    val fade = if (reduceMotion) 120 else 200
                    (fadeIn(tween(fade, delayMillis = if (reduceMotion) 0 else 60)) togetherWith fadeOut(tween(fade / 2)))
                        .using(
                            SizeTransform(clip = false) { from, to ->
                                // A window drag changes the width: follow it in the same frame. Only a content switch glides.
                                if (reduceMotion || from.width != to.width) snap<IntSize>() else layoutSpring<IntSize>()
                            },
                        )
                },
                label = "companionSlot",
            ) { save ->
                when (slotKind(companion.available(edition), save)) {
                    SlotKind.Unavailable -> Text(
                        COMPANION_UNAVAILABLE, style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SlotKind.Idle -> Button(onClick = { b.actions.onCompanionDownload(edition) }) { Text("Download", maxLines = 1) }
                    SlotKind.Saving -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    SlotKind.Failed -> Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text((save as? ApkSaveState.Failed)?.message.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                        Button(onClick = { b.actions.onCompanionDownload(edition) }) { Text("Try again", maxLines = 1) }
                    }
                    SlotKind.Saved -> {
                        val path = (save as? ApkSaveState.Saved)?.path
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                companionSavedLine(path?.fileName?.toString().orEmpty()), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (path != null) {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(onClick = { b.actions.onToolsReveal(path) }) {
                                        Text(revealLabel(OpenPlatform.current()), maxLines = 1)
                                    }
                                    if (launcher.supported) {
                                        OutlinedButton(
                                            onClick = {
                                                launcher.share(anchor) {
                                                    title = edition.title()
                                                    file(path.toString(), APK_MIME_TYPE)
                                                }
                                            },
                                            enabled = !launcher.busy,
                                            modifier = anchor.modifier,
                                        ) { Text("Share…", maxLines = 1) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
