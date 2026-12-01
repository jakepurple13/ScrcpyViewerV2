package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Article
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashEvent
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashSource
import com.programmersbox.scrcpyviewer.bugreport.sections.CrashType
import com.programmersbox.scrcpyviewer.bugreport.sections.isOwnLine
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.BarItem
import com.programmersbox.scrcpyviewer.ui.common.BarSpacer
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.PriorityBar
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.resizing
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The badge word for a crash's type. */
val CrashType.badge: String
    get() = when (this) {
        CrashType.Crash -> "CRASH"
        CrashType.Anr -> "ANR"
        CrashType.Native -> "NATIVE"
    }

/** The card's open action: the main text for a crash from the log, else the ANR file or tombstone. */
fun openLabel(e: CrashEvent): String = when {
    e.source is CrashSource.MainText -> "Open in raw text"
    e.type == CrashType.Anr -> "Open ANR file"
    e.type == CrashType.Native -> "Open tombstone"
    else -> "Open in raw text"
}

private val TimeFormat = DateTimeFormatter.ofPattern("MMM d, HH:mm:ss", Locale.US)

/** What Copy puts on the clipboard: the card's header line, its message, then the trace. */
fun crashCopyText(e: CrashEvent): String = buildString {
    append(e.type.badge).append(' ').append(e.pkg).append(' ').append(TimeFormat.format(e.at)).append('\n')
    append(e.message)
    for (line in e.trace) append('\n').append(line)
}

/**
 * Crashes & ANRs, newest first: a card per crash (type badge, package, time, one-line message) that expands with
 * height to its stack trace, the app's own frames in the primary color and [search] matches highlighted. A card's
 * actions: Copy, Show in Logcat, and open the crash where it came from ([openLabel]).
 */
@Composable
fun CrashesScreen(
    crashes: List<CrashEvent>,
    search: String,
    onCopy: (CrashEvent) -> Unit,
    onShowInLogcat: () -> Unit,
    onOpen: (CrashEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (crashes.isEmpty()) {
        Box(modifier.fillMaxSize().padding(16.dp)) {
            Text("No crashes, ANRs or native crashes in this report.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    val expanded = remember(crashes) { mutableStateMapOf<Int, Boolean>() }
    val reduce = LocalReduceMotion.current
    BoxWithConstraints(modifier.fillMaxSize()) {
        val dragging = resizing(maxWidth)
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(crashes, key = { i, _ -> i }) { i, e ->
                CrashCard(
                    e, expanded[i] == true, search,
                    onToggle = { expanded[i] = expanded[i] != true },
                    onCopy = { onCopy(e) }, onShowInLogcat = onShowInLogcat, onOpen = { onOpen(e) },
                    modifier = Modifier.animateItem(
                        fadeInSpec = null, fadeOutSpec = null,
                        placementSpec = if (reduce || dragging) null else layoutSpring(),
                    ),
                )
            }
        }
    }
}

private val CardShape = RoundedCornerShape(12.dp)

@Composable
private fun CrashCard(
    e: CrashEvent,
    open: Boolean,
    search: String,
    onToggle: () -> Unit,
    onCopy: () -> Unit,
    onShowInLogcat: () -> Unit,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val reduce = LocalReduceMotion.current
    val turn by animateFloatAsState(if (open) 180f else 0f, if (reduce) snap() else tween(200), label = "crashChevron")
    val match = matchBackground()
    Surface(modifier.fillMaxWidth(), shape = CardShape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column {
            Column(
                Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AdaptiveRow(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TypeBadge(e.type)
                            Text(
                                highlighted(e.pkg, search, match), style = MaterialTheme.typography.titleSmall,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    control = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(TimeFormat.format(e.at), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Icon(Icons.Outlined.ExpandMore, contentDescription = null, Modifier.size(20.dp).graphicsLayer { rotationZ = turn })
                        }
                    },
                    textMin = 140.dp,
                    gap = 8.dp,
                )
                Text(
                    highlighted(e.message, search, match), style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            AnimatedVisibility(
                open,
                enter = if (reduce) fadeIn(tween(120)) else expandVertically(layoutSpring()) + fadeIn(tween(150)),
                exit = if (reduce) fadeOut(tween(120)) else shrinkVertically(layoutSpring()) + fadeOut(tween(120)),
            ) {
                Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp)) {
                    Trace(e, search)
                    PriorityBar(
                        listOf(
                            BarSpacer,
                            BarItem("copy", priority = 2, menuLabel = "Copy", onMenuClick = onCopy) {
                                Action("Copy", Icons.Outlined.ContentCopy, onCopy)
                            },
                            BarItem("logcat", priority = 1, menuLabel = "Show in Logcat", onMenuClick = onShowInLogcat) {
                                Action("Show in Logcat", Icons.AutoMirrored.Outlined.Article, onShowInLogcat)
                            },
                            BarItem("open", priority = 0, menuLabel = openLabel(e), onMenuClick = onOpen) {
                                Action(openLabel(e), Icons.Outlined.Description, onOpen)
                            },
                        ),
                        Modifier.fillMaxWidth().padding(top = 4.dp),
                        gap = 4.dp,
                    )
                }
            }
        }
    }
}

/** The stack trace, wrapped, monospace: frames of the app's own package in primary, search matches highlighted. */
@Composable
private fun Trace(e: CrashEvent, search: String) {
    val own = SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
    val match = matchBackground()
    val text = remember(e, search, own, match) {
        buildAnnotatedString {
            e.trace.forEachIndexed { i, line ->
                if (i > 0) append('\n')
                append(highlighted(line, search, match, base = own.takeIf { isOwnLine(line, e.pkg) }))
            }
        }
    }
    SelectionContainer {
        Text(
            text,
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
private fun TypeBadge(type: CrashType) {
    val scheme = MaterialTheme.colorScheme
    val (bg, fg) = when (type) {
        CrashType.Crash -> scheme.errorContainer to scheme.onErrorContainer
        CrashType.Anr -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        CrashType.Native -> scheme.secondaryContainer to scheme.onSecondaryContainer
    }
    Surface(color = bg, contentColor = fg, shape = RoundedCornerShape(4.dp)) {
        Text(
            type.badge, Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun Action(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 10.dp)) {
        Icon(icon, contentDescription = null, Modifier.size(16.dp))
        Text(label, Modifier.padding(start = 6.dp), maxLines = 1)
    }
}
