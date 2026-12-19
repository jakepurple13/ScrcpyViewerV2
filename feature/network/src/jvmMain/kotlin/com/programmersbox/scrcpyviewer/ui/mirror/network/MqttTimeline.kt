package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.Icon
import com.programmersbox.scrcpyviewer.ui.theme.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.capture.MqttPacket
import com.programmersbox.scrcpyviewer.capture.MqttType
import com.programmersbox.scrcpyviewer.capture.mosquittoPub
import com.programmersbox.scrcpyviewer.ui.common.SearchField
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.capture.BodyTap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.IdentityHashMap

private val MQTT_CLOCK = DateTimeFormatter.ofPattern("mm:ss.SSS").withZone(ZoneId.systemDefault())

/** An expanded row shows at most this many [RenderedPayload.chunks] (64 KB of text); Copy as mosquitto_pub has more. */
private const val EXPANDED_CHUNKS = 16

/**
 * What a timeline row shows of one packet, worked out once off the UI thread: the line under its type ([summary],
 * with the PUBLISH [topic] shown apart) and the cheap [preview] of its payload (null when it has none or it was
 * dropped). The whole payload is rendered only when the row is opened.
 */
internal class MqttRowText(val topic: String?, val summary: String, val preview: PayloadPreview?)

/** One packet of the timeline at its place in the connection ([index], counting packets dropped from the front). */
internal class MqttRow(val index: Long, val packet: MqttPacket, val text: MqttRowText) {
    val topic get() = text.topic
    val summary get() = text.summary
    val preview get() = text.preview

    fun matches(q: String): Boolean = q.isBlank() || topic?.contains(q, ignoreCase = true) == true ||
        summary.contains(q, ignoreCase = true) || preview?.text?.contains(q, ignoreCase = true) == true ||
        packet.type.name.contains(q, ignoreCase = true)
}

internal fun mqttRowText(packet: MqttPacket) = MqttRowText(
    packet.topic.takeIf { packet.type == MqttType.Publish }, mqttSummary(packet), packet.payload?.let(::payloadPreview),
)

/**
 * The timeline's work per exchange, kept across tab switches and redraws: each packet's [MqttRowText] (filled as
 * each is worked out, so a pass cut short by a newer packet keeps what it did), the last [rows] shown, and the opened
 * rows' rendered payloads. The last [MAX] exchanges are kept, and an exchange's work goes as soon as the exchange
 * leaves the store or loses its payloads ([forget]): it holds the packets, so it would keep their payloads alive.
 * Entries are keyed by the exchange's owner (its device's controller) and id: ids count per device.
 */
internal object MqttRowCache {
    private const val MAX = 4

    class Entry {
        val texts = IdentityHashMap<MqttPacket, MqttRowText>()
        val full = IdentityHashMap<BodyTap, Pair<Any, RenderedPayload>>()

        @Volatile var rows: List<MqttRow>? = null

        /** Drops everything; a timeline still showing this entry works its rows out again from its next packets. */
        fun reset() = synchronized(this) {
            texts.clear()
            full.clear()
            rows = null
        }
    }

    private data class Key(val owner: Any, val id: Long)

    private val entries = object : LinkedHashMap<Key, Entry>(MAX, 0.75f, true) {
        // An evicted entry is left as it is: a timeline still showing it keeps using it until it leaves the screen.
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Key, Entry>?) = size > MAX
    }

    @Synchronized fun entry(owner: Any, id: Long): Entry = entries.getOrPut(Key(owner, id)) { Entry() }

    /** [owner]'s exchange [id] was cleared, evicted, or stripped of its payloads: drop its work and its packets. */
    @Synchronized fun forget(owner: Any, id: Long) {
        entries.remove(Key(owner, id))?.reset()
    }

    /** Packets and payloads [owner]'s exchange [id]'s entry still holds; for tests. */
    @Synchronized internal fun held(owner: Any, id: Long): Int =
        entries[Key(owner, id)]?.let { synchronized(it) { it.texts.size + it.full.size } } ?: 0

    /** Forgets every exchange; for tests. */
    @Synchronized fun clear() {
        entries.values.forEach { it.reset() }
        entries.clear()
    }
}

/**
 * [packets] as timeline rows (the first is packet [firstIndex] of the connection), reusing [entry]'s work. Checks
 * for cancellation before each new packet; each packet worked out is kept at once.
 */
