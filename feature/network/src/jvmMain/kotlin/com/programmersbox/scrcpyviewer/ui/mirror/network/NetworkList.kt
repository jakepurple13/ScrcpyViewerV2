package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.capture.Kind
import com.programmersbox.scrcpyviewer.capture.dnsRcodeName
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.flipGliding
import com.programmersbox.scrcpyviewer.ui.common.layoutDp
import com.programmersbox.scrcpyviewer.ui.common.layoutFraction
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.resizing
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import com.programmersbox.scrcpyviewer.ui.common.rememberSelectionHighlight
import com.programmersbox.scrcpyviewer.ui.common.selectionHighlight
import com.programmersbox.scrcpyviewer.ui.common.selectionHighlightTarget
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import java.net.URI
import java.time.LocalDate

internal val NetMono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp)

/** Which optional list columns a panel [netColumns] wide shows: Method, Path and Status always. */
data class NetColumns(val size: Boolean, val time: Boolean)

/** Time from 640 dp of panel, Size from 460 dp (the mockup's breakpoints). */
fun netColumns(width: Dp): NetColumns = NetColumns(size = width >= 460.dp, time = width >= 640.dp)

/** Under this panel width the kind chips become one menu button. */
internal val FILTER_CHIPS_FROM = 640.dp

/** Under this panel width the HTTPS chip leaves the bar and the Watching button says Live. */
internal val COMPACT_BAR_UNDER = 460.dp

/** All apps mode's App column for a panel [width] wide: 150 dp from 640, 110 from 460, else the dot alone. */
internal fun appColumnWidth(width: Dp): Dp = when {
    width >= 640.dp -> 150.dp
    width >= COMPACT_BAR_UNDER -> 110.dp
    else -> 28.dp
}

/** The App column names the app from [COMPACT_BAR_UNDER]; narrower it shows the dot alone. */
internal fun appColumnLabels(width: Dp): Boolean = width >= COMPACT_BAR_UNDER

/** The PATH column never gets narrower than this while a column is left to drop. */
internal val PATH_MIN = 120.dp

/** The list's columns as laid out: the optional ones, the compact method badge, the App column's width and labels. */
internal data class ListLayout(val columns: NetColumns, val compact: Boolean, val appColumn: Dp, val appLabels: Boolean)

/**
 * The list's columns in a panel [panel] wide whose list pane is [list] wide (narrower beside a request's detail).
 * The panel's breakpoints pick them first; then, while PATH would get less than [PATH_MIN], Time goes, then Size, then
 * the App column narrows (150 to 110 dp, then the dot alone), then the method badge gets compact.
 */
internal fun listLayout(panel: Dp, list: Dp, allApps: Boolean): ListLayout {
    var columns = netColumns(panel)
    var compact = panel < COMPACT_BAR_UNDER
    var app = appColumnWidth(panel)
    var labels = appColumnLabels(panel)
    fun path(): Dp {
        val cells = listOfNotNull(
            if (compact) METHOD_COL_COMPACT else METHOD_COL, STATUS_COL,
            SIZE_COL.takeIf { columns.size }, TIME_COL.takeIf { columns.time },
        )
        val appSlot = if (allApps) app + 8.dp else 0.dp
        return list - 24.dp - appSlot - cells.fold(0.dp) { a, b -> a + b } - 8.dp * cells.size
    }
    if (path() < PATH_MIN && columns.time) columns = columns.copy(time = false)
    if (path() < PATH_MIN && columns.size) columns = columns.copy(size = false)
    if (allApps && path() < PATH_MIN && app > 110.dp) app = 110.dp
    if (allApps && path() < PATH_MIN && labels) {
        app = appColumnWidth(0.dp)
        labels = false
    }
    if (path() < PATH_MIN) compact = true
    return ListLayout(columns, compact, app, labels)
}

private val STATUS = mapOf(
    100 to "Continue", 101 to "Switching Protocols", 200 to "OK", 201 to "Created", 202 to "Accepted", 204 to "No Content",
    206 to "Partial Content", 301 to "Moved Permanently", 302 to "Found", 303 to "See Other", 304 to "Not Modified",
    307 to "Temporary Redirect", 308 to "Permanent Redirect", 400 to "Bad Request", 401 to "Unauthorized", 403 to "Forbidden",
    404 to "Not Found", 405 to "Method Not Allowed", 408 to "Request Timeout", 409 to "Conflict", 410 to "Gone",
    413 to "Payload Too Large", 415 to "Unsupported Media Type", 422 to "Unprocessable Entity", 429 to "Too Many Requests",
    500 to "Internal Server Error", 501 to "Not Implemented", 502 to "Bad Gateway", 503 to "Service Unavailable",
    504 to "Gateway Timeout",
)

