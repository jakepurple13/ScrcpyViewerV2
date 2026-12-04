package com.programmersbox.scrcpyviewer.capture.remote

import com.programmersbox.scrcpyviewer.remote.OfferResult
import com.programmersbox.scrcpyviewer.remote.PairingCode
import com.programmersbox.scrcpyviewer.remote.PeerId
import com.programmersbox.scrcpyviewer.remote.RelayConfig
import com.programmersbox.scrcpyviewer.remote.RemoteControl
import com.programmersbox.scrcpyviewer.remote.RemoteTransport
import com.programmersbox.scrcpyviewer.remote.deriveKeys
import com.programmersbox.scrcpyviewer.remote.offerCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** Where linking a computer with a code is, on the device (spec 5.4). */
sealed interface CodeLinkState {
    data object Idle : CodeLinkState

    /**
     * [code] is up until [expiresAt]. [adbReady] false: remote debugging is off, so the computer can link but not reach
     * adb yet. [note] says why this is a new code (wrong code, owner said no, no answer); null for the first one.
     */
    data class Showing(val code: PairingCode, val expiresAt: Long, val adbReady: Boolean, val note: String? = null) : CodeLinkState

    /** A computer proved the code: the owner checks [matchCode] against its screen and answers with [CodeLinker.answer]. */
    data class Asking(val computer: String, val matchCode: String) : CodeLinkState

    data class Linked(val computer: String) : CodeLinkState
    data class Unavailable(val message: String) : CodeLinkState
}

/**
 * Shows codes one after another until a computer links or [stop] (spec 5.4): each lives [lifetime] and takes one
 * attempt ([offerCode]). A computer that proves the code is shown to the owner; after Allow it is stored in [linked],
 * remote access is turned on in [prefs], and [onLinked] starts the service. An unanswered prompt counts as Deny after
 * [askTimeout], about when the computer stops waiting. [offer] replaces [offerCode] in tests.
 */
class CodeLinker(
    private val transport: RemoteTransport,
    private val relay: RelayConfig,
    private val deviceId: PeerId,
    private val linked: LinkedComputers,
    private val prefs: RemotePrefs,
    private val hello: () -> RemoteControl.Hello,
    private val onLinked: () -> Unit,
    private val codes: () -> PairingCode = PairingCode::random,
    private val clock: () -> Long = System::currentTimeMillis,
    private val adbReady: () -> Boolean = { adbListening() },
    private val lifetime: Duration = 2.minutes,
    private val askTimeout: Duration = 2.minutes,
    private val offer: (suspend (PairingCode, suspend (RemoteControl.Hello, String) -> Boolean) -> OfferResult)? = null,
) {
    private val _state = MutableStateFlow<CodeLinkState>(CodeLinkState.Idle)
    val state: StateFlow<CodeLinkState> = _state.asStateFlow()

    @Volatile private var job: Job? = null
    @Volatile private var pending: CompletableDeferred<Boolean>? = null

    /** Starts showing codes in [scope]; nothing while it already runs. */
    @Synchronized
    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch { run() }
    }

    /** The owner's answer to the Allow prompt; ignored unless [CodeLinkState.Asking]. */
    fun answer(allow: Boolean) {
        pending?.complete(allow)
    }

    /** Ends the current code and goes back to [CodeLinkState.Idle]. */
    @Synchronized
    fun stop() {
        job?.cancel()
        job = null
        pending = null
        _state.value = CodeLinkState.Idle
    }

    private suspend fun run() {
        var note: String? = null
        while (true) {
            val code = codes()
            // Both probe adb's socket: never on the caller's thread, which on Android is the main one.
            val ready = withContext(Dispatchers.IO) { adbReady() }
            val deviceHello = if (offer == null) withContext(Dispatchers.IO) { hello() } else null
            // The slow KDF runs before the code shows, so its endpoint is up by the time anyone can type it.
            val keys = if (offer == null) withContext(Dispatchers.Default) { code.deriveKeys() } else null
            var asked: String? = null
            var unanswered = false
            val approve: suspend (RemoteControl.Hello, String) -> Boolean = { desktop, match ->
                    asked = desktop.name
                    val answer = CompletableDeferred<Boolean>().also { pending = it }
                    _state.value = CodeLinkState.Asking(desktop.name, match)
                    val allowed = withTimeoutOrNull(askTimeout) { answer.await() }
                    pending = null
                    if (allowed == null) unanswered = true
                    allowed ?: false
                }
            val result = try {
                if (offer != null) {
                    _state.value = CodeLinkState.Showing(code, clock() + lifetime.inWholeMilliseconds, ready, note)
                    offer(code, approve)
                } else {
                    offerCode(transport, relay, keys!!, deviceHello!!, deviceId, approve, lifetime, onBound = {
                        _state.value = CodeLinkState.Showing(code, clock() + lifetime.inWholeMilliseconds, ready, note)
                    })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                _state.value = CodeLinkState.Unavailable(
                    "Couldn't start linking: ${e.message ?: "no connection"}. Check the connection, then try again.",
                )
                return
            }
            note = when (result) {
                is OfferResult.Linked -> {
                    linked.add(result.desktopId, result.desktop.name, LinkVia.Code)
                    prefs.enabled = true
                    onLinked()
                    _state.value = CodeLinkState.Linked(result.desktop.name)
                    return
                }
                OfferResult.WrongCode -> "That code was typed wrong on the computer. Here is a new one."
                OfferResult.Declined ->
                    if (unanswered) "$asked stopped waiting. Here is a new code." else "You denied $asked. Here is a new code."
                OfferResult.Expired -> null
            }
        }
    }
}
