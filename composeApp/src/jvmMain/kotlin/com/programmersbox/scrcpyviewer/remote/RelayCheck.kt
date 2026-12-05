package com.programmersbox.scrcpyviewer.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.future.await
import kotlinx.coroutines.withTimeout
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

/** What [RelayCheck.check] found at an address. */
sealed interface RelayCheckResult {
    /** A relay answered its probe. */
    data object Ok : RelayCheckResult

    /** The address isn't an `https://` URL with a host; nothing was sent. */
    data object NotHttps : RelayCheckResult

    /** Nothing answered, or what answered isn't a relay; [message] says what happened, for logs. */
    data class Unreachable(val message: String) : RelayCheckResult
}

/** True when [url] (trimmed) is an `https://` address with a host, the only kind a custom relay may use. */
fun isHttpsRelayUrl(url: String): Boolean {
    val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
    return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrEmpty()
}

/**
 * Checks that a custom relay is an iroh relay before it is saved. Two probes, both of which must pass:
 *
 * - `<url>/ping` answers 200 (`RELAY_PROBE_RELATIVE_PATH` in iroh-relay's `http.rs`, served by `probe_handler`).
 * - The captive-portal endpoint `/generate_204` answers 204 and echoes the `X-Iroh-Challenge` request header as
 *   `X-Iroh-Response: response <challenge>` (`serve_no_content_handler` in iroh-relay's `server.rs`); deployed relays
 *   still use the older `X-Tailscale-Challenge` / `X-Tailscale-Response` pair, so both are sent and either echo
 *   counts. Only an iroh relay does this, so a host that answers 200 everywhere fails here.
 *
 * A relay with TLS serves `/generate_204` on plain HTTP only (port 80), and iroh's own captive-portal check asks
 * `http://<host>/generate_204`; a relay behind a TLS proxy serves it on its HTTPS side. Both are asked (see
 * [portalUrls]) and either echo counts. Redirects are never followed.
 */
class RelayCheck(
    // One shared client, built on the first check: every SettingsViewModel makes a RelayCheck, and each JDK
    // HttpClient keeps a selector thread alive until it's collected.
    private val clientOverride: HttpClient? = null,
    private val timeout: Duration = DEFAULT_TIMEOUT,
) {
    private val client: HttpClient get() = clientOverride ?: sharedClient

    /** Refuses anything but `https://`, then probes the relay. */
    suspend fun check(url: String): RelayCheckResult =
        if (!isHttpsRelayUrl(url)) RelayCheckResult.NotHttps else probe(url)

    /**
     * Sends both probes at once, all within [timeout]. Any scheme, so tests can use a local server: for an `http://`
     * [url] the portal is asked on that URL's own port.
     */
    internal suspend fun probe(url: String): RelayCheckResult = try {
        withTimeout(timeout) {
            coroutineScope {
                val portal = async { anyPortalEchoes(portalUrls(url)) }
                val pingFailure = ping(url)
                if (pingFailure != null) {
                    portal.cancel()
                    RelayCheckResult.Unreachable(pingFailure)
                } else {
                    portal.await()?.let { RelayCheckResult.Unreachable("Not an iroh relay: $it") } ?: RelayCheckResult.Ok
                }
            }
        }
    } catch (e: TimeoutCancellationException) {
        RelayCheckResult.Unreachable("No answer in $timeout")
    }

    /**
     * Asks every one of [portalUrls] at once; null as soon as one echoes (the others are cancelled, so a port 80 that
     * drops packets doesn't hold up a relay that answers on HTTPS), else every failure.
     */
    private suspend fun anyPortalEchoes(portalUrls: List<String>): String? {
        val failures = mutableListOf<String>()
        // Stops at the first echo (a null failure); with none, every failure is collected.
        channelFlow { portalUrls.forEach { u -> launch { send(portal(u)) } } }
            .onEach { failure -> failure?.let { failures += it } }
            .firstOrNull { it == null }
        return if (failures.size < portalUrls.size) null else failures.joinToString("; ")
    }

    /** GET `<url without trailing slash>/ping`; null when it answers 200, else what went wrong. */
    private suspend fun ping(url: String): String? =
        request(url.trim().trimEnd('/') + "/" + PROBE_PATH) { it.statusCode() == 200 }

    /** GET [portalUrl] with a fresh challenge; null when it answers 204 and echoes it, else what went wrong. */
    private suspend fun portal(portalUrl: String): String? {
        val challenge = newChallenge()
        val headers = CHALLENGE_HEADERS.map { it to challenge }
        // Header lookup in java.net.http is case-insensitive.
        return request(portalUrl, headers) { r ->
            r.statusCode() == 204 &&
                RESPONSE_HEADERS.any { r.headers().firstValue(it).orElse(null) == "response $challenge" }
        }
    }

    /** Sends a GET to [target]; null when [ok] accepts the answer, else a message for logs. Never times out itself. */
    private suspend fun request(
        target: String,
        headers: List<Pair<String, String>> = emptyList(),
        ok: (HttpResponse<Void>) -> Boolean,
    ): String? = try {
        val builder = HttpRequest.newBuilder(URI(target)).timeout(timeout.toJavaDuration()).GET()
        headers.forEach { (name, value) -> builder.header(name, value) }
        val response = client.sendAsync(builder.build(), HttpResponse.BodyHandlers.discarding()).await()
        if (ok(response)) null else "$target: HTTP ${response.statusCode()}"
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        "$target: " + (e.message?.takeIf { it.isNotBlank() } ?: e::class.simpleName ?: "Failed")
    }

    companion object {
        /** iroh-relay's probe path, relative to the relay URL. */
        const val PROBE_PATH = "ping"

        /** iroh-relay's captive-portal path, at the host's root. */
        const val PORTAL_PATH = "/generate_204"
        /**
         * Both header names are sent and either echo counts: iroh-relay's source uses the X-Iroh pair, but deployed
         * relays (the public n0 ones, checked 2026-12-05) still answer only the X-Tailscale pair.
         */
        val CHALLENGE_HEADERS = listOf("X-Iroh-Challenge", "X-Tailscale-Challenge")
        val RESPONSE_HEADERS = listOf("X-Iroh-Response", "X-Tailscale-Response")
        val DEFAULT_TIMEOUT = 5.seconds

        private val sharedClient: HttpClient by lazy {
            HttpClient.newBuilder()
                .connectTimeout(DEFAULT_TIMEOUT.toJavaDuration())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build()
        }

        /**
         * Where [url]'s relay serves [PORTAL_PATH]. For `https://`: plain `http://<host>/generate_204` first (what a
         * relay with TLS serves and what iroh asks), then the relay's own HTTPS origin (a relay behind a TLS proxy).
         * For any other scheme (tests): only that URL's own origin.
         */
        internal fun portalUrls(url: String): List<String> {
            val uri = URI(url.trim())
            val host = uri.host
            val origin = "${uri.scheme}://$host" + if (uri.port == -1) "" else ":${uri.port}"
            return if (uri.scheme.equals("https", ignoreCase = true)) {
                listOf("http://$host$PORTAL_PATH", "$origin$PORTAL_PATH").distinct()
            } else {
                listOf("$origin$PORTAL_PATH")
            }
        }

        /** A challenge in iroh-relay's allowed set (letters, digits, `.`, `-`, `_`; under 64 characters). */
        private fun newChallenge(): String =
            "scrcpyvwr-" + (1..16).map { CHALLENGE_CHARS.random() }.joinToString("")

        private const val CHALLENGE_CHARS = "abcdefghijklmnopqrstuvwxyz0123456789"
    }
}
