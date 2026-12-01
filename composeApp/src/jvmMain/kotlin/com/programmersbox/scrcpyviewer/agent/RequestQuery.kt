package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.capture.Kind

/**
 * What an agent asks `list_requests` and `wait_for_request` for. Every field narrows; the defaults match everything.
 *
 * [apps]: packages the exchange is stored under (any of them). [text]: a case-insensitive search of the URL (with
 * secrets masked, so a search can't find a hidden token), host, MQTT topic and DNS name. [method]: exact, any case.
 * [statusMin]/[statusMax]: an HTTP status in range (an exchange without one never matches a range). [errorsOnly]: an
 * error, a status of 400 or more, or a DNS answer other than NOERROR. [sinceId]: ids after it. [sinceMs]: started at
 * or after this epoch time.
 */
data class RequestFilter(
    val apps: Set<String> = emptySet(),
    val kinds: Set<Kind> = emptySet(),
    val text: String? = null,
    val method: String? = null,
    val statusMin: Int? = null,
    val statusMax: Int? = null,
    val errorsOnly: Boolean = false,
    val sinceId: Long? = null,
    val sinceMs: Long? = null,
)

/** [RequestFilter] on [e] alone (no app check: [apps] needs the stored packages, see [matches] with them). */
fun RequestFilter.matches(e: Exchange): Boolean = matches(e, null, SecretMask(hide = true, extraNames = emptyList()))

/**
 * True when [e] stored under [pkgs] passes every field of the filter. [pkgs] null skips the app check. [mask] is the
 * one the agent's output uses, so text search sees what the agent would see.
 */
fun RequestFilter.matches(e: Exchange, pkgs: Set<String>?, mask: SecretMask): Boolean {
    if (apps.isNotEmpty() && pkgs != null && pkgs.none { it in apps }) return false
    if (kinds.isNotEmpty() && e.kind !in kinds) return false
    if (sinceId != null && e.id <= sinceId) return false
    if (sinceMs != null && e.startedAt < sinceMs) return false
    if (!method.isNullOrBlank() && !e.method.equals(method.trim(), ignoreCase = true)) return false
    if (statusMin != null || statusMax != null) {
        val s = e.status ?: return false
        if (statusMin != null && s < statusMin) return false
        if (statusMax != null && s > statusMax) return false
    }
    if (errorsOnly && !isError(e)) return false
    val q = text?.trim().orEmpty()
    if (q.isNotEmpty()) {
        val hay = listOfNotNull(mask.url(e.url), e.host, e.mqttTopic, e.dns?.question?.name)
        if (hay.none { it.contains(q, ignoreCase = true) }) return false
    }
    return true
}

/** An error, a status of 400 or more, or a DNS answer other than NOERROR. */
internal fun isError(e: Exchange): Boolean =
    e.error != null || (e.status ?: 0) >= 400 || (e.dns?.rcode ?: 0) != 0
