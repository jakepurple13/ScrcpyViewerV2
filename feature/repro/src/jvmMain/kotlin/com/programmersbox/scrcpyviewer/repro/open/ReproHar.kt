package com.programmersbox.scrcpyviewer.repro.open

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.OffsetDateTime

/** One captured request of a repro, read back from its `network.har`. */
data class ReproRequest(
    val atMs: Long,
    val method: String,
    val url: String,
    /** Null when the request got no answer. */
    val status: Int?,
    val durationMs: Long?,
    /** No answer, or a 4xx or 5xx status. */
    val failed: Boolean,
    val requestHeaders: List<Pair<String, String>>,
    val responseHeaders: List<Pair<String, String>>,
    /** The response's text, when it was text. */
    val responseBody: String?,
)

/** The requests in a HAR written by the Network tab's export, in time order; entries it can't read are left out. */
fun readHar(json: String): List<ReproRequest> {
    val entries = runCatching { Json.parseToJsonElement(json).jsonObject["log"]?.jsonObject?.get("entries")?.jsonArray }.getOrNull()
        ?: return emptyList()
    return entries.mapNotNull { runCatching { request(it.jsonObject) }.getOrNull() }.sortedBy { it.atMs }
}

private fun request(e: JsonObject): ReproRequest {
    val req = e["request"]!!.jsonObject
    val res = e["response"]?.jsonObject
    val status = res?.get("status")?.jsonPrimitive?.intOrNull?.takeIf { it > 0 }
    val content = res?.get("content")?.jsonObject
    val body = content?.takeIf { it["encoding"] == null }?.get("text")?.jsonPrimitive?.contentOrNull
    return ReproRequest(
        atMs = OffsetDateTime.parse(e["startedDateTime"]!!.jsonPrimitive.content).toInstant().toEpochMilli(),
        method = req["method"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        url = req["url"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        status = status,
        durationMs = e["time"]?.jsonPrimitive?.longOrNull?.takeIf { it >= 0 },
        failed = status == null || status >= 400,
        requestHeaders = headers(req["headers"]),
        responseHeaders = headers(res?.get("headers")),
        responseBody = body,
    )
}

private fun headers(h: kotlinx.serialization.json.JsonElement?): List<Pair<String, String>> =
    (h as? JsonArray).orEmpty().mapNotNull {
        val o = it as? JsonObject ?: return@mapNotNull null
        (o["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null) to o["value"]?.jsonPrimitive?.contentOrNull.orEmpty()
    }
