package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.isWifi
import com.programmersbox.scrcpyviewer.capture.BodyTap
import com.programmersbox.scrcpyviewer.capture.CompanionStatus
import com.programmersbox.scrcpyviewer.capture.CompanionMismatch
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.capture.Kind
import com.programmersbox.scrcpyviewer.capture.MqttPacket
import com.programmersbox.scrcpyviewer.capture.MqttType
import com.programmersbox.scrcpyviewer.capture.SessionState
import com.programmersbox.scrcpyviewer.capture.curlBash
import com.programmersbox.scrcpyviewer.capture.decodeForDisplay
import com.programmersbox.scrcpyviewer.capture.dnsRcodeName
import com.programmersbox.scrcpyviewer.capture.dnsTypeName
import com.programmersbox.scrcpyviewer.capture.harJson
import com.programmersbox.scrcpyviewer.capture.mosquittoPub
import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import com.programmersbox.scrcpyviewer.ui.mirror.network.AgentCaptureState
import com.programmersbox.scrcpyviewer.ui.mirror.network.CaptureRegistry
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkController
import com.programmersbox.scrcpyviewer.ui.mirror.network.StoredExchange
import com.programmersbox.scrcpyviewer.ui.mirror.network.parseJsonOrNull
import com.programmersbox.scrcpyviewer.ui.mirror.network.prettyJson
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.time.Instant
import java.util.Base64
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

/**
 * What AI agents read of the network captures: devices, capture state, request lists and details, waits and exports.
 * Every call runs on [io] and reads copies ([NetworkController.snapshot]), never the live store or the UI thread.
 * Expected failures (no mirror window, an unknown serial or id) come back as [AgentError], never thrown. Every string
 * passes [SecretMask] per [settings]; MQTT passwords are always hidden.
 *
 * Each tool has a read baseline per device ([setReadBaseline]): its lists and waits skip exchanges with an id at or
 * below it, so a tool's clear hides rows a user's view still shows. A baseline (and a list cursor) belongs to the
 * mirror window's controller it was set on: a reopened window numbers its exchanges from 1 again and starts with none.
 */
