package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.capture.BodyTap
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.capture.Kind
import com.programmersbox.scrcpyviewer.capture.WsMessage
import com.programmersbox.scrcpyviewer.capture.curlBash
import com.programmersbox.scrcpyviewer.capture.curlCmd
import com.programmersbox.scrcpyviewer.capture.responseText
import com.programmersbox.scrcpyviewer.ui.common.BackArrowRow
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.theme.FilledTonalButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.URI
import java.net.URLDecoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault())
private val WS_CLOCK = DateTimeFormatter.ofPattern("mm:ss.SSS").withZone(ZoneId.systemDefault())

/** What the copy actions put on the clipboard; the panel's toast says it. */
internal class DetailActions(
    val copy: (text: String, done: String) -> Unit,
    val saveHar: () -> Unit,
)

/**
 * One exchange's detail: the URL and status over its tabs ([tabsFor]), the selected one underlined (the underline
 * glides between tabs). [onBack] is set while the detail is pushed over the list; [onClose] deselects.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NetworkDetail(
    e: Exchange,
    tab: DetailTab,
    onTab: (DetailTab) -> Unit,
    bodyDropped: Boolean,
    motion: Boolean,
    onBack: (() -> Unit)?,
    onClose: () -> Unit,
    actions: DetailActions,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier.fillMaxSize().background(colors.surfaceContainerLowest)) {
        BackArrowRow(onBack) { rowModifier ->
            Row(rowModifier.padding(start = 10.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.Top) {
                MethodBadge(e, Modifier.padding(top = 3.dp))
                Spacer(Modifier.width(8.dp))
                SelectionContainer(Modifier.weight(1f).padding(top = 2.dp)) {
                    Text(
                        if (e.kind == Kind.Encrypted) e.host else e.url, style = NetMono.copy(lineHeight = 17.sp),
                        maxLines = 3, overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onClose, Modifier.size(28.dp)) {
                    Icon(Icons.Filled.Close, contentDescription = "Close details", Modifier.size(16.dp))
                }
            }
        }
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(statusHeadline(e), style = NetMono.copy(fontWeight = FontWeight.Medium), color = statusColor(e), maxLines = 1)
            Text(metaLine(e), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, maxLines = 1)
            Spacer(Modifier.weight(1f))
            if (e.kind != Kind.Encrypted) CopyActions(e, actions)
        }
        DetailTabs(tabsFor(e), tab, e, onTab, motion)
        HorizontalDivider(color = colors.outlineVariant)
        AnimatedContent(
            tab,
            Modifier.weight(1f).fillMaxWidth(),
            transitionSpec = {
                if (motion) {
                    (fadeIn(tween(220, delayMillis = 40)) + slideInVertically(tween(300, easing = EmphasizedDecelerate)) { it / 40 })
                        .togetherWith(fadeOut(tween(100))).using(SizeTransform(clip = false))
                } else {
                    EnterTransition.None togetherWith ExitTransition.None
                }
            },
            contentAlignment = Alignment.TopStart,
        ) { t ->
            when (t) {
                DetailTab.Headers -> Scrolling { HeadersView(e, motion) }
                DetailTab.Payload -> PayloadView(e, bodyDropped, motion)
                DetailTab.Preview -> PreviewView(e, bodyDropped, motion)
                DetailTab.Response -> ResponseView(e, bodyDropped, motion)
                DetailTab.Timing -> Scrolling { TimingView(e, motion) }
                DetailTab.Messages -> MessagesView(e.wsMessages, motion)
                DetailTab.Overview -> Scrolling { OverviewView(e, motion) }
            }
        }
    }
}

/** "200 OK", "Pending", "Encrypted", or the failure. */
internal fun statusHeadline(e: Exchange): String = when {
    e.status != null -> statusLine(e.status)
    e.kind == Kind.Encrypted -> "Encrypted"
    e.error != null -> "Failed"
    else -> "Pending"
}

