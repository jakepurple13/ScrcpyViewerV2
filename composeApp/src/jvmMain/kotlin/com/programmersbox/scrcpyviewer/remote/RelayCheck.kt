package com.programmersbox.scrcpyviewer.remote

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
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
 * Checks that a custom relay answers before it is saved. An iroh relay serves its probe at `ping` under its URL
 * (`RELAY_PROBE_RELATIVE_PATH` in iroh-relay's `http.rs`) and answers it with 200 and an empty body, so a GET of
 * `<url>/ping` that returns 200 means a relay is there. Anything else, including a redirect, is [RelayCheckResult.Unreachable].
 */
class RelayCheck(
    private val client: HttpClient = HttpClient.newBuilder()
        .connectTimeout(DEFAULT_TIMEOUT.toJavaDuration())
        .followRedirects(HttpClient.Redirect.NEVER)
        .build(),
    private val timeout: Duration = DEFAULT_TIMEOUT,
) {
    /** Refuses anything but `https://`, then probes the relay. */
    suspend fun check(url: String): RelayCheckResult =
        if (!isHttpsRelayUrl(url)) RelayCheckResult.NotHttps else ping(url)

    /** GET `<url without trailing slash>/ping`; 200 is [RelayCheckResult.Ok]. Any scheme, so tests can use a local server. */
    internal suspend fun ping(url: String): RelayCheckResult {
        val probe = url.trim().trimEnd('/') + "/" + PROBE_PATH
        return try {
            val request = HttpRequest.newBuilder(URI(probe)).timeout(timeout.toJavaDuration()).GET().build()
            val status = withTimeout(timeout) {
                client.sendAsync(request, HttpResponse.BodyHandlers.discarding()).await().statusCode()
            }
            if (status == 200) RelayCheckResult.Ok else RelayCheckResult.Unreachable("HTTP $status")
        } catch (e: TimeoutCancellationException) {
            RelayCheckResult.Unreachable("No answer in $timeout")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            RelayCheckResult.Unreachable(e.message?.takeIf { it.isNotBlank() } ?: e::class.simpleName ?: "Failed")
        }
    }

    companion object {
        /** iroh-relay's probe path, relative to the relay URL. */
        const val PROBE_PATH = "ping"
        val DEFAULT_TIMEOUT = 5.seconds
    }
}
