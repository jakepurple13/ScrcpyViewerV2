package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.emulator.PendingState
import com.programmersbox.scrcpyviewer.emulator.SystemImage
import com.programmersbox.scrcpyviewer.emulator.formatSize
import com.programmersbox.scrcpyviewer.emulator.playStoreTags
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.animateHeight
import com.programmersbox.scrcpyviewer.ui.common.dialogWidth
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner

/** An installed version as the list shows it. */
private data class VersionRow(val version: InstalledVersion, val unused: Boolean, val deleting: Boolean)

/** What the dialog goes by. */
private data class Versions(val rows: List<VersionRow>, val unused: List<InstalledVersion>, val total: Long?)

private enum class Trailing { Size, Asking }

/**
 * Every installed Android version, with what uses it and its size. One in [unused] has a bin, which asks in its row with
 * Keep and Delete; the footer deletes all of them. Those in [deleting], by [SystemImage.sysdir], say so until
 * [versions] drops them. [onDelete] gets sysdirs, and the dialog stays open. Each opening starts without a question.
 */
@Composable
fun AndroidVersionsDialog(
    visible: Boolean,
    versions: List<InstalledVersion>,
    unused: List<InstalledVersion>,
    deleting: Set<String>,
    onDelete: (sysdirs: Set<String>) -> Unit,
    onDismiss: () -> Unit,
    motion: Boolean = !LocalReduceMotion.current,
) {
    val known = heldWhileLeaving(
        visible,
        Versions(
            versions.map { VersionRow(it, unused = it in unused, deleting = it.image.sysdir in deleting) },
            unused,
            versions.takeIf { all -> all.none { it.size == null } }?.let(::totalSize),
        ),
    )
    val live by rememberUpdatedState(visible)
    // Nothing is deleted from a dialog that is closing.
    val delete = { sysdirs: Set<String> -> if (live) onDelete(sysdirs) }
    EmulatorDialog(visible, onDismiss, Modifier.dialogWidth(460.dp), motion) { close ->
        var asked by remember { mutableStateOf<String?>(null) }
        // One that isn't unused any more has no question, also if it becomes unused again.
        val gone = asked != null && known.unused.none { it.image.sysdir == asked }
        LaunchedEffect(gone) { if (gone) asked = null }
        Column {
            Column(Modifier.padding(start = 24.dp, top = 24.dp, end = 24.dp)) {
                Text(
                    "Android versions", Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    "On this computer, for your emulators.", Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(
                Modifier.weight(1f, fill = false).padding(top = 14.dp).verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp),
            ) {
                AnimatedRows(
                    known.rows,
                    key = { it.version.image.sysdir },
                    // Only one that is being deleted leaves.
                    leaving = { it.copy(unused = false, deleting = true) },
                    motion,
                ) { row ->
                    val sysdir = row.version.image.sysdir
                    VersionItem(
                        row,
                        asking = row.unused && asked == sysdir,
                        onAsk = { asked = sysdir },
                        onKeep = { asked = null },
                        onDelete = { delete(setOf(sysdir)) },
                        motion,
                    )
                }
                AnimatedVisibility(known.rows.isEmpty(), enter = growEnter(motion), exit = shrinkExit(motion)) {
                    Text(
                        "No Android versions on this computer.", Modifier.padding(bottom = 6.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Footer(
                known, onDelete = { delete(known.unused.mapTo(mutableSetOf()) { it.image.sysdir }) },
                onClose = { close(onDismiss) }, motion,
            )
        }
    }
}

/** "Play Store" or "Google APIs" for a phone's or tablet's; the titles of the others say what they are. */
private val SystemImage.variant: String?
    get() = when (tag) {
        in playStoreTags -> "Play Store"
        "google_apis" -> "Google APIs"
        else -> null
    }

/** Its title with the [variant], as the row shows them: two versions can have the same title. */
private val SystemImage.fullName: String get() = listOfNotNull(title, variant).joinToString(" ")

@Composable
private fun VersionItem(row: VersionRow, asking: Boolean, onAsk: () -> Unit, onKeep: () -> Unit, onDelete: () -> Unit, motion: Boolean) {
    val image = row.version.image
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier.fillMaxWidth()
            // The row's height springs when a question narrows its name into another line.
            .then(if (motion) Modifier.animateHeight() else Modifier)
            .clip(styledCorner(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .heightIn(min = 56.dp).padding(start = 14.dp, top = 8.dp, end = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            val small = MaterialTheme.typography.bodySmall
            Text(
                buildAnnotatedString {
                    append(image.title)
                    image.variant?.let {
                        append(" ")
                        withStyle(SpanStyle(color = muted, fontSize = small.fontSize, fontWeight = FontWeight.Normal)) { append(it) }
                    }
                },
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Usage(row, motion)
            PendingTrack(PendingState.Unpacking(tool = false).takeIf { row.deleting }, queued = false, motion)
        }
        TrailingControls(row, asking, onAsk, onKeep, onDelete, motion)
    }
}

/** Who uses it, "Not used" or "Deleting…". Nothing when that can't be told. */
@Composable
private fun Usage(row: VersionRow, motion: Boolean) {
    val users = row.version.users
    val text = when {
        row.deleting -> "Deleting…"
        users.isNotEmpty() -> "Used by ${users.joinToString()}"
        row.unused -> "Not used"
        else -> null
    }
    val rise = with(LocalDensity.current) { SUBTITLE_RISE.roundToPx() }
    AnimatedContent(text, transitionSpec = { subtitleTransform(motion, rise) }, label = "version usage") {
        if (it == null) return@AnimatedContent
        val unused = it == "Not used"
        // Many names are cut off after two lines: the tooltip has them all.
        Tooltip(it.takeIf { users.isNotEmpty() }) {
            Text(
                it, style = MaterialTheme.typography.bodySmall,
                fontWeight = if (unused) FontWeight.SemiBold else null,
                color = if (unused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The size and the bin, or Keep and Delete. */
@Composable
private fun TrailingControls(row: VersionRow, asking: Boolean, onAsk: () -> Unit, onKeep: () -> Unit, onDelete: () -> Unit, motion: Boolean) {
    val rise = with(LocalDensity.current) { CONTROLS_RISE.roundToPx() }
    AnimatedContent(
        if (asking) Trailing.Asking else Trailing.Size,
        transitionSpec = { controlsTransform(motion, rise) }, contentAlignment = Alignment.CenterEnd, label = "version controls",
    ) { kind ->
        // What is coming or going takes no click: the second one of a double-click on the bin lands on Delete.
        fun settled(action: () -> Unit) = {
            if (transition.currentState == EnterExitState.Visible && transition.targetState == EnterExitState.Visible) action()
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            when (kind) {
                Trailing.Size -> {
                    row.version.size?.let {
                        Text(
                            formatSize(it), Modifier.padding(end = if (row.unused) 0.dp else 6.dp), maxLines = 1,
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (row.unused) {
                        IconAction("Delete ${row.version.image.fullName}", Icons.Filled.Delete, 32.dp, 18.dp, enabled = true, motion, onAsk)
                    }
                }
                Trailing.Asking -> {
                    // Never Delete: Enter there keeps it.
                    val keep = remember { FocusRequester() }
                    LaunchedEffect(Unit) { runCatching { keep.requestFocus() } }
                    val padding = PaddingValues(horizontal = 14.dp)
                    TextButton(settled(onKeep), Modifier.height(32.dp).focusRequester(keep), contentPadding = padding) {
                        Text("Keep", maxLines = 1)
                    }
                    Button(settled(onDelete), Modifier.height(32.dp), colors = dangerColors(), contentPadding = padding) {
                        Text("Delete", maxLines = 1)
                    }
                }
            }
        }
    }
}

/** The total, Close, and deleting all unused ones. The buttons go under the total when they don't fit beside it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Footer(known: Versions, onDelete: () -> Unit, onClose: () -> Unit, motion: Boolean) {
    val unused = known.unused
    val size = formatSize(totalSize(unused))
    val label = when (unused.size) {
        0 -> "Delete unused"
        1 -> "Delete unused, $size"
        else -> "Delete ${unused.size} unused, $size"
    }
    val rise = with(LocalDensity.current) { SUBTITLE_RISE.roundToPx() }
    FlowRow(
        Modifier.fillMaxWidth().padding(start = 24.dp, top = 6.dp, end = 24.dp, bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
    ) {
        AnimatedContent(
            known.total?.let { "${formatSize(it)} in all" },
            Modifier.align(Alignment.CenterVertically).weight(1f).widthIn(min = 90.dp),
            transitionSpec = { subtitleTransform(motion, rise) }, label = "total",
        ) {
            Text(
                it.orEmpty(), maxLines = 1,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        DangerButtons(label, onDelete, onClose, cancel = "Close", enabled = unused.isNotEmpty())
    }
}
