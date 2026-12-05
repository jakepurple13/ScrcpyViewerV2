package com.programmersbox.scrcpyviewer.capture.remote

import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineStart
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

/** What linking needs that reads disk or loads native code: built once, off the main thread, by [CodeLinker]. */
class CodeLinkDeps(
    val transport: RemoteTransport,
    val deviceId: PeerId,
    val linked: LinkedComputers,
    val prefs: RemotePrefs,
)

/**
 * How long the device's Allow prompt waits. Shorter than the computer's 2 minutes (counted from the match code), so
 * the device gives up first and a late Allow is never stored here after the computer has stopped waiting.
 */
val DEVICE_ASK_TIMEOUT: Duration = 110.seconds

/**
 * Shows codes one after another until a computer links or [stop] (spec 5.4): each lives [lifetime] and takes one
 * attempt ([offerCode]). A computer that proves the code is shown to the owner; after Allow it is stored in
 * [CodeLinkDeps.linked], remote access is turned on in [CodeLinkDeps.prefs], and [onLinked] starts the service. An
 * unanswered prompt counts as Deny after [askTimeout]. [deps] and [hello] run off the caller's thread: on Android the
 * caller is the main thread. [offer] replaces [offerCode] in tests; it calls its `onBound` once the code works.
 */
class CodeLinker(
    private val deps: () -> CodeLinkDeps,
    /** Read off the caller's thread for each code (it may read a file). */
    private val relay: () -> RelayConfig,
    private val hello: () -> RemoteControl.Hello,
    private val onLinked: () -> Unit,
    private val codes: () -> PairingCode = PairingCode::random,
    private val clock: () -> Long = System::currentTimeMillis,
    private val adbReady: () -> Boolean = { adbListening() },
    private val lifetime: Duration = 2.minutes,
    private val askTimeout: Duration = DEVICE_ASK_TIMEOUT,
    private val offer: (suspend (PairingCode, onBound: () -> Unit, suspend (RemoteControl.Hello, String) -> Boolean) -> OfferResult)? = null,
) {
    private val _state = MutableStateFlow<CodeLinkState>(CodeLinkState.Idle)
    val state: StateFlow<CodeLinkState> = _state.asStateFlow()

    @Volatile private var job: Job? = null
    @Volatile private var pending: CompletableDeferred<Boolean>? = null
    private var built: CodeLinkDeps? = null

    /** Starts showing codes in [scope]; nothing while it already runs. */
    @Synchronized
    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        val started = scope.launch(start = CoroutineStart.LAZY) {
            try {
                run()
            } catch (e: CancellationException) {
                // The scope ended without stop() (the screen went away): a code or prompt left up would be dead.
                ended(coroutineContext[Job])
                throw e
            } catch (e: Throwable) {
                // The screens' scope has no handler, so anything escaping would crash the app: a native library that
                // won't load, a full disk, Argon2's 64 MiB on a small heap. The card shows the failure instead.
                failed(coroutineContext[Job], e)
            }
        }
        job = started
        started.start()
    }

    @Synchronized
    private fun ended(which: Job?) {
        if (job !== which) return
        job = null
        pending = null
        _state.value = CodeLinkState.Idle
    }

    @Synchronized
    private fun failed(which: Job?, e: Throwable) {
        if (job !== which) return
        pending = null
        _state.value = CodeLinkState.Unavailable("Couldn't start linking: ${e.message ?: e::class.simpleName}. Try again.")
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
        val d = withContext(Dispatchers.IO) { synchronized(this@CodeLinker) { built ?: deps().also { built = it } } }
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
            var bound = false
            val show = {
                bound = true
                _state.value = CodeLinkState.Showing(code, clock() + lifetime.inWholeMilliseconds, ready, note)
            }
            val approve: suspend (RemoteControl.Hello, String) -> Boolean = { desktop, match ->
                asked = desktop.name
                val answer = CompletableDeferred<Boolean>().also { pending = it }
                _state.value = CodeLinkState.Asking(desktop.name, match)
                try {
                    val allowed = withTimeoutOrNull(askTimeout) { answer.await() }
                    if (allowed == null) unanswered = true
                    allowed ?: false
                } finally {
                    pending = null
                }
            }
            val result = try {
                if (offer != null) offer(code, show, approve)
                else offerCode(d.transport, withContext(Dispatchers.IO) { relay() }, keys!!, deviceHello!!, d.deviceId, approve, lifetime, onBound = show)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (!bound) {
                    _state.value = CodeLinkState.Unavailable(
                        "Couldn't start linking: ${e.message ?: "no connection"}. Check the connection, then try again.",
                    )
                    return
                }
                // The code was up and a computer's link broke: that code is spent, so show the next one.
                note = "Lost the connection to the computer. Here is a new code."
                continue
            }
            note = when (result) {
                is OfferResult.Linked -> {
                    withContext(Dispatchers.IO) {
                        d.linked.add(result.desktopId, result.desktop.name, LinkVia.Code)
                        d.prefs.enabled = true
                        onLinked()
                    }
                    _state.value = CodeLinkState.Linked(result.desktop.name)
                    return
                }
                OfferResult.WrongCode -> "That code was typed wrong on the computer. Here is a new one."
                OfferResult.Declined ->
                    if (unanswered) "$asked stopped waiting. Here is a new code." else "You denied $asked. Here is a new code."
                OfferResult.Abandoned -> "${asked ?: "The computer"} stopped waiting. Here is a new code."
                OfferResult.Expired -> null
            }
        }
    }
}
