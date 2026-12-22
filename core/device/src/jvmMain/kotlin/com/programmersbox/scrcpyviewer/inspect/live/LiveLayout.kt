package com.programmersbox.scrcpyviewer.inspect.live

import com.programmersbox.scrcpyviewer.capture.protocol.LAYOUT_SOCKET
import com.programmersbox.scrcpyviewer.capture.protocol.LayoutMessage
import com.programmersbox.scrcpyviewer.capture.protocol.readLayout
import com.programmersbox.scrcpyviewer.capture.protocol.writeLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** The longest a read waits on live layout before the caller falls back to `uiautomator dump`. */
const val LIVE_READ_TIMEOUT_MS = 3_000L

/** How long the phone has to say Hello on a new connection. */
const val LIVE_HELLO_TIMEOUT_MS = 3_000L

/** [LiveLayout.probeSoon] probes a phone at most this often. */
const val LIVE_PROBE_GAP_MS = 10_000L

/** How long quitting waits for adb to remove the forwards. */
private const val SHUTDOWN_TIMEOUT_MS = 2_000L

/**
 * The companion's live layout service, one connection per phone (adb forward to `scrcpyvwr_layout`), kept for as long
 * as adb sees the phone. Reads are matched to answers by id, so readers on one phone never get each other's screens.
 * Every failure here gives null and the caller reads the old way.
 */
/** How long [LiveLayout.reconnectSoon] waits after a snapshot before probing: uiautomator unbinds our service while it reads. */
const val LIVE_RECONNECT_DELAY_MS = 1_000L

/** Turn on checks this often whether the service it just turned on answers. */
internal const val LIVE_TURN_ON_POLL_MS = 100L