internal suspend fun mqttRows(packets: List<MqttPacket>, firstIndex: Long, entry: MqttRowCache.Entry): List<MqttRow> {
    val rows = ArrayList<MqttRow>(packets.size)
    packets.forEachIndexed { i, packet ->
        val known = synchronized(entry) { entry.texts[packet] }
        val text = known ?: run {
            currentCoroutineContext().ensureActive()
            mqttRowText(packet).also { t -> synchronized(entry) { entry.texts[packet] = t } }
        }
        rows += MqttRow(firstIndex + i, packet, text)
    }
    synchronized(entry) {
        // Forget packets dropped from the front once they are as many as the kept ones.
        if (entry.texts.size > 2 * packets.size + 64) {
            val keep = packets.associateWithTo(IdentityHashMap()) { entry.texts[it] }
            entry.texts.clear()
            keep.forEach { (k, v) -> if (v != null) entry.texts[k] = v }
        }
        // Rendered payloads of packets dropped from the front go too.
        if (entry.full.isNotEmpty()) {
            val live = packets.mapNotNullTo(java.util.Collections.newSetFromMap(IdentityHashMap())) { it.payload }
            entry.full.keys.retainAll(live)
        }
    }
    entry.rows = rows
    return rows
}

/** "MQTT 3.1.1" for protocol level 4, "MQTT 5.0" for 5, "MQTT 3.1" for 3. */
internal fun mqttVersion(level: Int, name: String = "MQTT"): String = when (level) {
    3 -> "MQTT 3.1"
    4 -> "MQTT 3.1.1"
    5 -> "MQTT 5.0"
    else -> "$name $level"
}

/** What a CONNACK's return or reason code says: accepted, or why the broker refused (MQTT 3.1.1 and 5 codes). */
internal fun connackText(code: Int): String = when (code) {
    0 -> "accepted"
    1, 0x84 -> "refused: unsupported protocol version"
    2, 0x85 -> "refused: client id not valid"
    3, 0x88 -> "refused: server unavailable"
    4, 0x86 -> "refused: bad user name or password"
    5, 0x87 -> "refused: not authorized"
    0x8A -> "refused: banned"
    else -> "refused: code 0x%02x".format(code)
}

/** A SUBACK code: "granted qos 1", or "failed 0x80". */
private fun subackText(code: Int) = if (code in 0..2) "granted qos $code" else "failed 0x%02x".format(code)

/** "code 0x87" for a reason code other than success; empty for success or none. */
private fun reasonText(code: Int?) = if (code == null || code == 0) "" else "code 0x%02x".format(code)

/**
 * The text a timeline row shows under the packet's type, as in the mockup: "client=home-a15 · keepalive 60 ·
 * MQTT 5.0" for CONNECT, "qos 1 · retain no" after a PUBLISH's topic, "home/+/state · qos 1" for SUBSCRIBE,
 * "granted qos 1" for SUBACK, "packet 17" for the acks. The password never shows, only that one was sent.
 */
internal fun mqttSummary(p: MqttPacket): String {
    if (p.undecoded) return "Too big to decode · ${sizeText(p.size)}"
    fun join(vararg parts: String?) = parts.filterNot { it.isNullOrEmpty() }.joinToString(" · ")
    return when (p.type) {
        MqttType.Connect -> p.connect?.let { c ->
            join(
                "client=${c.clientId}", c.username?.let { "user=$it" }, c.password?.let { "password $it" }, "keepalive ${c.keepAlive}",
                mqttVersion(c.level, c.protocolName), if (c.cleanStart) "clean start" else null,
                c.willTopic?.let { "will $it" + (c.willQos?.let { q -> " qos $q" } ?: "") },
            )
        }.orEmpty()
        MqttType.Connack -> join(
            p.sessionPresent?.let { "session present: ${if (it) "yes" else "no"}" }, p.reasonCode?.let(::connackText),
        )
        MqttType.Publish -> join(
            p.qos?.let { "qos $it" }, p.retain?.let { "retain ${if (it) "yes" else "no"}" }, if (p.dup) "dup" else null,
            p.packetId?.let { "packet $it" },
        )
        MqttType.Puback, MqttType.Pubrec, MqttType.Pubrel, MqttType.Pubcomp -> join(p.packetId?.let { "packet $it" }, reasonText(p.reasonCode))
        MqttType.Subscribe -> p.subscriptions.joinToString(", ") { s -> join(s.filter, s.qos?.let { "qos $it" }) }
        MqttType.Suback -> p.reasonCodes.joinToString(", ", transform = ::subackText)
        MqttType.Unsubscribe -> p.subscriptions.joinToString(", ") { it.filter }
        MqttType.Unsuback -> p.reasonCodes.filter { it != 0 }.joinToString(", ") { "failed 0x%02x".format(it) }
        MqttType.Pingreq, MqttType.Pingresp -> ""
        MqttType.Disconnect, MqttType.Auth -> reasonText(p.reasonCode)
    }
}

