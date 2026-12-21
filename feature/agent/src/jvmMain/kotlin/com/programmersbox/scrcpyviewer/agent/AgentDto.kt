package com.programmersbox.scrcpyviewer.agent

import kotlinx.serialization.Serializable

/*
 * What the agent read tools return. Plain data, serializable as the tools' JSON; every string in them has been
 * through SecretMask already.
 */

/** A tool's answer: [Ok] with a value, or an [AgentError] for an expected failure (never thrown). */
sealed interface AgentResult<out T> {
    data class Ok<T>(val value: T) : AgentResult<T>
}

/** An expected failure, as plain words for the agent to act on or pass to the user. */
@Serializable
data class AgentError(val message: String) : AgentResult<Nothing>

/** One connected phone (or one with a mirror window open). */
@Serializable
data class DeviceDto(
    val serial: String,
    val name: String,
    val model: String?,
    val androidVersion: String?,
    /** The adb state: device, unauthorized, offline or other. */
    val adbState: String,
    val mirrorWindowOpen: Boolean,
    /** How the phone's scrcpy session runs: window or background; null (left out) when it has none. */
    val session: String? = null,
    /** idle, starting, watching, stopped or error; null without a mirror window. */
    val capture: String?,
    val captureMessage: String?,
    /** picked or all; null without a mirror window. */
    val mode: String?,
    val watchedApps: List<String>,
    /** missing, outdated, newer, current or unknown; null without a mirror window. */
    val companion: String?,
    val tunnelAvailable: Boolean?,
    /** Ids of the switches that are on (Settings › AI): what an agent may do. */
    val capabilities: List<String>,
    /** ask, window or background: where start_session runs a phone (Settings › AI). Ask the user only under ask. */
    val sessionMode: String,
)

@Serializable
data class CaptureStatusDto(
    val serial: String,
    val state: String,
    val message: String?,
    val mode: String,
    val watchedApps: List<String>,
    /** This tool's own watch list. */
    val yourApps: List<String>,
    val companion: String,
    val tunnelAvailable: Boolean,
    val countsByKind: Map<String, Int>,
    val stored: Int,
    val refusedFromOtherApps: Int,
    val bodiesDropped: Int,
    val notices: List<String>,
    /** The phone's network condition, Normal when none is on. */
    val conditions: ConditionDto? = null,
)

/**
 * A phone's network condition: [preset] (normal, slow_3g, fast_3g, lossy_wifi, offline, custom), its numbers (null
 * rates are unlimited), [scope] for offline (captured_apps or whole_phone), and [setBy] ("user" or "agent:<tool>").
 */
@Serializable
data class ConditionDto(
    val preset: String,
    val latencyMs: Int,
    val downKbps: Int?,
    val upKbps: Int?,
    val lossPercent: Int,
    val scope: String,
    val setBy: String,
) {
    companion object {
        fun of(s: com.programmersbox.scrcpyviewer.capture.ConditionState): ConditionDto {
            val c = s.condition
            return ConditionDto(
                preset = presetName(c.preset), latencyMs = c.latencyMs, downKbps = c.downKbps, upKbps = c.upKbps,
                lossPercent = c.lossPercent,
                scope = if (c.scope == com.programmersbox.scrcpyviewer.capture.OfflineScope.WholePhone) "whole_phone" else "captured_apps",
                setBy = when (val by = s.setBy) {
                    com.programmersbox.scrcpyviewer.capture.SetBy.User -> "user"
                    is com.programmersbox.scrcpyviewer.capture.SetBy.Agent -> "agent:${by.tool}"
                },
            )
        }
    }
}

/** The tools' name for [p]: slow_3g, lossy_wifi, … */
fun presetName(p: com.programmersbox.scrcpyviewer.capture.ConditionPreset): String = when (p) {
    com.programmersbox.scrcpyviewer.capture.ConditionPreset.Normal -> "normal"
    com.programmersbox.scrcpyviewer.capture.ConditionPreset.Slow3G -> "slow_3g"
    com.programmersbox.scrcpyviewer.capture.ConditionPreset.Fast3G -> "fast_3g"
    com.programmersbox.scrcpyviewer.capture.ConditionPreset.LossyWifi -> "lossy_wifi"
    com.programmersbox.scrcpyviewer.capture.ConditionPreset.Offline -> "offline"
    com.programmersbox.scrcpyviewer.capture.ConditionPreset.Custom -> "custom"
}

/** The preset a tool [name] means; null for an unknown name. */
fun presetOf(name: String): com.programmersbox.scrcpyviewer.capture.ConditionPreset? =
    com.programmersbox.scrcpyviewer.capture.ConditionPreset.entries.firstOrNull { presetName(it) == name }

