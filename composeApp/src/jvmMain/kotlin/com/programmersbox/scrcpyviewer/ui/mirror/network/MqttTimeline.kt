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
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.IdentityHashMap

private val MQTT_CLOCK = DateTimeFormatter.ofPattern("mm:ss.SSS").withZone(ZoneId.systemDefault())

/** An expanded row shows at most this many [RenderedPayload.chunks] (64 KB of text); Copy as mosquitto_pub has more. */
private const val EXPANDED_CHUNKS = 16

/**
 * One packet of the timeline, worked out off the UI thread: its place in the connection ([index], counting packets
 * dropped from the front), the line under its type ([summary], with the PUBLISH [topic] shown apart), and its
 * payload ([payload], null when it has none or it was dropped).
 */
internal class MqttRow(val index: Long, val packet: MqttPacket, val topic: String?, val summary: String, val payload: RenderedPayload?) {
    fun matches(q: String): Boolean = q.isBlank() || topic?.contains(q, ignoreCase = true) == true ||
        summary.contains(q, ignoreCase = true) || payload?.preview?.contains(q, ignoreCase = true) == true ||
        packet.type.name.contains(q, ignoreCase = true)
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

/** [packets] as timeline rows, reusing [cache]'s rows of packets seen before; fills a new cache with the ones kept. */
internal fun mqttRows(
    packets: List<MqttPacket>,
    firstIndex: Long,
    cache: IdentityHashMap<MqttPacket, MqttRow>,
    p: NetPalette,
    literal: Color,
): Pair<List<MqttRow>, IdentityHashMap<MqttPacket, MqttRow>> {
    val next = IdentityHashMap<MqttPacket, MqttRow>(packets.size)
    val rows = ArrayList<MqttRow>(packets.size)
    packets.forEachIndexed { i, packet ->
        val index = firstIndex + i
        val row = cache[packet]?.takeIf { it.index == index } ?: MqttRow(
            index, packet, packet.topic.takeIf { packet.type == MqttType.Publish }, mqttSummary(packet),
            packet.payload?.let { renderPayload(it, p, literal) },
        )
        next[packet] = row
        rows += row
    }
    return rows to next
}

/**
 * An MQTT connection's packets, oldest first, like a websocket's Messages: direction, type badge, the topic (PUBLISH)
 * with its QoS and retain flag, a payload preview, and the time. Sent packets are tinted; new ones fade in as they
 * arrive. A PUBLISH has "Copy as mosquitto_pub". A row with a payload or MQTT 5 properties opens to show them in full
 * (it unfolds with [layoutSpring]; under reduced motion it snaps). Rows are worked out off the UI thread, each packet
 * once.
 */
@Composable
internal fun MqttTimeline(e: Exchange, bodyDropped: Boolean, motion: Boolean, actions: DetailActions) {
    val colors = MaterialTheme.colorScheme
    val p = netPalette()
    val literal = colors.primary
    val rows = remember(e.id) { mutableStateOf<List<MqttRow>?>(null) }
    val cache = remember(e.id, p.dark, literal) { arrayOf(IdentityHashMap<MqttPacket, MqttRow>()) }
    val packets = e.mqtt
    val first = e.mqttDropped
    LaunchedEffect(e.id, packets, first, p.dark, literal) {
        val (out, next) = withContext(BodyWork.context) { mqttRows(packets, first, cache[0], p, literal) }
        cache[0] = next
        rows.value = out
    }
    var query by remember(e.id) { mutableStateOf("") }
    val open = remember(e.id) { mutableStateMapOf<Long, Boolean>() }
    val all = rows.value
    val shown = remember(all, query) { all?.filter { it.matches(query) } }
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
            else -> LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(shown, key = { it.index }) { row ->
                    MqttPacketRow(
                        row, open[row.index] == true, motion,
                        onToggle = { open[row.index] = open[row.index] != true },
                        onCopy = { actions.copy(mosquittoPub(e, row.packet), "Copied as mosquitto_pub") },
                        modifier = Modifier.animateItem(fadeInSpec = if (motion) tween(300) else null, placementSpec = null, fadeOutSpec = null),
                    )
                }
                item(key = "end") { Spacer(Modifier.height(12.dp)) }
            }
        }
    }
}

@Composable
private fun MqttPacketRow(row: MqttRow, expanded: Boolean, motion: Boolean, onToggle: () -> Unit, onCopy: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val p = netPalette()
    val packet = row.packet
    val payload = row.payload
    val opens = (payload?.chunks != null && payload.captured > 0) || packet.properties.isNotEmpty()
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
                if (payload != null) {
                    Text(
                        payload.preview, style = NetMono.copy(fontSize = 11.5.sp, lineHeight = 17.sp),
                        color = if (payload.binary) colors.onSurfaceVariant else colors.onSurface,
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
            expanded && opens,
            enter = if (motion) expandVertically(layoutSpring()) + fadeIn(tween(180)) else EnterTransition.None,
            exit = if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(120)) else ExitTransition.None,
        ) {
            Column(Modifier.fillMaxWidth().padding(start = 24.dp, top = 6.dp, end = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val chunks = payload?.chunks
                if (chunks != null && payload.captured > 0) {
                    val text = remember(payload) { joinChunks(chunks.take(EXPANDED_CHUNKS)) }
                    SelectionContainer {
                        Text(
                            text,
                            Modifier.fillMaxWidth().background(colors.surfaceContainerLowest, RoundedCornerShape(6.dp)).padding(8.dp),
                            style = NetMono.copy(fontSize = 11.5.sp, lineHeight = 17.sp),
                        )
                    }
                    val cut = chunks.size > EXPANDED_CHUNKS || payload.total > payload.captured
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