class AgentCaptures(
    private val registry: CaptureRegistry,
    private val devices: () -> List<Device>,
    private val settings: () -> AgentSettings,
    private val io: CoroutineDispatcher,
    /** How [serial]'s scrcpy session runs ("window" or "background"), or null without one. */
    private val sessionOf: (serial: String) -> String? = { null },
) {
    /** A baseline [id] set on the controller of [epoch]. */
    private class Baseline(val epoch: Long, val id: Long)

    private val baselines = ConcurrentHashMap<String, Baseline>()

    /** A number per controller, never reused; weak, so a closed window's controller can go. */
    private val epochs = WeakHashMap<NetworkController, Long>()
    private var nextEpoch = 1L

    init {
        // A closed window's baselines can never apply again (a reopened window is another epoch).
        registry.onClosed { serial -> baselines.keys.removeIf { it.endsWith("\u0000$serial") } }
    }

    private fun epochOf(c: NetworkController): Long = synchronized(epochs) { epochs.getOrPut(c) { nextEpoch++ } }

    /**
     * From now on [tool]'s lists, waits and reads on [serial] skip exchanges with an id up to [id], while [serial]'s
     * current mirror window stays open. Does nothing when none is open.
     */
    fun setReadBaseline(tool: String, serial: String, id: Long) {
        val epoch = registry.controller(serial)?.let(::epochOf) ?: return
        baselines.compute(key(tool, serial)) { _, old ->
            if (old != null && old.epoch == epoch && old.id >= id) old else Baseline(epoch, id)
        }
    }

    private fun baseline(tool: String, serial: String, c: NetworkController): Long =
        baselines[key(tool, serial)]?.takeIf { it.epoch == epochOf(c) }?.id ?: 0L

    private fun key(tool: String, serial: String) = "$tool\u0000$serial"

    private fun mask(s: AgentSettings) = SecretMask(s.hideSecrets, s.extraSecretNames)

    private fun bodyLimit(s: AgentSettings) = s.normalized().bodyLimitKb * 1024

    /** Every connected phone, and any with a mirror window open that adb no longer lists. */
    suspend fun listDevices(): List<DeviceDto> = withContext(io) {
        val connected = devices()
        val controllers = registry.controllers.value
        val on = settings()
        val capabilities = AgentSwitch.entries.filter { on.isOn(it) }.map { it.id }
        val serials = connected.map { it.serial } + controllers.keys.filter { s -> connected.none { it.serial == s } }
        serials.distinct().map { serial ->
            val d = connected.firstOrNull { it.serial == serial }
            val st = controllers[serial]?.agentState()
            val (state, message) = st?.let(::captureState) ?: (null to null)
            DeviceDto(
                serial = serial,
                name = d?.remote?.name ?: d?.info?.model ?: d?.model?.replace('_', ' ') ?: serial,
                model = d?.info?.model ?: d?.model,
                androidVersion = d?.info?.androidVersion,
                adbState = d?.state?.name?.lowercase() ?: DeviceState.Other.name.lowercase(),
                mirrorWindowOpen = st != null,
                session = sessionOf(serial) ?: if (st != null) "window" else null,
                capture = state,
                captureMessage = message,
                mode = st?.mode?.let(::modeName),
                watchedApps = st?.watched?.sorted().orEmpty(),
                companion = st?.let { companionName(it.companion) },
                tunnelAvailable = st?.tunnelAvailable,
                connection = d?.let { if (it.remote != null) "remote" else if (it.isWifi) "wifi" else "usb" },
                capabilities = capabilities,
                sessionMode = on.sessionMode.wire,
            )
        }
    }

    /** [serial]'s capture: state, mode, apps (and [tool]'s own), counts per kind and anything the user must do. */
    suspend fun captureStatus(tool: String, serial: String): AgentResult<CaptureStatusDto> = withContext(io) {
        val c = controllerOf(serial) ?: return@withContext missing(serial)
        val st = c.agentState()
        val rows = c.snapshot()
        val (state, message) = captureState(st)
        val counts = rows.groupingBy { it.exchange.kind.name.lowercase() }.eachCount()
        AgentResult.Ok(
            CaptureStatusDto(
                serial = serial, state = state, message = message, mode = modeName(st.mode),
                watchedApps = st.watched.sorted(), yourApps = st.agentApps[tool].orEmpty().sorted(),
                companion = companionName(st.companion), tunnelAvailable = st.tunnelAvailable, countsByKind = counts,
                stored = rows.size, refusedFromOtherApps = st.unattributed, bodiesDropped = st.droppedBodies,
                notices = notices(st),
            ),
        )
    }

    /** The apps with stored requests on [serial], most first. */
    suspend fun appsSeen(serial: String): AgentResult<List<AppSeenDto>> = withContext(io) {
        val c = controllerOf(serial) ?: return@withContext missing(serial)
        AgentResult.Ok(c.agentState().appsSeen.map { AppSeenDto(it.pkg, it.label, it.count, it.system) })
    }

    /**
     * [serial]'s requests matching [filter], newest first, at most [limit] (1 to [MAX_PAGE]) and about
     * [MAX_RESULT_CHARS] a page. Pass [RequestPage.nextCursor] as [cursor] for the next page: rows stored since don't
     * shift it.
     */
    suspend fun listRequests(
        tool: String,
        serial: String,
        filter: RequestFilter = RequestFilter(),
        limit: Int = 50,
        cursor: String? = null,
    ): AgentResult<RequestPage> = withContext(io) {
        val c = controllerOf(serial) ?: return@withContext missing(serial)
        val epoch = epochOf(c)
        val before = if (cursor == null) null else {
            val (cursorEpoch, seq) = parseCursor(cursor)
                ?: return@withContext AgentError("That cursor isn't valid. List again without one.")
            if (cursorEpoch != epoch) {
                return@withContext AgentError("That cursor is from a mirror window that has closed since. List again without one.")
            }
            seq
        }
        val mask = mask(settings())
        val base = baseline(tool, serial, c)
        val max = limit.coerceIn(1, MAX_PAGE)
        val out = ArrayList<RequestRowDto>()
        var size = 0
        var next: String? = null
        var lastSeq = 0L
        for (s in c.snapshot().asReversed()) {
            if (before != null && s.seq >= before) continue
            if (s.exchange.id <= base || !filter.matches(s.exchange, s.pkgs, mask)) continue
            if (out.size >= max || size >= MAX_RESULT_CHARS) {
                next = cursorOf(epoch, lastSeq)
                break
            }
            val row = row(s, filter.apps, mask)
            out += row
            lastSeq = s.seq
            size += ROW_CHARS + row.url.length + row.target.length
        }
        AgentResult.Ok(RequestPage(out, next))
    }

    /**
     * Request [id] on [serial] with the [parts] asked for (null: all). WS and MQTT messages start at [messageOffset]
     * and stop at [MAX_MESSAGES] or the result's size cap. Bodies are cut at the body limit.
     */
    suspend fun getRequest(
        tool: String,
        serial: String,
        id: Long,
        parts: Set<Part>?,
        messageOffset: Int = 0,
    ): AgentResult<RequestDetailDto> = withContext(io) {
        val c = controllerOf(serial) ?: return@withContext missing(serial)
        val s = stored(c, tool, serial, id) ?: return@withContext noRequest(serial, id)
        val set = settings()
        AgentResult.Ok(detail(s, parts ?: Part.entries.toSet(), mask(set), bodyLimit(set), messageOffset.coerceAtLeast(0)))
    }

    /**
     * The first request on [serial] that matches [filter] after this call, or null after [timeoutS] seconds (1 to
     * [MAX_WAIT_S]). An HTTP or DNS request counts once it has finished; a websocket, MQTT, TCP, UDP or encrypted flow
     * as soon as it opens and again as it changes (an MQTT PUBLISH to a topic arriving on an open connection), so a
     * filter that only an update makes true still finds it. With [RequestFilter.sinceId] or [RequestFilter.sinceMs]
     * set, a request already stored that matches counts too.
     */
    suspend fun waitForRequest(
        tool: String,
        serial: String,
        filter: RequestFilter,
        timeoutS: Int,
    ): AgentResult<RequestRowDto?> = withContext(io) {
        val c = controllerOf(serial) ?: return@withContext missing(serial)
        val mask = mask(settings())
        val base = baseline(tool, serial, c)
        val since = filter.sinceId != null || filter.sinceMs != null
        val startSeq = c.nextSeq()
        val hit = withTimeoutOrNull(timeoutS.coerceIn(1, MAX_WAIT_S) * 1_000L) {
            val changes = c.appended.onSubscription {
                // Listening now: catch up on what was stored before, so nothing falls between the call and this.
                c.snapshot().forEach { s -> if ((since || s.seq >= startSeq) && ready(s.exchange)) emit(s) }
            }
            merge(
                changes.filter { it.exchange.id > base && filter.matches(it.exchange, it.pkgs, mask) }.map { Waited.Hit(it) },
                registry.controllers.filter { it[serial] !== c }.map { Waited.Closed },
            ).first()
        }
        when (hit) {
            null -> AgentResult.Ok(null)
            Waited.Closed -> AgentError("The mirror window for $serial closed while waiting.")
            is Waited.Hit -> AgentResult.Ok(row(hit.s, filter.apps, mask))
        }
    }

    private sealed interface Waited {
        class Hit(val s: StoredExchange) : Waited
        data object Closed : Waited
    }

    /** The Copy menu's cURL (bash) for request [id], secrets masked per the settings. */
    suspend fun exportCurl(tool: String, serial: String, id: Long): AgentResult<ExportDto> = withContext(io) {
        val c = controllerOf(serial) ?: return@withContext missing(serial)
        val s = stored(c, tool, serial, id) ?: return@withContext noRequest(serial, id)
        val e = s.exchange
        if (e.kind != Kind.Http && e.kind != Kind.WebSocket && e.kind != Kind.Encrypted) {
            return@withContext AgentError("Request $id is ${kindName(e.kind)}, not HTTP: there is no cURL for it.")
        }
        val mask = mask(settings())
        AgentResult.Ok(ExportDto(curlBash(e.copy(url = mask.url(e.url), requestHeaders = mask.headers(e.requestHeaders)))))
    }

    /**
     * The Copy menu's mosquitto_pub for a PUBLISH of MQTT request [id]: packet [packetIndex] (as `get_request`
     * numbers them), or the last PUBLISH when null. The password is never part of it.
     */
    suspend fun exportMosquittoPub(tool: String, serial: String, id: Long, packetIndex: Int?): AgentResult<ExportDto> =
        withContext(io) {
            val c = controllerOf(serial) ?: return@withContext missing(serial)
            val s = stored(c, tool, serial, id) ?: return@withContext noRequest(serial, id)
            val e = s.exchange
            if (e.mqtt.isEmpty()) return@withContext AgentError("Request $id has no MQTT packets.")
            val packet: MqttPacket = if (packetIndex == null) {
                e.mqtt.lastOrNull { it.type == MqttType.Publish }
                    ?: return@withContext AgentError("Request $id has no PUBLISH packet captured.")
            } else {
                e.mqtt.getOrNull((packetIndex - e.mqttDropped).toInt().takeIf { packetIndex >= e.mqttDropped } ?: -1)
                    ?: return@withContext AgentError("Request $id has no packet $packetIndex (it may have been dropped).")
            }
            if (packet.type != MqttType.Publish) {
                return@withContext AgentError("Packet $packetIndex is a ${packet.type.name.uppercase()}, not a PUBLISH.")
            }
            AgentResult.Ok(ExportDto(mosquittoPub(e.copy(url = mask(settings()).url(e.url)), packet)))
        }

    /**
     * [serial]'s requests matching [filter] as [tool] may see them, oldest first, as a HAR document (the Save all as HAR
     * format) with URLs and headers masked per the settings. [count] is how many entries it holds.
     */
    suspend fun harExport(tool: String, serial: String, filter: RequestFilter, appVersion: String): AgentResult<HarExport> =
        withContext(io) {
            val c = controllerOf(serial) ?: return@withContext missing(serial)
            val mask = mask(settings())
            val base = baseline(tool, serial, c)
            val rows = c.snapshot()
                .filter { it.exchange.id > base && filter.matches(it.exchange, it.pkgs, mask) }
                .map { s ->
                    val e = s.exchange
                    e.copy(
                        url = mask.url(e.url),
                        requestHeaders = mask.headers(e.requestHeaders),
                        responseHeaders = mask.headers(e.responseHeaders),
                    )
                }
            AgentResult.Ok(HarExport(harJson(rows, appVersion), rows.size))
        }

    /** A HAR document and how many entries it holds. */
    class HarExport(val json: String, val count: Int)

    private fun controllerOf(serial: String): NetworkController? = registry.controller(serial)

    internal fun missing(serial: String): AgentError =
        if (devices().any { it.serial == serial }) {
            AgentError("No mirror window is open for $serial. Ask the user to open it.")
        } else {
            AgentError("No device $serial is connected. Call list_devices for the serials.")
        }

    private fun noRequest(serial: String, id: Long) =
        AgentError("No request $id on $serial. It may have been cleared, or dropped to make room for newer ones.")

    /** Request [id] as [tool] may see it: not at or below its read baseline. */
    private suspend fun stored(c: NetworkController, tool: String, serial: String, id: Long): StoredExchange? =
        if (id <= baseline(tool, serial, c)) null else c.storedExchange(id)

    private fun row(s: StoredExchange, apps: Set<String>, mask: SecretMask): RequestRowDto {
        val e = s.exchange
        val url = mask.url(e.url)
        return RequestRowDto(
            id = e.id,
            time = Instant.ofEpochMilli(e.startedAt).toString(),
            startedAtMs = e.startedAt,
            app = s.pkgs.firstOrNull { it in apps } ?: s.pkgs.firstOrNull(),
            kind = kindName(e.kind),
            method = e.method,
            host = e.host,
            target = targetOf(e, url).take(MAX_URL_CHARS),
            url = url.take(MAX_URL_CHARS),
            status = e.status,
            durationMs = e.timing.totalMs,
            bytesUp = e.bytesUp,
            bytesDown = e.bytesDown,
            error = e.error,
            pending = e.timing.totalMs == null,
        )
    }

    private fun detail(s: StoredExchange, parts: Set<Part>, mask: SecretMask, limit: Int, offset: Int): RequestDetailDto {
        val e = s.exchange
        val raw = e.kind == Kind.Tcp || e.kind == Kind.Udp
        val reqBody = if (Part.Body in parts) e.requestBody?.let { bodyDto(it, e.requestHeaders, limit, raw) } else null
        val resBody = if (Part.Body in parts) e.responseBody?.let { bodyDto(it, e.responseHeaders, limit, raw) } else null
        var used = (reqBody?.chars() ?: 0) + (resBody?.chars() ?: 0)
        var ws: List<WsMessageDto>? = null
        var mqtt: List<MqttPacketDto>? = null
        var total: Int? = null
        var next: Int? = null
        if (Part.Messages in parts && e.wsMessages.isNotEmpty() && e.mqtt.isEmpty()) {
            val out = ArrayList<WsMessageDto>()
            var i = offset
            while (i < e.wsMessages.size && out.size < MAX_MESSAGES) {
                val m = e.wsMessages[i]
                val (text, note) = m.text?.let { cutText(it, limit) } ?: (null to null)
                if (out.isNotEmpty() && used + (text?.length ?: 0) > MAX_RESULT_CHARS) break
                out += WsMessageDto(i, m.outgoing, m.opcode, text, m.size, m.at, note)
                used += 100 + (text?.length ?: 0)
                i++
            }
            ws = out
            total = e.wsMessages.size
            next = i.takeIf { it < e.wsMessages.size }
        }
        if (Part.Messages in parts && e.mqtt.isNotEmpty()) {
            val out = ArrayList<MqttPacketDto>()
            val first = e.mqttDropped.toInt()
            var i = maxOf(offset, first)
            while (i - first < e.mqtt.size && out.size < MAX_MESSAGES) {
                val dto = mqttDto(i, e.mqtt[i - first], limit)
                val size = 200 + (dto.payload?.chars() ?: 0)
                if (out.isNotEmpty() && used + size > MAX_RESULT_CHARS) break
                out += dto
                used += size
                i++
            }
            mqtt = out
            total = e.mqtt.size + first
            next = i.takeIf { it - first < e.mqtt.size }
        }
        return RequestDetailDto(
            row = row(s, emptySet(), mask),
            apps = s.pkgs.toList(),
            requestHeaders = if (Part.Headers in parts) mask.headers(e.requestHeaders).map { HeaderDto(it.first, it.second) } else null,
            responseHeaders = if (Part.Headers in parts) mask.headers(e.responseHeaders).map { HeaderDto(it.first, it.second) } else null,
            requestBody = reqBody,
            responseBody = resBody,
            timing = if (Part.Timing in parts) e.timing.let { TimingDto(it.connectMs, it.tlsMs, it.ttfbMs, it.totalMs) } else null,
            wsMessages = ws,
            mqttPackets = mqtt,
            mqttDropped = e.mqttDropped.takeIf { mqtt != null && it > 0 },
            messagesTotal = total,
            nextMessageOffset = next,
            dns = e.dns?.let { d ->
                DnsDto(
                    name = d.question.name, type = dnsTypeName(d.question.type), server = d.server,
                    rcode = d.rcode?.let(::dnsRcodeName),
                    answers = d.answers.map { DnsAnswerDto(it.name, dnsTypeName(it.type), it.ttl, it.data) },
                )
            },
            udp = e.udp?.let { UdpDto(it.packetsUp, it.packetsDown, it.dropped) },
            appReason = e.uidReason?.name,
            note = e.note,
            bodiesDropped = s.bodyDropped,
        )
    }

    private fun mqttDto(index: Int, p: MqttPacket, limit: Int) = MqttPacketDto(
        index = index,
        type = p.type.name.uppercase(),
        outgoing = p.outgoing,
        atMs = p.at,
        topic = p.topic,
        qos = p.qos,
        retain = p.retain,
        packetId = p.packetId,
        payload = p.payload?.let { bodyDto(it, emptyList(), limit, raw = false) },
        reasonCode = p.reasonCode,
        reasonCodes = p.reasonCodes,
        subscriptions = p.subscriptions.map { it.filter },
        properties = p.properties,
        connect = p.connect?.let { c ->
            MqttConnectDto(
                protocol = c.protocolName, level = c.level, clientId = c.clientId, username = c.username,
                // Always hidden, whatever the settings say.
                password = c.password?.let { SecretMask.MASK },
                keepAlive = c.keepAlive, cleanStart = c.cleanStart, willTopic = c.willTopic,
            )
        },
        size = p.size,
    )

    private fun captureState(st: AgentCaptureState): Pair<String, String?> = if (st.starting) "starting" to null else when (val s = st.session) {
        SessionState.Starting -> "starting" to null
        is SessionState.Watching -> "watching" to null
        is SessionState.Off -> if (s.reason == null) "idle" to null else "stopped" to s.reason
        SessionState.StoppedOnPhone -> "stopped" to "Stopped on the phone (its notification or another VPN)."
        is SessionState.Failed -> "error" to s.message
    }

    private fun notices(st: AgentCaptureState): List<String> = buildList {
        when (st.companion) {
            CompanionStatus.Missing -> add("The companion app isn't installed. Ask the user to press Install in the Network tab.")
            CompanionStatus.Outdated -> add("Update the companion: ask the user to press Update in the Network tab.")
            CompanionStatus.Newer -> add("The companion is newer than Scrcpy Vwr. Ask the user to update Scrcpy Vwr.")
            else -> when (st.companionMismatch) {
                CompanionMismatch.Newer -> add("The companion is newer than Scrcpy Vwr. Ask the user to update Scrcpy Vwr.")
                CompanionMismatch.Older -> add("Update the companion: ask the user to press Update in the Network tab.")
                CompanionMismatch.Unknown ->
                    add("The companion doesn't match this Scrcpy Vwr. Ask the user to press Reinstall in the Network tab.")
                null -> Unit
            }
        }
        st.otherVpn?.let { add(waitingOnOtherVpn(it)) }
        if (st.privateDnsStrict) {
            add("The phone's Private DNS is set to a provider, so its DNS lookups show as encrypted connections.")
        }
        if (!st.tunnelAvailable) add(NetworkController.NO_TUNNEL)
        if (st.droppedBodies > 0) add("${st.droppedBodies} requests lost their bodies to stay under the memory limit.")
    }

    companion object {
        /** The notice while a start waits for the user to turn off another app's VPN. */
        fun waitingOnOtherVpn(name: String) =
            "Waiting for the user to confirm on the phone's mirror window: starting capture turns off $name's VPN."

        /** Most rows a page holds. */
        const val MAX_PAGE = 200

        /** Longest a wait lasts, in seconds. */
        const val MAX_WAIT_S = 120

        /** Most WS or MQTT messages one `get_request` returns. */
        const val MAX_MESSAGES = 500

        /** About how big one result may get, in characters (~1 MB). */
        const val MAX_RESULT_CHARS = 1_000_000

        /** Bytes of a raw TCP or UDP capture shown as hex. */
        const val HEX_BYTES = 4 * 1024

        private const val MAX_URL_CHARS = 4_096
        private const val ROW_CHARS = 400

        /** A cursor: the controller's epoch and the seq the next page goes below. */
        private fun cursorOf(epoch: Long, seq: Long) = "c$epoch.$seq"

        private fun parseCursor(c: String): Pair<Long, Long>? {
            if (!c.startsWith("c")) return null
            val epoch = c.substring(1).substringBefore('.', "").toLongOrNull() ?: return null
            val seq = c.substringAfter('.', "").toLongOrNull() ?: return null
            return epoch to seq
        }

        /** Whether a waiter may see [e] yet: finished, or a flow that may stay open for long. */
        private fun ready(e: Exchange) = e.timing.totalMs != null || e.kind in NetworkController.LIVE_KINDS

        private fun modeName(m: CaptureMode) = if (m == CaptureMode.All) "all" else "picked"

        private fun companionName(c: CompanionStatus?) = c?.name?.lowercase() ?: "unknown"

        private fun kindName(k: Kind) = k.name.lowercase()

        /** Path and query (HTTP, websocket), MQTT topic, DNS name, else what follows the scheme. */
        private fun targetOf(e: Exchange, maskedUrl: String): String = when (e.kind) {
            Kind.Http, Kind.WebSocket -> {
                val rest = maskedUrl.substringAfter("://", maskedUrl)
                val slash = rest.indexOf('/')
                if (slash < 0) "/" else rest.substring(slash)
            }
            Kind.Mqtt -> e.mqttTopic ?: e.host
            Kind.Dns -> e.dns?.question?.name ?: e.host
            else -> maskedUrl.substringAfter("://", maskedUrl)
        }

        private fun BodyDto.chars() = (text?.length ?: 0) + (base64?.length ?: 0) + (hex?.length ?: 0)

        private fun List<Pair<String, String>>.header(name: String) =
            firstOrNull { it.first.equals(name, ignoreCase = true) }?.second

        private fun isBinaryType(t: String): Boolean =
            t.startsWith("image/") || t.startsWith("audio/") || t.startsWith("video/") ||
                t == "application/octet-stream" || t.contains("protobuf") || t == "application/zip" ||
                t == "application/pdf"

        private fun charsetOf(contentType: String?): Charset {
            val name = contentType?.split(';')?.drop(1)?.map { it.trim() }
                ?.firstOrNull { it.startsWith("charset=", ignoreCase = true) }?.substringAfter('=')?.trim()?.trim('"')
            return try {
                if (name != null) Charset.forName(name) else Charsets.UTF_8
            } catch (_: Exception) {
                Charsets.UTF_8
            }
        }

        private fun decodeStrict(bytes: ByteArray, len: Int, cs: Charset): String? = try {
            cs.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, 0, len)).toString()
                .takeIf { t -> t.none { (it < ' ' && it != '\t' && it != '\n' && it != '\r') || it == '\u007f' } }
        } catch (_: CharacterCodingException) {
            null
        }

        /** The first [limit] bytes of [bytes] (fewer when a character would be split) as text, or null when binary. */
        private fun textPrefix(bytes: ByteArray, limit: Int, cs: Charset): Pair<String, Int>? {
            val n = minOf(limit, bytes.size)
            for (drop in 0..(if (n < bytes.size) 3 else 0)) {
                if (drop > n) break
                decodeStrict(bytes, n - drop, cs)?.let { return it to n - drop }
            }
            return null
        }

        private fun moreNote(more: Long): String? = if (more > 0) "… $more more bytes not shown" else null

        /** [text] cut at [limit] UTF-8 bytes, with the note for what was cut. */
        private fun cutText(text: String, limit: Int): Pair<String, String?> {
            if (text.length * 3L <= limit) return text to null
            val bytes = text.toByteArray(Charsets.UTF_8)
            if (bytes.size <= limit) return text to null
            val (shown, n) = textPrefix(bytes, limit, Charsets.UTF_8) ?: (String(bytes, 0, limit, Charsets.UTF_8) to limit)
            return shown to moreNote((bytes.size - n).toLong())
        }

        /**
         * [tap] for an agent: decoded (gzip, deflate) when [headers] say so, as text in its charset (JSON pretty-printed
         * when it was captured whole and fits [limit]) or base64 when binary, cut at [limit] bytes. [raw] (a TCP or
         * UDP capture) adds its first [HEX_BYTES] as hex.
         */
        internal fun bodyDto(tap: BodyTap, headers: List<Pair<String, String>>, limit: Int, raw: Boolean): BodyDto {
            val type = headers.header("Content-Type")
            val t = type?.substringBefore(';')?.trim()?.lowercase().orEmpty()
            val kept = tap.bytes
            val notCaptured = (tap.total - kept.size).coerceAtLeast(0)
            val decoded = decodeForDisplay(kept, headers.header("Content-Encoding"))
            val bytes = decoded.bytes
            val undecoded = decoded.note != null && !decoded.truncated
            val cs = charsetOf(type)
            val hex = if (raw) bytes.take(HEX_BYTES).joinToString(" ") { "%02x".format(it) } else null
            if (!isBinaryType(t) && !undecoded) {
                if (notCaptured == 0L && !decoded.truncated && bytes.size <= 4 * limit) {
                    val whole = decodeStrict(bytes, bytes.size, cs)
                    val pretty = whole?.let(::parseJsonOrNull)?.let(::prettyJson)
                    if (pretty != null) {
                        val size = pretty.toByteArray(Charsets.UTF_8).size
                        if (size <= limit) return BodyDto(type, pretty, null, hex, false, true, tap.total, size, null)
                    }
                }
                val text = textPrefix(bytes, limit, cs)
                if (text != null) {
                    val (shown, n) = text
                    val more = bytes.size - n + notCaptured
                    return BodyDto(type, shown, null, hex, false, false, tap.total, n, moreNote(more))
                }
            }
            val n = minOf(limit, bytes.size)
            val base64 = Base64.getEncoder().encodeToString(bytes.copyOf(n))
            val notes = listOfNotNull(decoded.note.takeIf { undecoded }, moreNote(bytes.size - n + notCaptured))
            return BodyDto(type, null, base64, hex, true, false, tap.total, n, notes.joinToString(" · ").ifEmpty { null })
        }
    }
}
