package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.capture.BodyTap
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.capture.Kind
import com.programmersbox.scrcpyviewer.ui.common.ControlSize
import com.programmersbox.scrcpyviewer.ui.common.SegmentOption
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveSegmentedButtons
import kotlinx.coroutines.withContext

/** Bytes per hex dump line. */
internal const val HEX_LINE_BYTES = 16

/** A raw flow's two directions: [Sent] is the app's bytes to the server ([Exchange.requestBody]). */
internal enum class RawDirection { Sent, Received }

/**
 * How a hex dump line is laid out. [Wide] (72 characters): a four-digit offset, the bytes in two groups of eight,
 * then the text. [Compact] (57): the offset, the bytes in four groups of four without spaces, then the text.
 * [Narrow] (52, a size smaller): [Compact] without the offset, for a phone-sized window.
 */
internal enum class HexLayout(val chars: Int, val textAt: Int, val offset: Boolean, val fontSize: Float) {
    Wide(72, 56, true, 11.5f),
    Compact(57, 41, true, 11.5f),
    Narrow(52, 36, false, 10.5f),
}

/**
 * Line [line] of a hex dump of [bytes]: the offset (four hex digits: raw captures stop at 64 KB), the line's
 * [HEX_LINE_BYTES] bytes in hex, and the same bytes as text (printable ASCII, others as "."). A short last line is
 * padded so its text lines up with the others'.
 */
internal fun hexLine(bytes: ByteArray, line: Int, layout: HexLayout): String {
    val start = line * HEX_LINE_BYTES
    val end = minOf(bytes.size, start + HEX_LINE_BYTES)
    val sb = StringBuilder(layout.chars)
    if (layout.offset) sb.append("%04x".format(start and 0xFFFF)).append(if (layout == HexLayout.Wide) "  " else " ")
    for (i in 0 until HEX_LINE_BYTES) {
        val at = start + i
        val hex = if (at < end) "%02x".format(bytes[at]) else "  "
        when (layout) {
            HexLayout.Wide -> {
                if (i == 8) sb.append(' ')
                sb.append(hex)
                if (i < HEX_LINE_BYTES - 1) sb.append(' ')
            }
            HexLayout.Compact, HexLayout.Narrow -> {
                if (i > 0 && i % 4 == 0) sb.append(' ')
                sb.append(hex)
            }
        }
    }
    sb.append(if (layout == HexLayout.Wide) "  " else " ")
    for (at in start until end) {
        val b = bytes[at].toInt() and 0xFF
        sb.append(if (b in 0x20..0x7E) b.toChar() else '.')
    }
    return sb.toString()
}

/** Lines a hex dump of [size] bytes has. */
internal fun hexLines(size: Int): Int = (size + HEX_LINE_BYTES - 1) / HEX_LINE_BYTES

/**
 * A raw TCP or UDP flow's captured bytes (the first 64 KB each way): Sent and Received to pick from, then a lazy hex
 * dump, 16 bytes a line, hex and text side by side. It takes the widest [HexLayout] that fits (a window drag switches
 * it in the same frame), and scrolls sideways only when even [HexLayout.Narrow] doesn't. Switching direction cross-fades (it snaps
 * under reduced motion). The bytes are copied off the UI thread; each line is formatted only while it is on screen.
 */