/** "200 OK"; a code without a common reason phrase stays a bare number. */
fun statusLine(code: Int): String = STATUS[code]?.let { "$code $it" } ?: code.toString()

/** 612 B, 4.2 KB, 1.1 MB. */
fun sizeText(bytes: Long): String = when {
    bytes >= 1L shl 20 -> "%.1f MB".format(bytes / 1_048_576.0)
    bytes >= 1024 -> "%.1f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

/** "Notes-2026-11-30.har": the watched app's label (made safe for a file name) and the day. */
fun harFileName(app: DeviceApp?, day: LocalDate): String {
    val label = app?.label?.replace(Regex("""[^\p{L}\p{N} ._-]"""), "_")?.trim()?.ifEmpty { null } ?: "capture"
    return "$label-$day.har"
}

/** The method badge's text: TLS for an encrypted tunnel, WS for a websocket. */
internal fun methodLabel(e: Exchange): String = when (e.kind) {
    Kind.Encrypted -> "TLS"
    Kind.WebSocket -> "WS"
    Kind.Tcp -> "TCP"
    Kind.Mqtt -> "MQTT"
    Kind.Udp -> "UDP"
    Kind.Dns -> "DNS"
    Kind.Http -> e.method.uppercase()
}

/**
 * The row's first line: the path and query; the host of an encrypted tunnel; the query name of a DNS lookup;
 * host:port of a raw flow (the name the app asked for when known); host:port and the last topic published of an
 * MQTT connection.
 */
internal fun pathOf(e: Exchange): String {
    when (e.kind) {
        Kind.Encrypted -> return e.host
        Kind.Dns -> return e.dns?.question?.name ?: e.host
        Kind.Tcp, Kind.Udp -> return authorityOf(e)
        Kind.Mqtt -> return authorityOf(e) + (e.mqttTopic?.let { " · $it" } ?: "")
        Kind.Http, Kind.WebSocket -> Unit
    }
    return try {
        val u = URI(e.url)
        (u.rawPath.orEmpty().ifEmpty { "/" }) + (u.rawQuery?.let { "?$it" } ?: "")
    } catch (_: Exception) {
        e.url
    }
}

/** "host:port" of a flow's address (`tcp://plc.local:502`), or the address without its scheme. */
private fun authorityOf(e: Exchange): String = try {
    URI(e.url).rawAuthority ?: e.url.substringAfter("://")
} catch (_: Exception) {
    e.url.substringAfter("://")
}

/** The row's second line. */
internal fun hostLine(e: Exchange): String = if (e.kind == Kind.Encrypted) "Encrypted · host only" else e.host

/** No response and not over yet: the row shows a spinner. */
internal fun Exchange.pending(): Boolean = status == null && error == null && timing.totalMs == null && kind != Kind.Encrypted

/**
 * The Status cell: the HTTP status; "OK" for a DNS answer of NOERROR, else its code's name; "ERR" for a failure; "—"
 * for an encrypted tunnel or a raw or MQTT flow that closed cleanly.
 */
internal fun statusCellText(e: Exchange): String {
    val rcode = e.dns?.rcode
    return when {
        e.status != null -> e.status.toString()
        e.kind == Kind.Dns && rcode != null -> if (rcode == 0) "OK" else dnsRcodeName(rcode)
        e.error != null -> "ERR"
        e.kind == Kind.Http || e.kind == Kind.WebSocket -> "ERR"
        else -> "—"
    }
}

/** The Size cell: messages for a websocket, else the bytes the app got. */
internal fun sizeCell(e: Exchange): String = when (e.kind) {
    Kind.WebSocket -> if (e.wsMessages.size == 1) "1 msg" else "${e.wsMessages.size} msgs"
    else -> sizeText(e.bytesDown)
}

/** The palette the mockup adds to Material: method badges and status colors, light and dark. */
internal class NetPalette(val dark: Boolean) {
    val ok = if (dark) Color(0xFF7FD99A) else Color(0xFF1C7A3A)
    val redirect = if (dark) Color(0xFF8CC4FF) else Color(0xFF0B5CAD)
    val ws = if (dark) Color(0xFFC4B0FF) else Color(0xFF6A4BB0)
    val mqtt = if (dark) Color(0xFFFFB36B) else Color(0xFF9A4A00)
    val warnContainer = if (dark) Color(0xFF5C3F00) else Color(0xFFFFDDB0)
    val onWarnContainer = if (dark) Color(0xFFFFDDB0) else Color(0xFF2B1700)
    val key = if (dark) Color(0xFFD7A6F0) else Color(0xFF7A2E9C)
    val string = if (dark) Color(0xFFF0C07A) else Color(0xFF9A5B00)
    val number = redirect
}

@Composable
internal fun netPalette(): NetPalette {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    return remember(dark) { NetPalette(dark) }
}

/** The method badge: GET tertiary, writes amber, DELETE error, WS purple, TLS muted. */
@Composable
internal fun MethodBadge(e: Exchange, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val p = netPalette()
    val label = methodLabel(e)
    val (bg, fg) = when {
        e.kind == Kind.Encrypted -> colors.surfaceContainerHighest to colors.onSurfaceVariant
        e.kind == Kind.WebSocket -> p.ws.copy(alpha = 0.22f) to p.ws
        e.kind == Kind.Mqtt -> p.mqtt.copy(alpha = 0.22f) to p.mqtt
        e.kind == Kind.Dns -> colors.secondaryContainer to colors.onSecondaryContainer
        e.kind == Kind.Tcp || e.kind == Kind.Udp -> colors.surfaceContainerHighest to colors.onSurfaceVariant
        label == "GET" -> colors.tertiaryContainer to colors.onTertiaryContainer
        label == "POST" || label == "PUT" || label == "PATCH" -> p.warnContainer to p.onWarnContainer
        label == "DELETE" -> colors.errorContainer to colors.onErrorContainer
        else -> colors.surfaceContainerHighest to colors.onSurface
    }
    Text(
        label, modifier.background(bg, RoundedCornerShape(5.dp)).padding(horizontal = 4.dp, vertical = 2.dp),
        style = NetMono.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold), color = fg, maxLines = 1,
        textAlign = TextAlign.Center, softWrap = false,
    )
}