/**
 * An MQTT connection's packets, newest first, like a websocket's Messages: direction, type badge, the topic (PUBLISH)
 * with its QoS and retain flag, a payload preview, and the time. Sent packets are tinted; new ones fade in as they
 * arrive. A PUBLISH has "Copy as mosquitto_pub". A row with a payload or MQTT 5 properties opens to show them in full
 * (it unfolds with [layoutSpring] once its payload is rendered; under reduced motion it snaps). Rows are worked out
 * off the UI thread, each packet once ([MqttRowCache], under [owner]: the exchange's controller); while newer packets
 * are worked out the rows shown stay. At the top the list follows new packets; scrolled down it holds its place and a
 * pill counts the packets above ([rememberNewestFirst]).
 */
@Composable
internal fun MqttTimeline(e: Exchange, bodyDropped: Boolean, motion: Boolean, actions: DetailActions, owner: Any) {
    val colors = MaterialTheme.colorScheme
    val entry = remember(owner, e.id) { MqttRowCache.entry(owner, e.id) }
    val rows = remember(e.id) { mutableStateOf(entry.rows) }
    val packets = e.mqtt
    val first = e.mqttDropped
    LaunchedEffect(e.id, packets, first) {
        rows.value = withContext(BodyWork.context) { mqttRows(packets, first, entry) }
    }
    var query by remember(e.id) { mutableStateOf("") }
    val open = remember(e.id) { mutableStateMapOf<Long, Boolean>() }
    val all = rows.value
    // Newest first: without a filter, a reversed view of the rows, so a flush copies nothing.
    val shown = remember(all, query) {
        all?.let { rows -> if (query.isBlank()) rows.asReversed() else rows.filter { it.matches(query) }.asReversed() }
    }
    val follow = rememberNewestFirst(shown.orEmpty(), { it.index }, query, motion)
    Column(Modifier.fillMaxSize().padding(start = 12.dp, end = 12.dp, top = 10.dp)) {
        SearchField(query, { query = it }, "Filter by topic or payload", Modifier.fillMaxWidth())
        val notes = listOfNotNull(
            e.mqttDropped.takeIf { it > 0 }?.let { if (it == 1L) "1 earlier packet dropped to save memory" else "%,d earlier packets dropped to save memory".format(it) },
            if (bodyDropped) "Payloads dropped to save memory" else null,
        )
        for (n in notes) Text(n, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        when {
            shown == null -> if (packets.isEmpty()) Empty("No packets yet", null) else BodyWorking("Formatting the messages…")
            all.isNullOrEmpty() -> Empty("No packets yet", null)
            shown.isEmpty() -> Empty("No packet matches", "Change the filter.")
            else -> Box(Modifier.weight(1f)) {
                LazyColumn(Modifier.fillMaxSize(), state = follow.state, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(shown, key = { it.index }) { row ->
                        MqttPacketRow(
                            row, entry, open[row.index] == true, motion,
                            onToggle = { open[row.index] = open[row.index] != true },
                            onCopy = { actions.copy(mosquittoPub(e, row.packet), "Copied as mosquitto_pub") },
                            modifier = Modifier.animateItem(
                                fadeInSpec = if (motion) tween(300) else null, placementSpec = follow.placement, fadeOutSpec = null,
                            ),
                        )
                    }
                    item(key = "end") { Spacer(Modifier.height(12.dp)) }
                }
                NewAbovePill(follow, motion)
            }
        }
    }
}

@Composable
private fun MqttPacketRow(
    row: MqttRow,
    entry: MqttRowCache.Entry,
    expanded: Boolean,
    motion: Boolean,
    onToggle: () -> Unit,
    onCopy: () -> Unit,
    modifier: Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val p = netPalette()
    val literal = colors.primary
    val packet = row.packet
    val preview = row.preview
    val tap = packet.payload?.takeIf { preview != null && !preview.binary && preview.captured > 0 }
    val opens = tap != null || packet.properties.isNotEmpty()
    // The whole payload, pretty and highlighted: rendered off the UI thread when the row first opens, then kept.
    val style: Any = p.dark to literal
    val full = remember(tap, style) { mutableStateOf(tap?.let { t -> synchronized(entry) { entry.full[t] }?.takeIf { it.first == style }?.second }) }
    LaunchedEffect(expanded, tap, style) {
        if (!expanded || tap == null || full.value != null) return@LaunchedEffect
        val body = withContext(BodyWork.context) { renderPayload(tap, p, literal) }
        synchronized(entry) { entry.full[tap] = style to body }
        full.value = body
    }
    val payload = full.value
    Column(
        modifier.fillMaxWidth()
            .background(if (packet.outgoing) colors.primaryContainer.copy(alpha = 0.45f) else colors.surfaceContainerLow, RoundedCornerShape(8.dp))
            .then(if (opens) Modifier.clickable(role = Role.Button, onClickLabel = if (expanded) "Fold" else "Show all") { onToggle() } else Modifier)
            .padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
            Icon(
                if (packet.outgoing) Icons.Filled.ArrowUpward else Icons.Filled.ArrowDownward,
                contentDescription = if (packet.outgoing) "Sent" else "Received", Modifier.padding(top = 1.dp).size(16.dp),
                tint = if (packet.outgoing) colors.primary else p.ws,
            )
            Text(
                packet.type.name.uppercase(),
                Modifier.background(colors.surfaceContainerHighest, RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 10.sp), maxLines = 1, softWrap = false,
            )
            Column(Modifier.weight(1f)) {
                val line = remember(row, p.key) { summaryLine(row, p.key) }
                if (line.isNotEmpty()) Text(line, style = NetMono.copy(fontSize = 11.5.sp, lineHeight = 17.sp))
                if (preview != null) {
                    Text(
                        preview.text, style = NetMono.copy(fontSize = 11.5.sp, lineHeight = 17.sp),
                        color = if (preview.binary) colors.onSurfaceVariant else colors.onSurface,
                        maxLines = 3, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                MQTT_CLOCK.format(Instant.ofEpochMilli(packet.at)), Modifier.padding(top = 1.dp),
                style = NetMono.copy(fontSize = 10.5.sp), color = colors.onSurfaceVariant, maxLines = 1, softWrap = false,
            )
            if (packet.type == MqttType.Publish) {
                IconButton(onClick = onCopy, Modifier.size(24.dp)) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "Copy as mosquitto_pub", Modifier.size(14.dp), tint = colors.onSurfaceVariant)
                }
            }
        }
        AnimatedVisibility(
            // Opens once the payload is rendered, so it unfolds to its whole height in one glide.
            expanded && opens && (tap == null || payload != null),
            enter = if (motion) expandVertically(layoutSpring()) + fadeIn(tween(180)) else EnterTransition.None,
            exit = if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(120)) else ExitTransition.None,
        ) {
            Column(Modifier.fillMaxWidth().padding(start = 24.dp, top = 6.dp, end = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val chunks = payload?.chunks
                if (payload != null && chunks != null && payload.captured > 0) {
                    val text = remember(payload) { joinChunks(chunks.take(EXPANDED_CHUNKS)) }
                    SelectionContainer {
                        Text(
                            text,
                            Modifier.fillMaxWidth().background(colors.surfaceContainerLowest, RoundedCornerShape(6.dp)).padding(8.dp),
                            style = NetMono.copy(fontSize = 11.5.sp, lineHeight = 17.sp),
                        )
                    }
                    val cut = chunks.size > EXPANDED_CHUNKS || payload.total > payload.captured ||
                        (payload.binary && payload.captured > PAYLOAD_HEX_BYTES)
                    if (cut) {
                        Text(
                            "Showing part of ${sizeText(payload.total)}.", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                        )
                    }
                }
                if (packet.properties.isNotEmpty()) KeyValues(packet.properties.toList())
            }
        }
    }
}

/** The topic in the key color, then the rest of the summary. */
private fun summaryLine(row: MqttRow, key: Color): AnnotatedString = buildAnnotatedString {
    row.topic?.let { withStyle(SpanStyle(color = key)) { append(it) } }
    if (row.topic != null && row.summary.isNotEmpty()) append(" · ")
    append(row.summary)
}

private fun joinChunks(chunks: List<AnnotatedString>): AnnotatedString = buildAnnotatedString {
    chunks.forEachIndexed { i, c ->
        if (i > 0) append('\n')
        append(c)
    }
}