/** "· 4.2 KB · 182 ms · 09:41:02.114". */
private fun metaLine(e: Exchange): String = buildString {
    append("· ").append(sizeCell(e))
    e.timing.totalMs?.let { append(" · ").append(it).append(" ms") }
    append(" · ").append(CLOCK.format(Instant.ofEpochMilli(e.startedAt)))
}

@Composable
private fun Scrolling(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 16.dp)) {
        content()
    }
}

/** "Copy as cURL" (the icon turns into a check for a moment) and the menu of the other copies. */
@Composable
private fun CopyActions(e: Exchange, actions: DetailActions) {
    var copied by remember { mutableStateOf(0) }
    LaunchedEffect(copied) {
        if (copied == 0) return@LaunchedEffect
        delay(1_500)
        copied = 0
    }
    var menu by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        FilledTonalButton(
            onClick = {
                actions.copy(curlBash(e), "Copied as cURL")
                copied++
            },
            contentPadding = PaddingValues(horizontal = 12.dp),
            modifier = Modifier.height(32.dp),
        ) {
            AnimatedContent(copied > 0, transitionSpec = {
                (scaleIn(tween(300, easing = EmphasizedDecelerate), initialScale = 0.3f) + fadeIn(tween(300)))
                    .togetherWith(scaleOut(tween(300), targetScale = 0.3f) + fadeOut(tween(300)))
            }) { done ->
                Icon(if (done) Icons.Filled.Check else Icons.Filled.ContentCopy, contentDescription = null, Modifier.size(16.dp))
            }
            Spacer(Modifier.width(6.dp))
            Text("Copy as cURL", style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false)
        }
        Box {
            IconButton(onClick = { menu = true }, Modifier.size(28.dp)) {
                Icon(Icons.Filled.ArrowDropDown, contentDescription = "More copy options")
            }
            DropdownMenu(menu, { menu = false }) {
                val response = remember(e) { responseText(e) }
                MenuCopy("Copy as cURL", "bash") { actions.copy(curlBash(e), "Copied as cURL"); menu = false }
                MenuCopy("Copy as cURL (Windows)", "cmd") { actions.copy(curlCmd(e), "Copied as cURL (Windows)"); menu = false }
                MenuCopy("Copy URL", null) { actions.copy(e.url, "Copied URL"); menu = false }
                MenuCopy("Copy response", null, enabled = response != null) { actions.copy(response.orEmpty(), "Copied response"); menu = false }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                DropdownMenuItem(
                    text = { Text("Save all as HAR") },
                    leadingIcon = { Icon(Icons.Filled.Download, null) },
                    onClick = {
                        menu = false
                        actions.saveHar()
                    },
                )
            }
        }
    }
}

@Composable
private fun MenuCopy(label: String, hint: String?, enabled: Boolean = true, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(label) },
        leadingIcon = { Icon(Icons.Filled.ContentCopy, null) },
        trailingIcon = hint?.let { { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
        enabled = enabled,
        onClick = onClick,
    )
}

/** The detail's tab row; the underline glides to the selected tab with [layoutSpring] (snaps without [motion]). */
@Composable
private fun DetailTabs(tabs: List<DetailTab>, selected: DetailTab, e: Exchange, onTab: (DetailTab) -> Unit, motion: Boolean) {
    val colors = MaterialTheme.colorScheme
    val bounds = remember { mutableStateMapOf<DetailTab, Pair<Float, Float>>() }
    val left = remember { Animatable(0f) }
    val width = remember { Animatable(0f) }
    val target = bounds[selected]
    LaunchedEffect(target, motion) {
        val t = target ?: return@LaunchedEffect
        if (!motion || width.value == 0f) {
            left.snapTo(t.first)
            width.snapTo(t.second)
        } else {
            launch { left.animateTo(t.first, layoutSpring()) }
            width.animateTo(t.second, layoutSpring())
        }
    }
    val density = LocalDensity.current
    Box(Modifier.fillMaxWidth().padding(top = 2.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp)) {
            for (t in tabs) {
                val on = t == selected
                val label = if (t == DetailTab.Messages) "Messages ${e.wsMessages.size}" else t.name
                Text(
                    label,
                    Modifier.onPlaced { bounds[t] = it.positionInParent().x to it.size.width.toFloat() }
                        .clickable(role = Role.Tab) { onTab(t) }
                        .padding(horizontal = 9.dp, vertical = 9.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (on) colors.primary else colors.onSurfaceVariant,
                    maxLines = 1, softWrap = false,
                )
            }
        }
        Box(
            Modifier.align(Alignment.BottomStart)
                .graphicsLayer { translationX = left.value + with(density) { 6.dp.toPx() } }
                .size(with(density) { width.value.coerceAtLeast(0f).toDp() }, 3.dp)
                .background(colors.primary, RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)),
        )
    }
}