/** The status color: 2xx green, 3xx blue, 4xx and 5xx (and failures) error, 101 purple, pending muted. */
@Composable
internal fun statusColor(e: Exchange): Color {
    val p = netPalette()
    val colors = MaterialTheme.colorScheme
    val s = e.status
    val rcode = e.dns?.rcode
    return when {
        e.kind == Kind.Dns && rcode != null -> if (rcode == 0) p.ok else colors.error
        e.error != null && s == null -> colors.error
        s == null -> colors.onSurfaceVariant
        s == 101 -> p.ws
        s >= 400 -> colors.error
        s >= 300 -> p.redirect
        else -> p.ok
    }
}

private val METHOD_COL = 58.dp
private val METHOD_COL_COMPACT = 52.dp
private val STATUS_COL = 50.dp
private val SIZE_COL = 62.dp
private val TIME_COL = 56.dp

/** How long a new row's accent takes to fade, and its slide in. */
private const val ACCENT_FADE_MILLIS = 2_200
private const val ROW_IN_MILLIS = 450

/** A row a filter brings back fades in this long; one it hides fades out this long. */
private const val FILTER_FADE_IN_MILLIS = 150
private const val FILTER_FADE_OUT_MILLIS = 120

/**
 * The request list, newest first: a header, then one row per exchange (in All apps mode its app first, then the
 * method badge, path and host, status, and the Size and Time columns where [columns] has room). A row that arrives
 * after the list first showed slides in with a fading accent on its start edge; pending rows spin. [unattributed]
 * adds a muted note under the list. The App column ([appColumn] wide, labels when [appLabels]) glides open and shut
 * with [allApps] ([layoutSpring]; without [motion] it snaps) and follows a window drag at once.
 */