class LiveLayout(
    private val adb: LiveLayoutAdb,
    private val scope: CoroutineScope,
    private val computer: () -> String,
    private val offOnDisconnect: () -> Boolean,
    private val appVersion: String,
    private val companion: CompanionSetup? = null,
    private val connect: (port: Int) -> Socket = { Socket(InetAddress.getLoopbackAddress(), it) },
    private val readTimeoutMs: Long = LIVE_READ_TIMEOUT_MS,
    private val helloTimeoutMs: Long = LIVE_HELLO_TIMEOUT_MS,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    /** [gen] is the phone's close() count when it opened: a close since then means it was closed on purpose. */
    private class Conn(val serial: String, val port: Int, val socket: Socket, val gen: Long) {
        /** True on the phone's Hello, false when the connection ends first (no service: adb closes at once). */
        val hello = CompletableDeferred<Boolean>()
        val pending = ConcurrentHashMap<Long, CompletableDeferred<LayoutMessage?>>()
        val closed = AtomicBoolean(false)
        val out = socket.getOutputStream()
    }

    private val conns = ConcurrentHashMap<String, Conn>()
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val changeFlows = ConcurrentHashMap<String, MutableSharedFlow<Long>>()
    private val ids = AtomicLong()
    private val lastProbe = ConcurrentHashMap<String, Long>()

    /** Bumped by close(): a probe that began earlier doesn't install its connection. Guarded with [conns] by [gate]. */
    private val generations = ConcurrentHashMap<String, Long>()
    private val gate = Any()

    /** Phones whose connection was lost while current; [reconnectSoon] brings them back. Not ones closed on purpose. */
    private val lost: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Tests only: runs inside drop() between taking the connection out and marking it lost. */
    @Volatile internal var closeRaceHook: (() -> Unit)? = null

    internal fun isLost(serial: String): Boolean = serial in lost
    private val _states = MutableStateFlow<Map<String, LiveState>>(emptyMap())
    val states: StateFlow<Map<String, LiveState>> = _states.asStateFlow()

    fun state(serial: String): LiveState = _states.value[serial] ?: LiveState.Off

    internal fun setState(serial: String, s: LiveState) = _states.update { it + (serial to s) }

    /** Screen-change notices from [serial]'s phone (its clock, ms), while connected. */
    fun changes(serial: String): Flow<Long> = changeFlow(serial)

    private fun changeFlow(serial: String) = changeFlows.getOrPut(serial) {
        MutableSharedFlow(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    }

    /** Connects to [serial]'s service if it's on: true (state On) when it answers Hello in time. */
    suspend fun probe(serial: String): Boolean {
        // A close() after this point wins: the connection this probe makes is dropped, not installed.
        val gen = generations[serial] ?: 0L
        return locks.getOrPut(serial) { Mutex() }.withLock { probeLocked(serial, gen) }
    }

    private suspend fun probeLocked(serial: String, gen: Long): Boolean {
        conns[serial]?.let {
            if (!it.closed.get()) {
                // Connected: a state another caller left behind (a cancelled turn on) is put right.
                if (state(serial) !is LiveState.On) setState(serial, LiveState.On(lastReadMs = null, reads = 0))
                return true
            }
        }
        // Any app can hold the socket name while our service is off: only trust it when the phone lists our service.
        val listed = runCatching { adb.shell(serial, "settings get secure enabled_accessibility_services") }.getOrNull()
        if (!hasLayoutService(listed)) {
            // Read, and not listed: the service was turned off on the phone. Stop reconnecting.
            if (listed != null) lost.remove(serial)
            return false
        }
        val port = adb.forward(serial, LAYOUT_SOCKET) ?: return false
        // Until a Conn owns them, a cancel must close the socket and remove the forward. A cancelled withContext throws
        // its result away, so the socket is kept here as soon as it opens.
        val opened = java.util.concurrent.atomic.AtomicReference<Socket?>()
        val conn = try {
            val socket = withContext(Dispatchers.IO) { runCatching { connect(port) }.getOrNull()?.also(opened::set) }
            socket?.let { Conn(serial, port, it, gen) }
        } finally {
            if (opened.get() == null || kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]?.isCancelled == true) {
                runCatching { opened.get()?.close() }
                withContext(kotlinx.coroutines.NonCancellable) { adb.removeForward(serial, port) }
            }
        }
        if (conn == null) return false
        scope.launch(Dispatchers.IO) { readLoop(conn) }
        val ok = try {
            val name = withContext(Dispatchers.IO) { computer() }
            write(conn, LayoutMessage.Hello(appVersion, name, offOnDisconnect())) &&
                withTimeoutOrNull(helloTimeoutMs) { conn.hello.await() } == true
        } catch (e: CancellationException) {
            drop(conn)
            throw e
        }
        val installed = ok && synchronized(gate) {
            ((generations[serial] ?: 0L) == gen).also { current ->
                if (current) {
                    conns[serial] = conn
                    setState(serial, LiveState.On(lastReadMs = null, reads = 0))
                }
            }
        }
        if (!installed) drop(conn) else lost.remove(serial)
        return installed
    }

    /**
     * True at once when [serial] is On; otherwise probes, at most once per [LIVE_PROBE_GAP_MS] per phone (Inspect
     * opening, a mirror window opening), and false inside the gap.
     */
    suspend fun probeSoon(serial: String): Boolean {
        if (state(serial) is LiveState.On && conns[serial]?.closed?.get() == false) return true
        val now = clock()
        val last = lastProbe[serial]
        if (last != null && now - last < LIVE_PROBE_GAP_MS) return false
        lastProbe[serial] = now
        return probe(serial)
    }

    /**
     * A read couldn't use live and has finished its snapshot: if [serial]'s connection was lost (not closed on purpose), probe again in the
     * background, at most once per [LIVE_PROBE_GAP_MS]. Returns at once; the read never waits on it.
     */
    fun reconnectSoon(serial: String) {
        if (serial !in lost || state(serial) is LiveState.On) return
        scope.launch {
            // Called after a uiautomator read: it suppresses accessibility services while it runs, so give ours a
            // moment to bind again, or the new connection is dropped as soon as it opens.
            delay(LIVE_RECONNECT_DELAY_MS)
            runCatching { probeSoon(serial) }
        }
    }

    /** Sends [serial]'s phone a fresh Hello, so a changed "turn off when this phone disconnects" reaches it. */
    suspend fun sendOffOnDisconnect(serial: String): Boolean {
        val conn = conns[serial]?.takeUnless { it.closed.get() } ?: return false
        val name = withContext(Dispatchers.IO) { computer() }
        return write(conn, LayoutMessage.Hello(appVersion, name, offOnDisconnect()))
    }

    /** [serial]'s screen from live layout, or null: not on, a failed read, no answer in time, a lost connection. */
    suspend fun dump(serial: String): String? {
        if (state(serial) !is LiveState.On) return null
        val conn = conns[serial]?.takeUnless { it.closed.get() } ?: return null
        val id = ids.incrementAndGet()
        val answer = CompletableDeferred<LayoutMessage?>()
        conn.pending[id] = answer
        val start = System.nanoTime()
        try {
            if (!write(conn, LayoutMessage.Dump(id))) return null
            val m = withTimeoutOrNull(readTimeoutMs) { answer.await() }
            if (m == null && !conn.closed.get()) {
                // A reader that stops answering would add its timeout to every later read: let them fall back at once.
                drop(conn)
                return null
            }
            if (m !is LayoutMessage.DumpResult) return null
            val ms = (System.nanoTime() - start) / 1_000_000
            _states.update { all ->
                val on = all[serial] as? LiveState.On ?: return@update all
                all + (serial to LiveState.On(ms, on.reads + 1))
            }
            return m.xml
        } finally {
            conn.pending.remove(id)
        }
    }

    /**
     * Turns the service on over adb, keeping every other accessibility service, and waits up to
     * [LIVE_HELLO_TIMEOUT_MS] for it to answer. NoCompanion or Outdated change nothing on the phone; Blocked means
     * Android didn't start it (the user can try from the phone's settings, [openSettingsOnPhone]).
     */
    suspend fun turnOn(serial: String): LiveState = try {
        turnOnSteps(serial)
    } catch (e: CancellationException) {
        // Another caller may have connected meanwhile: only a phone with no live connection goes Off.
        if (conns[serial]?.closed?.get() != false) setState(serial, LiveState.Off)
        throw e
    } catch (_: Exception) {
        // The phone left or adb failed mid-way: nothing is turning on any more.
        LiveState.Off.also { setState(serial, it) }
    }

    private suspend fun turnOnSteps(serial: String): LiveState {
        if (probe(serial)) return state(serial)
        setState(serial, LiveState.TurningOn)
        // A close() from here on (unplugged, turned off) ends this turn on Off, instead of a wait that ends Blocked.
        val gen = generations[serial] ?: 0L
        val closed = { (generations[serial] ?: 0L) != gen }
        when (companion?.status(serial)) {
            CompanionLayoutStatus.Missing -> return LiveState.NoCompanion.also { setState(serial, it) }
            CompanionLayoutStatus.Outdated -> return LiveState.Outdated.also { setState(serial, it) }
            else -> Unit
        }
        val current = adb.shell(serial, "settings get secure enabled_accessibility_services").trim()
        // Not a service list (an error line): writing it back would lose the user's services.
        val updated = withLayoutService(current) ?: return LiveState.Blocked.also { setState(serial, it) }
        if (closed()) return LiveState.Off.also { setState(serial, it) }
        adb.shell(serial, "settings put secure enabled_accessibility_services '$updated'")
        adb.shell(serial, "settings put secure accessibility_enabled 1")
        val on = withTimeoutOrNull(helloTimeoutMs) {
            while (!closed() && !probe(serial)) delay(LIVE_TURN_ON_POLL_MS)
            !closed()
        } == true
        if (closed()) return LiveState.Off.also { setState(serial, it) }
        return if (on) state(serial) else LiveState.Blocked.also { setState(serial, it) }
    }

    /** Turns the service off: removes only our entry and leaves `accessibility_enabled` as it was. */
    suspend fun turnOff(serial: String) {
        close(serial)
        val current = adb.shell(serial, "settings get secure enabled_accessibility_services").trim()
        if (!hasLayoutService(current)) return
        when (val rest = withoutLayoutService(current)) {
            null -> adb.shell(serial, "settings delete secure enabled_accessibility_services")
            else -> adb.shell(serial, "settings put secure enabled_accessibility_services '$rest'")
        }
    }

    /** Opens Accessibility settings on the phone. Its service page needs a permission neither adb nor the app holds. */
    suspend fun openSettingsOnPhone(serial: String) {
        adb.shell(serial, "am start -a android.settings.ACCESSIBILITY_SETTINGS")
    }

    /** Drops [serial]'s connection and forward; the state goes Off. */
    fun close(serial: String) {
        val conn = synchronized(gate) {
            generations.merge(serial, 1L, Long::plus)
            lost.remove(serial)
            conns.remove(serial)
        }
        conn?.let(::drop)
        setState(serial, LiveState.Off)
    }

    /**
     * At app exit: ends every connection and removes its forward before returning, so quitting leaves no forward on
     * the phones. The app's scope is cancelled by then, so this does not launch into it.
     */
    private val hookInstalled = AtomicBoolean(false)

    /** Adds the JVM shutdown hook that runs [shutdownBlocking], once; true when this call added it. Main calls it. */
    fun installShutdownHook(): Boolean {
        if (!hookInstalled.compareAndSet(false, true)) return false
        Runtime.getRuntime().addShutdownHook(Thread(::shutdownBlocking, "live-layout-shutdown"))
        return true
    }

    fun shutdownBlocking() {
        val all = conns.values.toList()
        all.forEach { close(it.serial) }
        runBlocking {
            withTimeoutOrNull(SHUTDOWN_TIMEOUT_MS) {
                all.forEach { runCatching { adb.removeForward(it.serial, it.port) } }
            }
        }
    }

    private suspend fun write(conn: Conn, m: LayoutMessage): Boolean = withContext(Dispatchers.IO) {
        try {
            synchronized(conn.out) { writeLayout(conn.out, m) }
            true
        } catch (_: IOException) {
            drop(conn)
            false
        }
    }

    private fun readLoop(conn: Conn) {
        try {
            // This loop is the stream's only reader: buffer it (readLayout reads a byte at a time).
            val input = java.io.BufferedInputStream(conn.socket.getInputStream())
            while (true) {
                val m = try {
                    readLayout(input) ?: break
                } catch (_: kotlinx.serialization.SerializationException) {
                    // A message this desktop doesn't know (a newer companion) or a garbled line: skip it.
                    continue
                }
                when (m) {
                    is LayoutMessage.Hello -> conn.hello.complete(true)
                    is LayoutMessage.DumpResult -> conn.pending[m.id]?.complete(m)
                    is LayoutMessage.DumpFailed -> conn.pending[m.id]?.complete(m)
                    is LayoutMessage.Changed -> changeFlow(conn.serial).tryEmit(m.at)
                    is LayoutMessage.Dump -> Unit
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A closed socket or an oversized line: the connection is over.
        } finally {
            drop(conn)
        }
    }

    /** Ends [conn] once: socket closed, waiting reads answered null, forward removed, state Off if it was current. */
    private fun drop(conn: Conn) {
        if (!conn.closed.compareAndSet(false, true)) return
        runCatching { conn.socket.close() }
        conn.hello.complete(false)
        conn.pending.values.forEach { it.complete(null) }
        if (conns.remove(conn.serial, conn)) {
            closeRaceHook?.invoke()
            // A close() since the connection opened means it was closed on purpose: never reconnect it.
            // Checked and marked under close()'s lock, so a close() can't slip between the two.
            synchronized(gate) { if ((generations[conn.serial] ?: 0L) == conn.gen) lost.add(conn.serial) }
            setState(conn.serial, LiveState.Off)
        }
        scope.launch { adb.removeForward(conn.serial, conn.port) }
    }
}