@Composable
internal fun RawView(e: Exchange, bodyDropped: Boolean, motion: Boolean) {
    if (bodyDropped) return Scrolling { DroppedNote() }
    var direction by remember(e.id) {
        mutableStateOf(if ((e.requestBody?.total ?: 0L) == 0L && (e.responseBody?.total ?: 0L) > 0L) RawDirection.Received else RawDirection.Sent)
    }
    val udp = e.kind == Kind.Udp
    Column(Modifier.fillMaxSize().padding(top = 10.dp)) {
        AdaptiveSegmentedButtons(
            options = listOf(
                SegmentOption(RawDirection.Sent, "Sent · ${sizeText(e.bytesUp)}", Icons.Filled.ArrowUpward),
                SegmentOption(RawDirection.Received, "Received · ${sizeText(e.bytesDown)}", Icons.Filled.ArrowDownward),
            ),
            selected = direction,
            onSelect = { direction = it },
            size = ControlSize.Full,
            modifier = Modifier.padding(horizontal = 12.dp),
            wholeLabels = true,
        )
        AnimatedContent(
            direction,
            Modifier.weight(1f).fillMaxWidth(),
            transitionSpec = { if (motion) fadeIn(tween(180)) togetherWith fadeOut(tween(90)) else EnterTransition.None togetherWith ExitTransition.None },
            contentAlignment = Alignment.TopStart,
        ) { dir ->
            val tap = if (dir == RawDirection.Sent) e.requestBody else e.responseBody
            val what = if (dir == RawDirection.Sent) "sent" else "received"
            if (tap == null || tap.total == 0L) {
                Scrolling { Empty("Nothing $what", if (udp) "No datagram went this way." else "No bytes went this way.") }
            } else {
                HexDump(tap)
            }
        }
    }
}

@Composable
private fun HexDump(tap: BodyTap) {
    val colors = MaterialTheme.colorScheme
    val p = netPalette()
    val total = tap.total
    val bytes = remember(tap) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(tap, total) {
        bytes.value = withContext(BodyWork.context) {
            tap.bytes.also { BodyWork.observer?.invoke(it.size, Thread.currentThread()) }
        }
    }
    val b = bytes.value ?: return Scrolling { BodyWorking("Reading the bytes…") }
    val measurer = rememberTextMeasurer()
    val charPx = remember(measurer) {
        HexLayout.entries.associateWith { l -> measurer.measure("0".repeat(32), hexStyle(l)).size.width / 32f }
    }
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val side = 12.dp
        val room = with(density) { (maxWidth - side * 2).toPx() }
        // The widest layout that fits, else the narrowest (which then scrolls sideways).
        val layout = HexLayout.entries.firstOrNull { it.chars * charPx.getValue(it) <= room } ?: HexLayout.Narrow
        val style = hexStyle(layout)
        val lineWidth = with(density) { (layout.chars * charPx.getValue(layout)).toDp() } + 2.dp
        val listWidth = maxOf(lineWidth + side * 2, maxWidth)
        val muted = colors.onSurfaceVariant
        Column(Modifier.fillMaxSize()) {
            val note = if (tap.total > b.size) "First ${sizeText(b.size.toLong())} of ${sizeText(tap.total)}" else sizeText(b.size.toLong())
            Text(note, Modifier.padding(horizontal = side, vertical = 6.dp), style = MaterialTheme.typography.labelSmall, color = muted)
            Box(Modifier.weight(1f).fillMaxWidth().horizontalScroll(rememberScrollState())) {
                SelectionContainer {
                    LazyColumn(
                        Modifier.width(listWidth).fillMaxHeight(),
                        contentPadding = PaddingValues(start = side, end = side, bottom = 16.dp),
                    ) {
                        items(hexLines(b.size), key = { it }, contentType = { "hex" }) { i ->
                            Text(hexText(hexLine(b, i, layout), layout, muted, p.string), style = style, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

private fun hexStyle(layout: HexLayout) = NetMono.copy(fontSize = layout.fontSize.sp, lineHeight = (layout.fontSize + 5.5f).sp)

/** A hex dump line with its offset muted and its text in the string color. */
private fun hexText(line: String, layout: HexLayout, muted: Color, text: Color): AnnotatedString = buildAnnotatedString {
    val hexAt = if (layout.offset) 4 else 0
    if (layout.offset) withStyle(SpanStyle(color = muted)) { append(line, 0, 4) }
    append(line, hexAt, minOf(layout.textAt, line.length))
    if (line.length > layout.textAt) withStyle(SpanStyle(color = text)) { append(line, layout.textAt, line.length) }
}
