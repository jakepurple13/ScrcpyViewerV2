package com.programmersbox.scrcpyviewer.capture.remote.restore

import com.programmersbox.scrcpyviewer.capture.remote.RemotePrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The companion as an adb client of its own device, with its own key. Every call may block on the network. */
interface SelfAdb {
    /** This device's own `_adb-tls-pairing._tcp` port (only while Settings shows the pairing code), or null. */
    suspend fun pairingPort(): Int?

    /** This device's own `_adb-tls-connect._tcp` port (while Wireless debugging is on), or null. */
    suspend fun connectPort(): Int?

    /** Pairs the companion's key with the code Wireless debugging shows; false on a wrong code or a closed port. */
    suspend fun pair(port: Int, code: String): Boolean

    /**
     * Asks adbd, over the Wireless debugging connect port, to listen on [port] too. Its reply means nothing: the caller
     * checks [adbListening]. @throws AdbNotPaired when adbd rejects the companion's key; anything else is a failure.
     */
    suspend fun tcpip(port: Int)

    /**
     * Asks adbd to leave network mode (`usb:`), so 5555 stops listening. Its reply means nothing: the caller checks
     * [adbListening]. @throws AdbNotPaired when adbd rejects the companion's key; anything else is a failure.
     */
    suspend fun usb()

    /** Whether adbd listens on 5555. */
    suspend fun adbListening(): Boolean
}

/** adbd no longer trusts the companion's key (the owner revoked authorizations, or the pairing was never made). */
class AdbNotPaired : Exception("This device no longer trusts the companion's adb key")

/** Where a "Turn on remote debugging" run stands. */
sealed interface TurnOnState {
    data object Idle : TurnOnState
    data object WaitingForWirelessDebugging : TurnOnState
    /** Waiting for the pairing code from the notification; [problem] says why the last code failed. */
    data class WaitingForCode(val problem: String? = null) : TurnOnState
    data object TurningOn : TurnOnState
    data object On : TurnOnState
    data class Failed(val message: String) : TurnOnState
    /** Android 10 and older have no Wireless debugging. */
    data object Unsupported : TurnOnState
}

internal const val TURN_ON_WRONG_CODE =
    "That code didn't work. Check Wireless debugging still shows it, and type it again."
internal const val TURN_ON_NO_WIRELESS_DEBUGGING =
    "Wireless debugging didn't turn on. Check it's on and you're on Wi-Fi, then try again."
internal const val TURN_ON_NO_CODE = "No pairing code came in. Tap Turn on remote debugging to try again."
internal const val TURN_ON_DIDNT_TURN_ON = "Remote debugging didn't turn on. Try again."

/**
 * Turns on network adb (port 5555) with no cable, once, when the owner taps "Turn on remote debugging". Nothing here
 * runs by itself: no boot hook, no setting writes beyond [RemotePrefs.adbPaired].
 *
 * The run: 5555 already listens → [TurnOnState.On]; Android 10 or older → [TurnOnState.Unsupported]; otherwise poll
 * [SelfAdb.connectPort] every [poll] until Wireless debugging is on, giving up after [giveUpAfter]. Not paired yet →
 * [TurnOnState.WaitingForCode] until [code] pairs; then `tcpip(5555)`, and only [SelfAdb.adbListening] within
 * [listenFor] decides [TurnOnState.On]. A key adbd rejects clears [RemotePrefs.adbPaired] and asks for a code again.
 *
 * WaitingForCode times out too, after [codeGiveUpAfter] without a code (each code tried restarts the wait): the
 * pairing code in Settings is only good while its dialog is open, so a run left waiting for longer is stale, and the
 * notification shouldn't wait forever.
 *
 * Every [SelfAdb] call runs in [scope]: give it a background dispatcher (Dispatchers.IO on Android).
 */
