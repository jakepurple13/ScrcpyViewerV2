package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.apps.ApkInfo
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.apps.apkSaveName
import com.programmersbox.scrcpyviewer.files.formatSize
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.ControlSize
import com.programmersbox.scrcpyviewer.ui.common.LabelTooltip
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.revealLabel
import java.nio.file.Path

private val ApkCardShape = RoundedCornerShape(16.dp)
private val PillShape = RoundedCornerShape(20.dp)

/** What the APK card's buttons offer: save, or (just saved) show and share. */
private enum class ApkButtons { Save, Saved }

/**
 * The options sheet's APK card: the app's APK size and parts and the name it saves under, with Downloads and Save to…
 * buttons. While saving, the line under the title counts the bytes up smoothly (no fade per update) and a thin bar runs
 * along the card's bottom edge; once saved (while this sheet stays open), the buttons turn into Show in Finder and
 * Share…. The buttons go under the text when it would get too narrow, and drop their labels at the narrowest
 * ([AdaptiveRow]).
 */
@Composable
internal fun ApkCard(
    app: DeviceApp,
    info: ApkInfo?,
    save: ApkSave?,
    onSave: (chooseFolder: Boolean) -> Unit,
    onReveal: (Path) -> Unit,
    onShare: (Path) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val motion = !LocalReduceMotion.current
    // A save already done when the sheet opened is old news: only one finished while it is open shows Show / Share.
    val before = remember(app.packageName) { (save as? ApkSave.Saved)?.path }
    val saved = (save as? ApkSave.Saved)?.path?.takeIf { it != before }
    val saving = save as? ApkSave.Saving
    // The bytes ease toward each new count, so the number counts up between adb's uneven updates.
    val doneBytes by animateFloatAsState(
        saving?.progress?.done?.toFloat() ?: 0f,
        if (motion && saving != null) tween(PROGRESS_EASE_MILLIS, easing = LinearOutSlowInEasing) else snap(),
    )
    val total = saving?.progress?.total ?: 0L
    val barTarget = when {
        saved != null -> 1f
        saving != null && total > 0 -> (doneBytes / total).coerceIn(0f, 1f)
        else -> 0f
    }
    val barAlpha by animateFloatAsState(if (saving != null) 1f else 0f, if (motion) tween(300, delayMillis = if (saving != null) 0 else 250) else snap())
    Box(modifier.fillMaxWidth().clip(ApkCardShape).background(colors.surfaceContainerHigh)) {
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp)) {
            AdaptiveRow(
                text = {
                    Column {
                        Text(
                            apkTitle(info), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        // Fades only when the line's kind changes (name, saving, saved): the count inside "saving" never fades.
                        AnimatedContent(
                            targetState = apkLineKey(app, info, saving, saved),
                            transitionSpec = {
                                if (motion) fadeIn(tween(180, delayMillis = 60)).togetherWith(fadeOut(tween(100))) else fadeIn(snap()).togetherWith(fadeOut(snap()))
                            },
                        ) { key ->
                            val line = if (key == SAVING_KEY) savingLine(doneBytes.toLong(), total) else key
                            Text(
                                line, style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                            )
                        }
                    }
                },
                control = { size ->
                    val labels = size == ControlSize.Full
                    AnimatedContent(
                        targetState = if (saved != null) ApkButtons.Saved else ApkButtons.Save,
                        transitionSpec = {
                            if (motion) {
                                (fadeIn(tween(200, delayMillis = 60)) + scaleIn(tween(240), initialScale = 0.92f))
                                    .togetherWith(fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.92f))
                                    .using(SizeTransform(clip = false) { _, _ -> layoutSpring() })
                            } else {
                                fadeIn(snap()).togetherWith(fadeOut(snap())).using(SizeTransform { _, _ -> snap() })
                            }
                        },
                    ) { buttons ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            when (buttons) {
                                ApkButtons.Save -> {
                                    SavePill(
                                        Icons.Filled.Download, "Downloads", "Save APK to Downloads", labels,
                                        saving = saving != null, modifier = Modifier.weight(1f, fill = false),
                                    ) { onSave(false) }
                                    Pill(Icons.Filled.DriveFileMove, "Save to…", "Save APK to…", labels, filled = false, enabled = saving == null) { onSave(true) }
                                }
                                ApkButtons.Saved -> {
                                    val reveal = revealLabel(OpenPlatform.current())
                                    Pill(Icons.Filled.FolderOpen, reveal, reveal, labels, filled = true) { saved?.let(onReveal) }
                                    Pill(Icons.Filled.IosShare, "Share…", "Share APK", labels, filled = false) { saved?.let(onShare) }
                                }
                            }
                        }
                    }
                },
                textMin = 150.dp,
                gap = 12.dp,
            )
        }
        // The progress bar along the bottom edge; it fills to the end and fades once saved.
        Box(
            Modifier.align(Alignment.BottomStart).fillMaxWidth(barTarget).height(3.dp)
                .graphicsLayer { alpha = barAlpha }
                .clip(RoundedCornerShape(topEnd = 2.dp, bottomEnd = 2.dp)).background(colors.primary),
        )
    }
}