@Composable
internal fun NetworkList(
    rows: List<Exchange>,
    /** Every row of the app ([rows] before the filter): a row is new when its id first shows up here. */
    all: List<Exchange>,
    appLabel: String?,
    selected: Long?,
    columns: NetColumns,
    compact: Boolean,
    unattributed: Int,
    motion: Boolean,
    onPick: (Exchange) -> Unit,
    modifier: Modifier = Modifier,
    /** The view's filter and search: when it changes, the rows that stay glide to their new places. */
    filterKey: Any? = null,
    allApps: Boolean = false,
    appColumn: Dp = 0.dp,
    appLabels: Boolean = true,
    /** The app the App column names for a row. */
    appOf: (Exchange) -> AppSeen? = { null },
    /** Rows that retry a failed request under a lossy condition ([retriedIds]). */
    retried: Set<Long> = emptySet(),
) {
    val colors = MaterialTheme.colorScheme
    // Ids seen before, per app; an id that first shows up after the list first composed is fresh and animates in.
    // Filtering only hides and shows rows, so it never counts as new. Plain holders: read during composition only.
    // A row a filter change brings in (All apps' app filter narrows the rows themselves) is not new either.
    val listKey = if (allApps) ALL_APPS_KEY else appLabel
    val seen = remember(listKey) { HashSet<Long>() }
    val initial = remember(listKey) { booleanArrayOf(true) }
    val lastFilter = remember(listKey) { arrayOf(filterKey) }
    val fresh = remember(all, listKey, filterKey) {
        val quiet = initial[0] || lastFilter[0] != filterKey
        val out = HashSet<Long>()
        for (e in all) if (seen.add(e.id) && !quiet) out += e.id
        out
    }
    SideEffect {
        initial[0] = false
        lastFilter[0] = filterKey
    }
    val appShown by layoutFraction(allApps, glide = motion)
    // The column's width steps (150, 110, 28 dp) glide when the list pane changes shape (a request opens beside it),
    // but follow a window drag in the same frame.
    val resizingWindow = resizing(with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() })
    val appStep by layoutDp(appColumn, glide = motion && !resizingWindow)
    val app = AppColumn((appStep * appShown).coerceAtLeast(0.dp), appColumn, appLabels, appOf)
    Column(modifier.fillMaxSize().background(colors.surfaceContainerLow)) {
        if (rows.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                EmptyList(all.isNotEmpty(), appLabel, allApps)
            }
        } else {
            ListHeader(columns, compact, app)
            RowsList(rows, fresh, selected, columns, compact, app, motion, filterKey, onPick, Modifier.weight(1f), retried)
        }
        if (unattributed > 0) {
            HorizontalDivider(color = colors.outlineVariant)
            Text(
                if (unattributed == 1) "1 connection from other apps refused" else "%,d connections from other apps refused".format(unattributed),
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
                style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** [ALL_APPS_KEY] keys the list's new-row memory in All apps mode, which shows no one app. */
private const val ALL_APPS_KEY = "\u0000all-apps"

/** The App column as laid out: [width] now (gliding), [full] at rest, the label when [labels], each row's app. */
private class AppColumn(val width: Dp, val full: Dp, val labels: Boolean, val appOf: (Exchange) -> AppSeen?) {
    val shown get() = width > 0.dp
}

@Composable
private fun EmptyList(filtered: Boolean, appLabel: String?, allApps: Boolean) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.padding(horizontal = 20.dp, vertical = 40.dp).widthIn(max = 360.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val (title, body) = when {
            filtered && allApps -> "No traffic matches" to "Change the app filter, kinds or search."
            filtered -> "No requests match" to "Change the filter or search."
            allApps -> "Waiting for traffic" to "Use any app on the phone and its traffic shows here."
            appLabel == null -> "Pick an app to watch" to "Choose an app above and its requests show here."
            else -> "Waiting for traffic" to "Use $appLabel on the phone and its requests show here."
        }
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Text(body, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@Composable
private fun ListHeader(columns: NetColumns, compact: Boolean, app: AppColumn) {
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp)
    Row(Modifier.fillMaxWidth().background(colors.surfaceContainerHigh).padding(horizontal = 12.dp, vertical = 6.dp)) {
        if (app.shown) {
            AppSlot(app) {
                if (app.labels) Text("APP", style = style, color = colors.onSurfaceVariant, maxLines = 1)
            }
        }
        HeaderCells(columns, compact, style)
    }
}

@Composable
private fun RowScope.HeaderCells(columns: NetColumns, compact: Boolean, style: TextStyle) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("METHOD", Modifier.width(if (compact) METHOD_COL_COMPACT else METHOD_COL), style = style, color = colors.onSurfaceVariant, maxLines = 1)
        Text("PATH", Modifier.weight(1f), style = style, color = colors.onSurfaceVariant, maxLines = 1)
        Text("STATUS", Modifier.width(STATUS_COL), style = style, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Clip, softWrap = false)
        if (columns.size) Text("SIZE", Modifier.width(SIZE_COL), style = style, color = colors.onSurfaceVariant, textAlign = TextAlign.End, maxLines = 1)
        if (columns.time) Text("TIME", Modifier.width(TIME_COL), style = style, color = colors.onSurfaceVariant, textAlign = TextAlign.End, maxLines = 1)
    }
}

/**
 * The rows, newest first. Keyed by exchange id, so a flush only adds or recomposes the rows that changed. While the
 * list sits at the top, new rows push in above and the list stays at the top.
 *
 * When [filterKey] changes, rows that stop matching fade out, rows that start matching fade in, and the rows that stay
 * glide to their places ([layoutSpring]) until the glide settles. New traffic keeps its own slide in ([RequestRow]),
 * and never glides the others. Without [motion], or while a window drag resizes the list, rows snap.
 */
@Composable
private fun RowsList(
    rows: List<Exchange>,
    fresh: Set<Long>,
    selected: Long?,
    columns: NetColumns,
    compact: Boolean,
    app: AppColumn,
    motion: Boolean,
    filterKey: Any?,
    onPick: (Exchange) -> Unit,
    modifier: Modifier,
    retried: Set<Long> = emptySet(),
) {
    val filtering = flipGliding(filterKey ?: Unit)
    val resizing = resizing(with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() })
    val colors = MaterialTheme.colorScheme
    // A view of the list reversed: O(1), no copy per flush.
    val newestFirst = remember(rows) { rows.asReversed() }
    val state = rememberLazyListState()
    val top = newestFirst.firstOrNull()?.id
    val atTop = state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0
    val lastTop = remember { arrayOf<Long?>(null) }
    if (top != lastTop[0]) {
        if (atTop && lastTop[0] != null) state.requestScrollToItem(0)
        lastTop[0] = top
    }
    val highlight = rememberSelectionHighlight()
    LazyColumn(modifier.fillMaxWidth().selectionHighlight(highlight, colors.secondaryContainer, RoundedCornerShape(0.dp)), state = state) {
        items(newestFirst, key = { it.id }) { e ->
            val isFresh = e.id in fresh
            val glide = Modifier.animateItem(
                // A fresh row has its own slide in; one a filter brings back fades in.
                fadeInSpec = if (motion && !isFresh) tween(FILTER_FADE_IN_MILLIS) else null,
                placementSpec = if (motion && filtering && !resizing) layoutSpring() else null,
                fadeOutSpec = if (motion) tween(FILTER_FADE_OUT_MILLIS) else null,
            )
            // The row and its divider fade and glide as one.
            Column(glide) {
                RequestRow(
                    e, e.id == selected, columns, compact, app, animate = motion && isFresh,
                    Modifier.selectionHighlightTarget(highlight, e.id == selected), onPick,
                    retried = e.id in retried,
                )
            }
        }
    }
}