class AdbTurnOn(
    private val adb: SelfAdb,
    private val prefs: RemotePrefs,
    private val sdk: Int,
    private val scope: CoroutineScope,
    private val poll: Duration = 2.seconds,
    private val giveUpAfter: Duration = 2.minutes,
    private val codeGiveUpAfter: Duration = 10.minutes,
    private val listenFor: Duration = 10.seconds,
) {
    private val lock = Any()
    private val _state = MutableStateFlow<TurnOnState>(TurnOnState.Idle)
    val state: StateFlow<TurnOnState> = _state.asStateFlow()
    private var job: Job? = null
    private val codes = Channel<String>(Channel.CONFLATED)

    /** Starts a run; a no-op while one is running. */
    fun start() {
        synchronized(lock) {
            if (job?.isActive == true) return
            codes.tryReceive() // a code typed for an earlier run
            job = scope.launch { runToEnd() }
        }
    }

    /** Stops the run: no more polling, and no pref writes after this returns. */
    fun cancel() {
        synchronized(lock) {
            job?.cancel()
            job = null
            _state.value = TurnOnState.Idle
        }
    }

    /**
     * Turn off's half for adb: when the companion paired once ([RemotePrefs.adbPaired]) and 5555 listens, stops any
     * run and asks adbd to leave network mode ([SelfAdb.usb]). Never trusts the reply: true only once 5555 stops
     * listening within [listenFor] (or wasn't listening). Not paired: nothing is sent, false (network adb stays on
     * until a restart, as the card says). Never throws, so a failure can't hold up Turn off. Call it off the main
     * thread ([closeNetworkAdbLater]).
     */
    suspend fun closeNetworkAdb(): Boolean {
        cancel()
        if (!prefs.adbPaired) return false
        if (!listening()) return true
        attempt { adb.usb() }
        return withTimeoutOrNull(listenFor) {
            while (listening()) delay(poll)
            true
        } ?: !listening()
    }

    /** [closeNetworkAdb] on this run's background scope; [done] gets whether 5555 stopped. */
    fun closeNetworkAdbLater(done: (Boolean) -> Unit = {}) {
        scope.launch { done(closeNetworkAdb()) }
    }

    /** The pairing code the owner typed into the notification. Ignored unless a code is awaited. */
    fun code(code: String) {
        if (_state.value is TurnOnState.WaitingForCode) codes.trySend(code)
    }

    /** Runs [block] only if this run wasn't cancelled; under [lock], so [cancel] can't slip in between. */
    private suspend fun <T> ifActive(block: () -> T): T {
        val context = currentCoroutineContext()
        return synchronized(lock) {
            context.ensureActive()
            block()
        }
    }

    private suspend fun set(state: TurnOnState) = ifActive { _state.value = state }

    /** [run], ending in Failed when anything unexpected throws, so the state never sticks mid-run. */
    private suspend fun runToEnd() {
        val failure = attempt { run() } ?: return
        set(TurnOnState.Failed(TURN_ON_DIDNT_TURN_ON))
    }

    private suspend fun listening(): Boolean = probe(false) { adb.adbListening() }

    private suspend fun run() {
        if (listening()) return set(TurnOnState.On)
        if (sdk < 30) return set(TurnOnState.Unsupported)
        set(TurnOnState.WaitingForWirelessDebugging)
        withTimeoutOrNull(giveUpAfter) {
            while (probe(null) { adb.connectPort() } == null) delay(poll)
        } ?: return set(TurnOnState.Failed(TURN_ON_NO_WIRELESS_DEBUGGING))
        while (true) {
            if (!prefs.adbPaired && !pairByCode()) return
            set(TurnOnState.TurningOn)
            val failure = attempt { adb.tcpip(5555) }
            if (failure is AdbNotPaired && !listening()) {
                ifActive { prefs.adbPaired = false }
                continue
            }
            // Never trust tcpip's reply (or its exception): only a listening 5555 counts.
            val listening = withTimeoutOrNull(listenFor) {
                while (!listening()) delay(poll)
                true
            } ?: listening()
            return set(if (listening) TurnOnState.On else TurnOnState.Failed(TURN_ON_DIDNT_TURN_ON))
        }
    }

    /** Waits for codes until one pairs (true), or none comes within [codeGiveUpAfter] (false, run Failed). */
    private suspend fun pairByCode(): Boolean {
        codes.tryReceive() // a code sent while the last one was being tried
        set(TurnOnState.WaitingForCode(null))
        while (true) {
            val code = withTimeoutOrNull(codeGiveUpAfter) { codes.receive() }?.trim()
            if (code == null) {
                set(TurnOnState.Failed(TURN_ON_NO_CODE))
                return false
            }
            val port = if (code.isEmpty()) null else probe(null) { adb.pairingPort() }
            var paired = false
            if (port != null) attempt { paired = adb.pair(port, code) }
            codes.tryReceive() // a second tap of the same code
            if (paired) {
                ifActive { prefs.adbPaired = true }
                return true
            }
            set(TurnOnState.WaitingForCode(TURN_ON_WRONG_CODE))
        }
    }

    /**
     * Runs [block]; returns what it threw (null when it returned). Cancellation of this run (or of an enclosing
     * timeout here) goes through; a foreign [CancellationException], such as a timeout inside a [SelfAdb] call, is an
     * ordinary failure.
     */
    private suspend fun attempt(block: suspend () -> Unit): Throwable? = try {
        block()
        null
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive()
        e
    } catch (e: Exception) {
        e
    }

    /** A [SelfAdb] probe; a throw counts as no answer ([default]). */
    private suspend fun <T> probe(default: T, block: suspend () -> T): T {
        var answer = default
        attempt { answer = block() }
        return answer
    }
}
