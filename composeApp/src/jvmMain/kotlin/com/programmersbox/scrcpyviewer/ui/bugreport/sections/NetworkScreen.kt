package com.programmersbox.scrcpyviewer.ui.bugreport.sections

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import com.programmersbox.scrcpyviewer.bugreport.sections.NetEventKind
import com.programmersbox.scrcpyviewer.bugreport.sections.netEventKind
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.bugreport.sections.NetworkData
import com.programmersbox.scrcpyviewer.ui.theme.goodColor
import com.programmersbox.scrcpyviewer.ui.theme.isDarkScheme

/** How many connectivity events the Network screen shows, newest first. */
const val NetworkEventsShown = 50

/** The newest [NetworkEventsShown] of [data]'s events (the report lists them oldest first), newest first. */
fun recentEvents(data: NetworkData): List<Pair<String, String>> = data.events.takeLast(NetworkEventsShown).asReversed()

/**
 * The report's network: the connection and Private DNS mode, the newest [NetworkEventsShown] connectivity events
 * (newest first), and data used per app as bars. [data] null: "Not in this report".
 */
@Composable
fun NetworkScreen(data: NetworkData?, modifier: Modifier = Modifier) {
    if (data == null) return NotInReportScreen("Network", modifier)
    val grow = rememberBarGrowth()
    val events = remember(data) { recentEvents(data) }
    val most = data.dataUse.maxOfOrNull { it.second }?.takeIf { it > 0 } ?: 1L
    val sub = listOfNotNull(data.current, data.privateDns?.let { "Private DNS $it" }).joinToString(" · ").ifEmpty { null }
    SectionList("Network", sub, modifier) { stacked ->
        item(key = "eventsHeading") {
            SubHeading(if (data.events.size > NetworkEventsShown) "Recent events (newest $NetworkEventsShown)" else "Recent events")
        }
        if (events.isEmpty()) item(key = "noEvents") { EmptyLine("No connectivity events in this report") }
        // A day divider before the first event of each day, in list order; an unparsable time never starts a day.
        var day: String? = null
        val keys = mutableSetOf<String>()
        events.forEachIndexed { i, (time, event) ->
            val md = monthDayOf(time)
            if (md != null && md != day) {
                day = md
                val key = "day:$md".let { if (keys.add(it)) it else "$it:$i" }
                item(key = key) { DayDivider(dayLabel(md), top = i == 0) }
            }
            item(key = "event:$i") { TimelineRow(time, event, first = i == 0, last = i == events.lastIndex) }
        }
        item(key = "useHeading") { SubHeading("Data used") }
        if (data.dataUse.isEmpty()) item(key = "noUse") { EmptyLine("No data use in this report") }
        itemsIndexed(data.dataUse, key = { i, _ -> "use:$i" }) { _, (name, bytes) ->
            LabeledBar(name, formatBytes(bytes), bytes.toFloat() / most, stacked, growth = grow)
        }
    }
}

private val TimeWidth = 62.dp
private val DotColumn = 14.dp
private val DotSize = 10.dp
private val LineWidth = 2.dp
private val RowGap = 8.dp

private val InfoLight = Color(0xFF2F6F9F)
private val InfoDark = Color(0xFF9CCBFF)

/** The dot color for an event of [kind]: green up, the error color down, info blue otherwise. */
@Composable
private fun netEventColor(kind: NetEventKind): Color {
    val scheme = MaterialTheme.colorScheme
    val dark = isDarkScheme(scheme)
    return when (kind) {
        NetEventKind.Up -> goodColor(scheme)
        NetEventKind.Down -> scheme.error
        NetEventKind.Other -> if (dark) InfoDark else InfoLight
    }
}

private val ClockTime = Regex("""\d{1,2}:\d{2}:\d{2}""")

/** The clock part of an event time (`11-30 14:03:59.240` to `14:03:59`), so it fits the time column; other forms stay. */
private fun clockOf(time: String): String = ClockTime.find(time)?.value ?: time

private val MonthDay = Regex("""^(\d{2})-(\d{2})\b""")
private val Months = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")

/** The `MM-dd` an event time starts with, or null when it has no valid date. */
private fun monthDayOf(time: String): String? {
    val m = MonthDay.find(time) ?: return null
    val month = m.groupValues[1].toInt()
    val day = m.groupValues[2].toInt()
    return if (month in 1..12 && day in 1..31) m.value else null
}

/** `11-30` as "Nov 30". */
private fun dayLabel(md: String): String = "${Months[md.substring(0, 2).toInt() - 1]} ${md.substring(3).toInt()}"

/** A day's label in the time column; the timeline line runs through it, except above the very first event. */
@Composable
private fun DayDivider(label: String, top: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val line = scheme.outlineVariant
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Text(
            label, Modifier.width(TimeWidth),
            style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 1,
        )
        Box(
            Modifier.width(DotColumn).fillMaxHeight().drawBehind {
                if (top) return@drawBehind
                val x = size.width / 2
                val reach = (RowGap / 2).toPx()
                drawLine(line, Offset(x, -reach), Offset(x, size.height + reach), strokeWidth = LineWidth.toPx())
            },
        )
    }
}

/**
 * One event: its time, a dot on a vertical line through the row (the line starts at the first dot and ends at the
 * last, and reaches across the gap between rows), and the event text.
 */
@Composable
private fun TimelineRow(time: String, text: String, first: Boolean, last: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val line = scheme.outlineVariant
    val dot = netEventColor(netEventKind(text))
    val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.5.sp, fontFeatureSettings = "tnum")
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Text(
            clockOf(time), Modifier.width(TimeWidth).padding(top = 1.dp),
            style = MaterialTheme.typography.bodySmall.merge(mono),
            color = scheme.onSurfaceVariant,
            maxLines = 1,
        )
        Box(
            Modifier.width(DotColumn).fillMaxHeight().drawBehind {
                val x = size.width / 2
                val reach = (RowGap / 2).toPx()
                val centre = 8.dp.toPx()
                val top = if (first) centre else -reach
                val bottom = if (last) centre else size.height + reach
                drawLine(line, Offset(x, top), Offset(x, bottom), strokeWidth = LineWidth.toPx())
            },
        ) {
            Box(
                Modifier.padding(start = (DotColumn - DotSize) / 2, top = 8.dp - DotSize / 2)
                    .size(DotSize).background(dot, CircleShape),
            )
        }
        Text(text, Modifier.weight(1f).padding(start = 6.dp), style = MaterialTheme.typography.bodySmall)
    }
}
