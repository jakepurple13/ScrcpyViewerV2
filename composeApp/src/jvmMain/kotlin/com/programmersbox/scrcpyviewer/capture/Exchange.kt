package com.programmersbox.scrcpyviewer.capture

/** What the proxy could see of an exchange. */
enum class Kind {
    /** An HTTP/1.1 request and response, read in full. */
    Http,

    /** An HTTP upgrade to websocket; [Exchange.wsMessages] holds its messages. */
    WebSocket,

    /** A blind tunnel: only the host, byte counts and timing are known. */
    Encrypted,
}

/**
 * Durations in milliseconds; null when the step did not happen for this exchange (for example [connectMs] and
 * [tlsMs] on the second request of a kept-alive connection) or has not happened yet.
 *
 * [connectMs] and [tlsMs] are the proxy's own TCP connect and TLS handshake toward the origin. [ttfbMs] runs from the
 * start of the exchange to the first response byte, [totalMs] to its end; [totalMs] is set once the exchange is over.
 */
data class Timing(val connectMs: Long?, val tlsMs: Long?, val ttfbMs: Long?, val totalMs: Long?)

/**
 * One captured request and response, websocket, or encrypted tunnel, as a snapshot.
 *
 * The proxy reports an exchange when it starts (status null) and again on each update, with the same [id]; the
 * last report has [Timing.totalMs] set. [requestBody] and [responseBody] are live taps that may still be growing
 * in earlier reports. [startedAt] is wall-clock epoch milliseconds. [bytesUp] and [bytesDown] count the bytes the
 * proxy forwarded to the origin and to the app, heads and framing included.
 */
data class Exchange(
    val id: Long,
    val uid: Int,
    val method: String,
    val url: String,
    val host: String,
    val status: Int?,
    val kind: Kind,
    val requestHeaders: List<Pair<String, String>>,
    val responseHeaders: List<Pair<String, String>>,
    val requestBody: BodyTap?,
    val responseBody: BodyTap?,
    val wsMessages: List<WsMessage>,
    val startedAt: Long,
    val timing: Timing,
    val bytesUp: Long,
    val bytesDown: Long,
    val error: String?,
)

/** Most websocket messages one exchange keeps; later ones are dropped from the capture (not from the connection). */
const val MaxWsMessages = 5_000

/**
 * Mutable state behind one [Exchange]. [emit] snapshots and reports it; emits for one exchange are serialized, so
 * the listener sees them in order even when both websocket directions report at once.
 */
internal class ExchangeRecorder(
    id: Long,
    uid: Int,
    method: String,
    url: String,
    host: String,
    kind: Kind,
    private val listener: (Exchange) -> Unit,
) {
    private val startNanos = System.nanoTime()

    @Volatile
    var finished = false
        private set

    private var snapshot = Exchange(
        id = id, uid = uid, method = method, url = url, host = host, status = null, kind = kind,
        requestHeaders = emptyList(), responseHeaders = emptyList(), requestBody = null, responseBody = null,
        wsMessages = emptyList(), startedAt = System.currentTimeMillis(), timing = Timing(null, null, null, null),
        bytesUp = 0, bytesDown = 0, error = null,
    )
    private val messages = ArrayList<WsMessage>()

    fun sinceStartMs(): Long = (System.nanoTime() - startNanos) / 1_000_000

    /** Applies [change] and reports the result. Ignored once [finish] has run. */
    fun update(change: (Exchange) -> Exchange) = synchronized(this) {
        if (finished) return
        snapshot = change(snapshot)
        report()
    }

    fun addMessage(m: WsMessage) = synchronized(this) {
        if (finished || messages.size >= MaxWsMessages) return
        messages += m
        snapshot = snapshot.copy(wsMessages = messages.toList())
        report()
    }

    /** Sets [Timing.totalMs] (and [error], unless one is already set) and reports for the last time. */
    fun finish(error: String? = null, change: (Exchange) -> Exchange = { it }) = synchronized(this) {
        if (finished) return
        val changed = change(snapshot)
        snapshot = changed.copy(
            error = changed.error ?: error,
            timing = changed.timing.copy(totalMs = sinceStartMs()),
        )
        finished = true
        report()
    }

    private fun report() {
        try {
            listener(snapshot)
        } catch (_: Throwable) {
            // A failing listener must not break the connection.
        }
    }
}