/** How long the count and the bar take to reach each new byte count: a bit over adb's update interval. */
private const val PROGRESS_EASE_MILLIS = 300

/** [apkLineKey] while saving: the line is [savingLine], recomposed per frame without a fade. */
private const val SAVING_KEY = "\u0000saving"

/** The line under the title, or [SAVING_KEY] while saving. */
internal fun apkLineKey(app: DeviceApp, info: ApkInfo?, saving: ApkSave.Saving?, saved: Path?): String =
    if (saving != null && saved == null) SAVING_KEY else apkLine(app, info, saving, saved)

/** "Saving… 12.3 MB of 48.2 MB", or "Saving…" while the total is unknown. */
internal fun savingLine(done: Long, total: Long): String =
    if (total > 0) "Saving… ${formatSize(done)} of ${formatSize(total)}" else "Saving…"


/** "APK · 48.2 MB" once the size is read; "APK" until then (or when the device reports none). */
internal fun apkTitle(info: ApkInfo?): String =
    if (info == null || info.totalBytes <= 0) "APK" else "APK · ${formatSize(info.totalBytes)}"

/** The line under the title: what is happening, or the parts and the name the APK saves under. */
internal fun apkLine(app: DeviceApp, info: ApkInfo?, saving: ApkSave.Saving?, saved: Path?): String = when {
    saved != null -> "Saved ${saved.fileName}"
    saving != null -> savingLine(saving.progress.done, saving.progress.total)
    info == null -> "Reading the APK…"
    info.split -> "Base + ${info.paths.size - 1} split${if (info.paths.size > 2) "s" else ""} · ${apkSaveName(app, true)}/"
    else -> apkSaveName(app, false)
}

/** A pill button; without [label] it is icon only with [description] as its tooltip. */
@Composable
private fun Pill(
    icon: ImageVector,
    label: String,
    description: String,
    showLabel: Boolean,
    filled: Boolean,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val container = if (filled) colors.primary else Color.Transparent
    val content = if (filled) colors.onPrimary else colors.primary
    PillFrame(container, content, if (filled) null else colors.outline, description, showLabel, enabled, modifier, onClick) {
        PillContent(icon, label, showLabel, content)
    }
}

/**
 * The Downloads pill. While [saving] it turns outlined and reads "Saving" (the bar along the card shows the progress);
 * its colors and label ease between the two.
 */
@Composable
private fun SavePill(
    icon: ImageVector,
    label: String,
    description: String,
    showLabel: Boolean,
    saving: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val motion = !LocalReduceMotion.current
    val container by animateColorAsState(if (saving) Color.Transparent else colors.primary, if (motion) tween(200) else snap())
    val content by animateColorAsState(if (saving) colors.primary else colors.onPrimary, if (motion) tween(200) else snap())
    val outline by animateColorAsState(if (saving) colors.outline else colors.outline.copy(alpha = 0f), if (motion) tween(200) else snap())
    PillFrame(container, content, outline, description, showLabel, enabled = !saving, modifier, onClick) {
        AnimatedContent(
            targetState = saving,
            transitionSpec = {
                if (motion) fadeIn(tween(160, delayMillis = 40)).togetherWith(fadeOut(tween(100))).using(SizeTransform { _, _ -> layoutSpring() })
                else fadeIn(snap()).togetherWith(fadeOut(snap())).using(SizeTransform { _, _ -> snap() })
            },
        ) { busy -> PillContent(icon, if (busy) "Saving" else label, showLabel, content) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PillFrame(
    container: Color,
    content: Color,
    outline: Color?,
    description: String,
    showLabel: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    inner: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    val frame = @Composable {
        Box(
            modifier.height(40.dp).widthIn(min = 40.dp).clip(PillShape).background(container)
                .then(if (outline != null) Modifier.border(1.dp, outline, PillShape) else Modifier)
                .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                .semantics { contentDescription = description },
            contentAlignment = Alignment.Center,
        ) { inner() }
    }
    if (showLabel) {
        frame()
    } else {
        TooltipArea(tooltip = { LabelTooltip(description) }) { frame() }
    }
}

@Composable
private fun PillContent(icon: ImageVector, label: String, showLabel: Boolean, tint: Color) {
    Row(
        Modifier.padding(horizontal = if (showLabel) 16.dp else 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, Modifier.size(18.dp), tint = tint)
        if (showLabel) Text(label, style = MaterialTheme.typography.labelLarge, color = tint, maxLines = 1, softWrap = false)
    }
}