@Composable
private fun RequestRow(
    e: Exchange,
    selected: Boolean,
    columns: NetColumns,
    compact: Boolean,
    app: AppColumn,
    animate: Boolean,
    modifier: Modifier,
    onPick: (Exchange) -> Unit,
    retried: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    // 0 → 1: the slide in (first 450 ms) and the accent's fade (all of it).
    // Decided once, when the row first composes: the next flush no longer lists it as fresh, and must not cut it short.
    val enter = remember(e.id) { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(e.id) { if (enter.value < 1f) enter.animateTo(1f, tween(ACCENT_FADE_MILLIS, easing = LinearEasing)) }
    val rise = with(androidx.compose.ui.platform.LocalDensity.current) { 8.dp.toPx() }
    val accent = colors.primary
    val wash = colors.primaryContainer
    val onSelected = colors.onSecondaryContainer
    Row(
        modifier.fillMaxWidth()
            .graphicsLayer {
                val slide = EmphasizedDecelerate.transform((enter.value * ACCENT_FADE_MILLIS / ROW_IN_MILLIS).coerceAtMost(1f))
                alpha = slide
                translationY = -rise * (1f - slide)
            }
            .drawBehind {
                val t = enter.value
                if (t < 1f) {
                    val slide = (t * ACCENT_FADE_MILLIS / ROW_IN_MILLIS).coerceAtMost(1f)
                    if (slide < 1f) drawRect(wash.copy(alpha = 1f - slide))
                    drawRect(accent.copy(alpha = 1f - t), size = Size(3.dp.toPx(), size.height))
                }
            }
            .clickable(role = Role.Button) { onPick(e) }
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (app.shown) AppSlot(app) { AppCellContent(app.appOf(e), app.labels, selected, onSelected) }
        RowCells(e, selected, columns, compact, onSelected, retried)
    }
    HorizontalDivider(color = colors.surfaceContainerHigh)
}

/**
 * The App column's slot: [AppColumn.width] wide with the gap after it, its content laid out at the resting width and
 * clipped, so it uncovers as the column glides open instead of reflowing.
 */
@Composable
private fun AppSlot(app: AppColumn, content: @Composable () -> Unit) {
    Box(Modifier.width(app.width + APP_GAP * (app.width / app.full).coerceIn(0f, 1f)).clipToBounds()) {
        Box(Modifier.wrapContentWidth(Alignment.Start, unbounded = true).requiredWidth(app.full)) { content() }
    }
}

private val APP_GAP = 8.dp

/** The app's dot and label (italic for traffic of no known app); the dot alone, named for screen readers, without [labels]. */
@Composable
private fun AppCellContent(a: AppSeen?, labels: Boolean, selected: Boolean, onSelected: Color) {
    val colors = MaterialTheme.colorScheme
    if (a == null) return
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        AppDot(a.pkg, a.label, modifier = if (labels) Modifier else Modifier.semantics { contentDescription = a.label })
        if (labels) {
            Text(
                a.label, style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.5.sp),
                color = if (selected) onSelected else colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                fontStyle = if (isUnknownApp(a.pkg)) FontStyle.Italic else FontStyle.Normal,
            )
        }
    }
}

