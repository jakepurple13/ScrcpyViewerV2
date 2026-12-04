package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveRow
import com.programmersbox.scrcpyviewer.ui.common.FlipNotingPolicy
import com.programmersbox.scrcpyviewer.ui.common.LayoutFlips
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.glideOnFlip
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.round

/** [text] with every match of [query] (ignoring case) on a [background]; [base] styles the whole text. */
internal fun highlighted(text: String, query: String, background: Color, base: SpanStyle? = null): AnnotatedString =
    buildAnnotatedString {
        if (base != null) pushStyle(base)
        append(text)
        if (base != null) pop()
        if (query.isEmpty()) return@buildAnnotatedString
        var at = text.indexOf(query, ignoreCase = true)
        while (at >= 0) {
            addStyle(SpanStyle(background = background), at, at + query.length)
            at = text.indexOf(query, at + query.length, ignoreCase = true)
        }
    }

/** The background of a search match in a section's rows. */
@Composable
internal fun matchBackground(): Color = MaterialTheme.colorScheme.tertiaryContainer

internal val SectionPadding = 16.dp

/**
 * A section screen's scrolling column: [title] and its [sub] line (with [action] at its end, or under it when the
 * title would get less than 160 dp; see [AdaptiveRow]), then [content], told whether its bars stack their labels at
 * the current width ([barsStacked]). The width is read each frame, so a window drag follows at once.
 */
@Composable
internal fun SectionList(
    title: String,
    sub: String?,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
    state: LazyListState? = null,
    content: LazyListScope.(stacked: Boolean) -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val stacked = barsStacked(maxWidth - SectionPadding * 2)
        LazyColumn(
            Modifier.fillMaxSize(),
            state = state ?: rememberLazyListState(),
            contentPadding = PaddingValues(SectionPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "title") {
                if (action == null) {
                    SectionTitle(title, sub)
                } else {
                    AdaptiveRow(text = { SectionTitle(title, sub) }, control = { action() }, modifier = Modifier.fillMaxWidth())
                }
            }
            content(stacked)
        }
    }
}

/** A section screen's [title], with its [sub] line under it when there is one. */
@Composable
internal fun SectionTitle(title: String, sub: String?, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (sub != null) {
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A heading for one block of a section screen. */
@Composable
internal fun SubHeading(text: String, modifier: Modifier = Modifier) {
    Text(
        text, modifier.padding(top = 12.dp),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** A quiet line for an empty block ("No wake locks in this report"). */
@Composable
internal fun EmptyLine(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** A section screen for a report without its data: [title] and "Not in this report". */
@Composable
internal fun NotInReportScreen(title: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(SectionPadding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(NotInReport, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** [kb] kibibytes of memory: "305 MB", "1.1 GB". */
internal fun formatKb(kb: Long): String = when {
    kb >= 1024L * 1024 -> String.format(Locale.US, "%.1f GB", kb / (1024.0 * 1024))
    kb >= 1024L -> "${round(kb / 1024.0).toLong()} MB"
    else -> "$kb kB"
}

/** [millis] as a short duration: "45 s", "41 min", "4 h 42 m". */
internal fun formatDuration(millis: Long): String {
    val minutes = millis / 60_000
    return when {
        millis < 60_000 -> "${millis / 1000} s"
        minutes < 60 -> "$minutes min"
        else -> "${minutes / 60} h ${minutes % 60} m"
    }
}

/** The time of day of [millis] in this computer's zone: "11:38:02". */
internal fun clockTime(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(ClockFormat)

/** The hour and minute of [millis] in this computer's zone: "07:00". */
internal fun clockMinute(millis: Long): String =
    Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(MinuteFormat)

private val ClockFormat = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)
private val MinuteFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