/** A titled block that folds by its header (the arrow turns; the rows fold away with [layoutSpring]). */
@Composable
private fun Section(title: String, count: Int?, motion: Boolean, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(true) }
    val turn by animateFloatAsState(if (open) 0f else -90f, if (motion) tween(250, easing = EmphasizedDecelerate) else snap())
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
        Row(
            Modifier.clickable(role = Role.Button) { open = !open }.padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.ArrowDropDown, contentDescription = null, Modifier.size(16.dp).graphicsLayer { rotationZ = turn }, tint = colors.onSurfaceVariant)
            Text(
                title.uppercase(), style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp),
                color = colors.onSurfaceVariant,
            )
            if (count != null) Text("  $count", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
        AnimatedVisibility(
            open,
            enter = if (motion) expandVertically(layoutSpring()) + fadeIn(tween(180)) else EnterTransition.None,
            exit = if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(120)) else ExitTransition.None,
        ) {
            Box(Modifier.padding(top = 6.dp)) { content() }
        }
    }
}

@Composable
private fun KeyValues(pairs: List<Pair<String, String>>) {
    val colors = MaterialTheme.colorScheme
    if (pairs.isEmpty()) {
        Text("none", style = NetMono.copy(fontSize = 11.5.sp), color = colors.onSurfaceVariant)
        return
    }
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            for ((k, v) in pairs) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(k, Modifier.weight(0.34f).widthIn(min = 90.dp), style = NetMono.copy(fontSize = 11.5.sp), color = colors.onSurfaceVariant)
                    Text(v, Modifier.weight(0.66f), style = NetMono.copy(fontSize = 11.5.sp))
                }
            }
        }
    }
}

private fun queryPairs(url: String): List<Pair<String, String>> = try {
    URI(url).rawQuery?.split('&')?.filter { it.isNotEmpty() }?.map {
        val k = it.substringBefore('=')
        val v = it.substringAfter('=', "")
        URLDecoder.decode(k, Charsets.UTF_8) to URLDecoder.decode(v, Charsets.UTF_8)
    }.orEmpty()
} catch (_: Exception) {
    emptyList()
}

@Composable
private fun HeadersView(e: Exchange, motion: Boolean) {
    Section("General", null, motion) {
        KeyValues(
            listOf(
                "Request URL" to e.url,
                "Method" to if (e.kind == Kind.WebSocket) "GET (upgrade)" else e.method,
                "Status" to statusHeadline(e),
                "Protocol" to if (e.kind == Kind.WebSocket) "websocket" else "HTTP/1.1",
            ) + listOfNotNull(e.error?.let { "Error" to it }),
        )
    }
    val query = remember(e.url) { queryPairs(e.url) }
    if (query.isNotEmpty()) Section("Query", query.size, motion) { KeyValues(query) }
    Section("Request headers", e.requestHeaders.size, motion) { KeyValues(e.requestHeaders) }
    Section("Response headers", e.responseHeaders.size, motion) { KeyValues(e.responseHeaders) }
}

private fun List<Pair<String, String>>.header(name: String) = firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

@Composable
private fun DroppedNote() = Empty("Body dropped to save memory", "Older requests lose their bodies once the captured bodies pass 256 MB. Headers and timing stay.")