@Composable
private fun RowScope.RowCells(e: Exchange, selected: Boolean, columns: NetColumns, compact: Boolean, onSelected: Color, retried: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.width(if (compact) METHOD_COL_COMPACT else METHOD_COL)) { MethodBadge(e, Modifier.fillMaxWidth()) }
        PathCell(e, selected, onSelected, retried)
        StatusCell(e, selected, onSelected)
        val muted = if (selected) onSelected.copy(alpha = 0.8f) else colors.onSurfaceVariant
        if (columns.size) Text(sizeCell(e), Modifier.width(SIZE_COL), style = MaterialTheme.typography.labelSmall, color = muted, textAlign = TextAlign.End, maxLines = 1)
        if (columns.time) {
            Column(Modifier.width(TIME_COL), horizontalAlignment = Alignment.End) {
                Text(
                    e.timing.totalMs?.let { "$it ms" } ?: "", style = MaterialTheme.typography.labelSmall,
                    color = muted, textAlign = TextAlign.End, maxLines = 1,
                )
                // The part a network condition added, in amber under the total.
                e.timing.addedMs?.let { added ->
                    Text(
                        "+$added", style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                        color = if (selected) onSelected else netPalette().string, textAlign = TextAlign.End, maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun RowScope.PathCell(e: Exchange, selected: Boolean, onSelected: Color, retried: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (e.kind == Kind.Encrypted) {
                Icon(Icons.Filled.Lock, contentDescription = null, Modifier.padding(end = 4.dp).size(13.dp), tint = colors.onSurfaceVariant)
            }
            Text(pathOf(e), style = NetMono, color = if (selected) onSelected else colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            if (retried) "${hostLine(e)} · Retried" else hostLine(e), style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
            color = if (selected) onSelected.copy(alpha = 0.8f) else colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun StatusCell(e: Exchange, selected: Boolean, onSelected: Color) {
    Box(Modifier.width(STATUS_COL), contentAlignment = Alignment.CenterStart) {
        when {
            e.pending() -> CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
            else -> Text(
                statusCellText(e),
                style = NetMono.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                color = if (selected) onSelected else statusColor(e), maxLines = 1, softWrap = false,
            )
        }
    }
}