@Serializable
data class AppSeenDto(val pkg: String, val label: String, val count: Int, val system: Boolean)

/** One row of `list_requests`. [target] is the path and query, the MQTT topic, the DNS name or host:port. */
@Serializable
data class RequestRowDto(
    val id: Long,
    val time: String,
    val startedAtMs: Long,
    val app: String?,
    val kind: String,
    val method: String,
    val host: String,
    val target: String,
    val url: String,
    val status: Int?,
    val durationMs: Long?,
    val bytesUp: Long,
    val bytesDown: Long,
    val error: String?,
    val pending: Boolean,
    /** Time the phone's network condition added; null when none did. */
    val addedMs: Long? = null,
)

/** A page of rows, newest first; pass [nextCursor] back for the next (older) page, null on the last. */
@Serializable
data class RequestPage(val rows: List<RequestRowDto>, val nextCursor: String?)

/** Parts of `get_request` an agent may ask for; null asks for all of them. */
enum class Part { Headers, Body, Timing, Messages }

@Serializable
data class HeaderDto(val name: String, val value: String)

/**
 * A body or raw capture. [text] when it reads as text (JSON pretty-printed when it fits), else [base64] with [binary]
 * true. [hex] holds the first bytes of a raw TCP or UDP capture. [totalBytes] is every byte seen, [shownBytes] what
 * [text] or [base64] hold, and [note] says "… N more bytes not shown" when that is less.
 */
@Serializable
data class BodyDto(
    val contentType: String?,
    val text: String?,
    val base64: String?,
    val hex: String? = null,
    val binary: Boolean,
    val json: Boolean,
    val totalBytes: Long,
    val shownBytes: Int,
    val note: String?,
)

@Serializable
data class TimingDto(val connectMs: Long?, val tlsMs: Long?, val ttfbMs: Long?, val totalMs: Long?, val addedMs: Long? = null)

@Serializable
data class WsMessageDto(
    val index: Int,
    val outgoing: Boolean,
    val opcode: Int,
    val text: String?,
    val size: Long,
    val atMs: Long,
    val note: String? = null,
)

@Serializable
data class MqttConnectDto(
    val protocol: String,
    val level: Int,
    val clientId: String,
    val username: String?,
    /** Always "•••" when one was sent. */
    val password: String?,
    val keepAlive: Int,
    val cleanStart: Boolean,
    val willTopic: String?,
)

@Serializable
data class MqttPacketDto(
    val index: Int,
    val type: String,
    val outgoing: Boolean,
    val atMs: Long,
    val topic: String? = null,
    val qos: Int? = null,
    val retain: Boolean? = null,
    val packetId: Int? = null,
    val payload: BodyDto? = null,
    val reasonCode: Int? = null,
    val reasonCodes: List<Int> = emptyList(),
    val subscriptions: List<String> = emptyList(),
    val properties: Map<String, String> = emptyMap(),
    val connect: MqttConnectDto? = null,
    val size: Long,
)

@Serializable
data class DnsAnswerDto(val name: String, val type: String, val ttl: Long, val data: String)

@Serializable
data class DnsDto(val name: String, val type: String, val server: String, val rcode: String?, val answers: List<DnsAnswerDto>)

@Serializable
data class UdpDto(val packetsUp: Long, val packetsDown: Long, val dropped: Long)

/**
 * `get_request`: the row plus the parts asked for. WS and MQTT messages are paged: [messagesTotal] in all, and
 * [nextMessageOffset] to pass back for more (null when none are left).
 */
@Serializable
data class RequestDetailDto(
    val row: RequestRowDto,
    val apps: List<String>,
    val requestHeaders: List<HeaderDto>? = null,
    val responseHeaders: List<HeaderDto>? = null,
    val requestBody: BodyDto? = null,
    val responseBody: BodyDto? = null,
    val timing: TimingDto? = null,
    val wsMessages: List<WsMessageDto>? = null,
    val mqttPackets: List<MqttPacketDto>? = null,
    val mqttDropped: Long? = null,
    val messagesTotal: Int? = null,
    val nextMessageOffset: Int? = null,
    val dns: DnsDto? = null,
    val udp: UdpDto? = null,
    /** Why the phone couldn't tie a full-tunnel flow to an app, or how it did. */
    val appReason: String? = null,
    val note: String? = null,
    val bodiesDropped: Boolean = false,
)

/** An export's text (`export_curl`, `export_mosquitto_pub`). */
@Serializable
data class ExportDto(val text: String)