@Composable
private fun Empty(title: String, body: String?) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(vertical = 28.dp, horizontal = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        if (body != null) Text(body, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

/**
 * A body tab's content: [header] (the title line, a note) over the rendered text, in a lazy list, so a 256 KB body lays
 * out only the lines on screen. While a big body is still being worked out ([body] null) a short line says so; the
 * text fades in when it is ready (it snaps without [motion]).
 */
@Composable
private fun BodyList(body: RenderedBody?, motion: Boolean, header: (@Composable () -> Unit)? = null, empty: (@Composable (RenderedBody) -> Unit)? = null) {
    AnimatedContent(
        body,
        Modifier.fillMaxSize(),
        transitionSpec = { if (motion) fadeIn(tween(180)) togetherWith fadeOut(tween(90)) else EnterTransition.None togetherWith ExitTransition.None },
        contentKey = { it != null },
        contentAlignment = Alignment.TopStart,
    ) { b ->
        if (b == null) {
            Scrolling {
                header?.invoke()
                BodyWorking()
            }
            return@AnimatedContent
        }
        val chunks = b.chunks
        if (chunks == null || empty != null && chunks.isEmpty()) {
            Scrolling {
                header?.invoke()
                empty?.invoke(b)
            }
            return@AnimatedContent
        }
        val colors = MaterialTheme.colorScheme
        val fill = colors.surfaceContainerLow
        val outline = colors.outlineVariant
        SelectionContainer {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 16.dp)) {
                if (header != null) item(key = "header", contentType = "header") { header() }
                items(chunks.size, key = { it }, contentType = { "code" }) { i ->
                    val first = i == 0
                    val last = i == chunks.lastIndex
                    Text(
                        chunks[i],
                        Modifier.fillMaxWidth().codeSegment(first, last, fill, outline)
                            .padding(start = 12.dp, end = 12.dp, top = if (first) 10.dp else 0.dp, bottom = if (last) 10.dp else 0.dp),
                        style = NetMono.copy(fontSize = 11.5.sp, lineHeight = 18.sp),
                    )
                }
                if (b.cut) {
                    item(key = "cut", contentType = "cut") {
                        Text(
                            "Showing the first 256 KB. Copy response has all of it.", Modifier.padding(top = 6.dp),
                            style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** A big body is still being decoded and formatted (off the UI thread). */
@Composable
private fun BodyWorking() {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
        Text("Formatting the body…", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
}

/**
 * One piece of a code block: the block's fill and outline, with rounded corners only at its [first] top and [last]
 * bottom, so the pieces read as one box.
 */
private fun Modifier.codeSegment(first: Boolean, last: Boolean, fill: Color, outline: Color) = drawBehind {
    val r = 10.dp.toPx()
    val stroke = 1.dp.toPx()
    val above = if (first) 0f else 2 * r
    val below = if (last) 0f else 2 * r
    clipRect {
        drawRoundRect(fill, Offset(0f, -above), Size(size.width, size.height + above + below), CornerRadius(r))
        drawRoundRect(
            outline, Offset(stroke / 2, stroke / 2 - above), Size(size.width - stroke, size.height + above + below - stroke), CornerRadius(r),
            style = Stroke(stroke),
        )
    }
}

/** The title line over a body: "REQUEST BODY · APPLICATION/JSON · TRUNCATED AT 2 MB". */
@Composable
private fun BodyTitle(title: String, type: String?, note: String?) {
    Text(
        listOfNotNull(title, type?.substringBefore(';'), note).joinToString(" · ").uppercase(),
        Modifier.padding(bottom = 6.dp),
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun PayloadView(e: Exchange, dropped: Boolean, motion: Boolean) {
    if (dropped) return Scrolling { DroppedNote() }
    if (e.requestBody == null) return Scrolling { Empty("No body", null) }
    val body = rememberRenderedBody(e, BodyMode.Payload)
    BodyList(
        body, motion,
        header = { BodyTitle("Request body", body?.type ?: e.requestHeaders.header("Content-Type"), body?.note) },
        empty = { b -> Empty("Binary body", "${sizeText(b.size.toLong())} of ${b.type ?: "unknown type"}.") },
    )
}

@Composable
private fun PreviewView(e: Exchange, dropped: Boolean, motion: Boolean) {
    if (dropped) return Scrolling { DroppedNote() }
    if (e.responseBody == null) {
        return Scrolling {
            Empty("No body", e.status?.let { "${statusLine(it)} returned no content." })
        }
    }
    val body = rememberRenderedBody(e, BodyMode.Preview)
    AnimatedContent(
        body,
        Modifier.fillMaxSize(),
        transitionSpec = { if (motion) fadeIn(tween(180)) togetherWith fadeOut(tween(90)) else EnterTransition.None togetherWith ExitTransition.None },
        contentKey = { it != null },
        contentAlignment = Alignment.TopStart,
    ) { b ->
        when {
            b == null -> Scrolling { BodyWorking() }
            b.imageType -> Scrolling { ImagePreview(b, e) }
            b.root != null -> JsonTree(b.root, motion, Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 10.dp), initialLines = b.treeLines)
            b.chunks != null -> BodyList(b, motion)
            else -> Scrolling { Empty("Binary body", "${sizeText(b.size.toLong())} of ${b.type ?: "unknown type"}.") }
        }
    }
}

@Composable
private fun ImagePreview(b: RenderedBody, e: Exchange) {
    val image = b.image ?: return Empty("Can't show this image", "${sizeText(b.size.toLong())} that didn't decode.")
    Image(image, contentDescription = pathOf(e), Modifier.widthIn(max = 320.dp).heightIn(max = 320.dp).background(Color.Transparent, RoundedCornerShape(10.dp)), contentScale = ContentScale.Fit)
    Text("${image.width} × ${image.height} · ${sizeText(b.size.toLong())}", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ResponseView(e: Exchange, dropped: Boolean, motion: Boolean) {
    if (dropped) return Scrolling { DroppedNote() }
    val tap = e.responseBody ?: return Scrolling { Empty("No body", e.status?.let { "${statusLine(it)} returned no content." }) }
    val body = rememberRenderedBody(e, BodyMode.Response)
    BodyList(
        body, motion,
        empty = { b ->
            Empty(if (b.imageType) "Binary image" else "Binary body", "${sizeText(tap.total)} of ${b.type ?: "unknown type"}. See Preview.")
        },
    )
}

/** One timing bar: its name, where it starts and how long it runs (ms), and its color. */
private class Phase(val name: String, val start: Long, val ms: Long, val color: Color)

@Composable
private fun TimingView(e: Exchange, motion: Boolean) {
    val colors = MaterialTheme.colorScheme
    val p = netPalette()
    val t = e.timing
    val total = t.totalMs
    val warn = com.programmersbox.scrcpyviewer.ui.theme.warnColor()
    val phases = buildList {
        var at = 0L
        fun add(name: String, ms: Long?, color: Color) {
            if (ms == null || ms < 0) return
            add(Phase(name, at, ms, color))
            at += ms
        }
        add("Connect", t.connectMs, colors.outline)
        add("TLS", t.tlsMs, warn)
        if (e.kind == Kind.Encrypted) {
            add("Transfer", total?.let { (it - at).coerceAtLeast(0) }, colors.primary)
        } else {
            add("Waiting (TTFB)", t.ttfbMs?.let { (it - at).coerceAtLeast(0) }, p.ok)
            add("Download", if (total != null && t.ttfbMs != null) (total - t.ttfbMs).coerceAtLeast(0) else null, colors.primary)
        }
    }
    val span = (total ?: phases.sumOf { it.ms }).coerceAtLeast(1)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        phases.forEachIndexed { i, ph ->
            val grow = remember(e.id, ph.name) { Animatable(if (motion) 0f else 1f) }
            LaunchedEffect(e.id, ph.name) {
                if (motion) {
                    delay(i * 70L)
                    grow.animateTo(1f, tween(600, easing = EmphasizedDecelerate))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(ph.name, Modifier.width(110.dp), style = MaterialTheme.typography.bodySmall, maxLines = 1)
                Box(
                    Modifier.weight(1f).height(10.dp).background(colors.surfaceContainerHigh, RoundedCornerShape(5.dp))
                        .drawBehind {
                            val x = size.width * ph.start / span
                            val w = size.width * ph.ms / span * grow.value
                            drawRoundRect(ph.color, androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Size(w.coerceAtLeast(2f), size.height), CornerRadius(size.height / 2))
                        },
                )
                Text("${ph.ms} ms", Modifier.width(60.dp), style = NetMono.copy(fontSize = 11.sp), color = colors.onSurfaceVariant, textAlign = TextAlign.End, maxLines = 1)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Total", Modifier.width(110.dp), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text(total?.let { "$it ms" } ?: "Still open", Modifier.widthIn(min = 60.dp), style = NetMono.copy(fontSize = 11.sp), textAlign = TextAlign.End, maxLines = 1)
        }
        if (phases.isEmpty()) Text("No timing yet.", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
}

/** A websocket's messages, filterable; sent ones tinted, new ones fading in as they arrive. */
@Composable
private fun MessagesView(messages: List<WsMessage>, motion: Boolean) {
    val colors = MaterialTheme.colorScheme
    val p = netPalette()
    var query by remember { mutableStateOf("") }
    val shown = remember(messages, query) {
        if (query.isBlank()) messages else messages.filter { it.text?.contains(query, ignoreCase = true) == true }
    }
    Column(Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, top = 10.dp)) {
        SearchField(query, { query = it }, "Filter messages", Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(shown.size, key = { it }) { i ->
                val m = shown[i]
                Row(
                    Modifier.fillMaxWidth().animateItem(fadeInSpec = if (motion) tween(300) else null, placementSpec = null, fadeOutSpec = null)
                        .background(if (m.outgoing) colors.primaryContainer.copy(alpha = 0.45f) else colors.surfaceContainerLow, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        if (m.outgoing) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                        contentDescription = if (m.outgoing) "Sent" else "Received", Modifier.size(16.dp),
                        tint = if (m.outgoing) colors.primary else p.ws,
                    )
                    Text(
                        m.text ?: "Binary · ${sizeText(m.size)}", Modifier.weight(1f), style = NetMono.copy(fontSize = 11.5.sp),
                        color = if (m.text == null) colors.onSurfaceVariant else colors.onSurface,
                    )
                    Text(WS_CLOCK.format(Instant.ofEpochMilli(m.at)), style = NetMono.copy(fontSize = 10.5.sp), color = colors.onSurfaceVariant, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun OverviewView(e: Exchange, motion: Boolean) {
    val colors = MaterialTheme.colorScheme
    val dash = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 6f)) }
    Column(
        Modifier.fillMaxWidth().padding(bottom = 12.dp)
            .background(colors.surfaceContainerLow, RoundedCornerShape(12.dp))
            .drawBehind {
                drawRoundRect(colors.outline, cornerRadius = CornerRadius(12.dp.toPx()), style = Stroke(1.dp.toPx(), pathEffect = dash))
            }
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Lock, contentDescription = null, Modifier.size(14.dp), tint = colors.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
            Text("This connection is encrypted", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        }
        Text(
            "Only the host, timing, and size are visible. To see headers and bodies, root the phone (certificate installs " +
                "as a system certificate) or watch a debug build that trusts user certificates.",
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
        )
        e.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.error) }
    }
    Section("Connection", null, motion) {
        KeyValues(
            listOf(
                "Host" to e.host,
                "Sent" to sizeText(e.bytesUp),
                "Received" to sizeText(e.bytesDown),
                "Duration" to (e.timing.totalMs?.let { "$it ms" } ?: "Still open"),
            ),
        )
    }
}

/** The rounded filter field of the mockup: a search icon, a hint, the text. */
@Composable
internal fun SearchField(value: String, onChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.height(30.dp).background(colors.surfaceContainerHighest, RoundedCornerShape(15.dp)).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, contentDescription = null, Modifier.size(15.dp), tint = colors.onSurfaceVariant)
        Spacer(Modifier.width(6.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(hint, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                value, onChange, Modifier.fillMaxWidth(), singleLine = true,
                textStyle = MaterialTheme.typography.bodySmall.copy(color = colors.onSurface),
                cursorBrush = SolidColor(colors.primary),
            )
        }
    }
}
