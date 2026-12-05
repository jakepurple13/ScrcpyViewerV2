package com.programmersbox.scrcpyviewer.capture.remote

import com.programmersbox.scrcpyviewer.remote.ALPN_PAIR
import com.programmersbox.scrcpyviewer.remote.ALPN_REMOTE
import com.programmersbox.scrcpyviewer.remote.deriveKeys
import com.programmersbox.scrcpyviewer.remote.DeviceKind
import com.programmersbox.scrcpyviewer.remote.Edition
import com.programmersbox.scrcpyviewer.remote.InMemoryTransport
import com.programmersbox.scrcpyviewer.remote.LinkResult
import com.programmersbox.scrcpyviewer.remote.OfferResult
import com.programmersbox.scrcpyviewer.remote.PairingCode
import com.programmersbox.scrcpyviewer.remote.PeerId
import com.programmersbox.scrcpyviewer.remote.REMOTE_PROTOCOL_VERSION
import com.programmersbox.scrcpyviewer.remote.RelayConfig
import com.programmersbox.scrcpyviewer.remote.RemoteControl
import com.programmersbox.scrcpyviewer.remote.SecretIdentity
import com.programmersbox.scrcpyviewer.remote.linkByCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** The device side of linking with a code (spec 5.4): codes one after another, the owner's answer, storing. */
class CodeLinkerTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dir = Files.createTempDirectory("codelink").toFile()
    private val linked = LinkedComputers(dir)
    private val prefs = RemotePrefs(dir)
    private val transport = InMemoryTransport()
    private val deviceId = transport.peerIdOf(SecretIdentity.generate())
    private val deviceHello = RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, DeviceKind.Phone, Edition.Phone, "Pixel 9")
    private val studio = RemoteControl.Hello(REMOTE_PROTOCOL_VERSION, DeviceKind.Computer, Edition.Desktop, "Studio")
    private val studioId = PeerId("c".repeat(64))
    private val turnedOn = AtomicInteger()
    private var next = 0
    private val codeList = listOf("482913", "120934", "555555", "700001", "700002", "700003")

    @AfterTest
    fun tearDown() = scope.cancel()

    /** One script per code: each takes the owner's approve callback and returns what [offerCode] would. */
    private val deps = { CodeLinkDeps(transport, deviceId, linked, prefs) }

    /** [bound] false: the script fails before its code would work (as when the endpoint can't bind). */
    private fun linker(
        adbReady: Boolean = true,
        askTimeout: kotlin.time.Duration = 5.seconds,
        bound: Boolean = true,
        onLinked: () -> Unit = { turnedOn.incrementAndGet() },
        offer: (suspend (PairingCode, suspend (RemoteControl.Hello, String) -> Boolean) -> OfferResult)? = null,
    ) = CodeLinker(
        deps, { RelayConfig.Public }, { deviceHello },
        onLinked = onLinked,
        codes = { PairingCode.parse(codeList[next++ % codeList.size])!! },
        clock = { 1_000L },
        adbReady = { adbReady },
        lifetime = 10.seconds,
        askTimeout = askTimeout,
        offer = offer?.let { script -> { code, onBound, approve -> if (bound) onBound(); script(code, approve) } },
    )

    private suspend fun CodeLinker.awaitState(test: (CodeLinkState) -> Boolean) = withTimeout(20.seconds) { state.first(test) }

    @Test
    fun helloIsBuiltOffTheCallersThread(): Unit = runBlocking {
        // deviceHello() probes adb's socket; on Android the caller is the main thread, which must not touch the network.
        val main = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "fake-main") }
        val mainDispatcher = main.asCoroutineDispatcher()
        val helloThread = AtomicReference<String>()
        val depsThread = AtomicReference<String>()
        val l = CodeLinker(
            { depsThread.set(Thread.currentThread().name); deps() }, { RelayConfig.Public },
            { helloThread.set(Thread.currentThread().name); deviceHello },
            onLinked = {}, codes = { PairingCode.parse("482913")!! }, clock = { 1_000L }, adbReady = { true },
            lifetime = 10.seconds,
        )
        val mainScope = CoroutineScope(SupervisorJob() + mainDispatcher)
        try {
            l.start(mainScope)
            l.awaitState { it is CodeLinkState.Showing }
            assertTrue(helloThread.get()?.startsWith("fake-main") == false, "hello() ran on ${helloThread.get()}")
            // Loading the identity, the native transport and the stores reads disk: not on the main thread either.
            assertTrue(depsThread.get()?.startsWith("fake-main") == false, "deps ran on ${depsThread.get()}")
        } finally {
            mainScope.cancel()
            main.shutdownNow()
        }
    }

    @Test
    fun allowStoresComputerAndTurnsOn(): Unit = runBlocking {
        val l = linker()
        l.start(scope)
        val showing = assertIs<CodeLinkState.Showing>(l.awaitState { it is CodeLinkState.Showing })
        assertEquals(1_000L + 10_000L, showing.expiresAt)
        val desktop = transport.bind(SecretIdentity.generate(), RelayConfig.Public, ALPN_REMOTE)
        val seen = AtomicReference<String>()
        val result = async(Dispatchers.Default) { linkByCode(transport, desktop, showing.code, studio, onMatchCode = { seen.set(it) }) }
        val asking = assertIs<CodeLinkState.Asking>(l.awaitState { it is CodeLinkState.Asking })
        assertEquals("Studio", asking.computer)
        l.answer(true)
        assertIs<LinkResult.Linked>(withTimeout(20.seconds) { result.await() })
        assertEquals(seen.get(), asking.matchCode, "both screens show the same match code")
        assertEquals(CodeLinkState.Linked("Studio"), l.awaitState { it is CodeLinkState.Linked })
        val stored = linked.all.value.single()
        assertEquals(desktop.id, stored.id)
        assertEquals(LinkVia.Code, stored.via)
        assertTrue(prefs.enabled)
        assertEquals(1, turnedOn.get())
    }

    @Test
    fun wrongCodeOnTheComputerLeavesTheCodeUp(): Unit = runBlocking {
        // A mistyped code derives another endpoint: it never reaches this device.
        val l = linker()
        l.start(scope)
        val showing = assertIs<CodeLinkState.Showing>(l.awaitState { it is CodeLinkState.Showing })
        val desktop = transport.bind(SecretIdentity.generate(), RelayConfig.Public, ALPN_REMOTE)
        assertEquals(LinkResult.WrongCodeOrGone, linkByCode(transport, desktop, PairingCode.parse("000000")!!, studio, timeout = 1.seconds))
        assertEquals(showing.code, (l.state.value as CodeLinkState.Showing).code)
    }

    @Test
    fun badProofShowsNewCode(): Unit = runBlocking {
        val l = linker { _, _ -> if (next == 1) OfferResult.WrongCode else awaitCancellation() }
        l.start(scope)
        val second = assertIs<CodeLinkState.Showing>(l.awaitState { it is CodeLinkState.Showing && it.note != null })
        assertEquals("That code was typed wrong on the computer. Here is a new one.", second.note)
        assertEquals(PairingCode.parse("120934"), second.code)
        assertTrue(linked.all.value.isEmpty())
    }

    @Test
    fun denyShowsNewCode(): Unit = runBlocking {
        val l = linker { _, approve ->
            if (next > 1) awaitCancellation() // only the first code is answered
            if (approve(studio, "4821")) OfferResult.Linked(studio, studioId) else OfferResult.Declined
        }
        l.start(scope)
        l.awaitState { it is CodeLinkState.Asking }
        l.answer(false)
        val next = assertIs<CodeLinkState.Showing>(l.awaitState { it is CodeLinkState.Showing && it.note != null })
        assertEquals("You denied Studio. Here is a new code.", next.note)
        assertTrue(linked.all.value.isEmpty())
        assertEquals(0, turnedOn.get())
    }

    @Test
    fun expiredCodeIsReplaced(): Unit = runBlocking {
        val l = linker { _, _ -> OfferResult.Expired.also { kotlinx.coroutines.delay(50.milliseconds) } }
        l.start(scope)
        val later = assertIs<CodeLinkState.Showing>(l.awaitState { it is CodeLinkState.Showing && it.code == PairingCode.parse("555555") })
        assertNull(later.note)
    }

    @Test
    fun unansweredAllowShowsNewCode(): Unit = runBlocking {
        val l = linker(askTimeout = 300.milliseconds) { _, approve ->
            if (next > 1) awaitCancellation()
            if (approve(studio, "4821")) OfferResult.Linked(studio, studioId) else OfferResult.Declined
        }
        l.start(scope)
        val next = assertIs<CodeLinkState.Showing>(l.awaitState { it is CodeLinkState.Showing && it.note != null })
        assertEquals("Studio stopped waiting. Here is a new code.", next.note)
        assertTrue(linked.all.value.isEmpty())
    }

    @Test
    fun stopEndsTheCode(): Unit = runBlocking {
        val ended = Channel<Unit>(1)
        val l = linker { _, _ -> try { awaitCancellation() } finally { ended.trySend(Unit) } }
        l.start(scope)
        l.awaitState { it is CodeLinkState.Showing }
        l.stop()
        assertEquals(CodeLinkState.Idle, l.state.value)
        withTimeout(5.seconds) { ended.receive() }
    }

    @Test
    fun showingCarriesAdbReady(): Unit = runBlocking {
        val l = linker(adbReady = false) { _, _ -> awaitCancellation() }
        l.start(scope)
        assertEquals(false, assertIs<CodeLinkState.Showing>(l.awaitState { it is CodeLinkState.Showing }).adbReady)
    }

    @Test
    fun noInternetIsUnavailable(): Unit = runBlocking {
        val l = linker(bound = false) { _, _ -> throw IOException("no network") }
        l.start(scope)
        val u = assertIs<CodeLinkState.Unavailable>(l.awaitState { it is CodeLinkState.Unavailable })
        assertEquals("Couldn't start linking: no network. Check the connection, then try again.", u.message)
    }

    /** A scope like the screens' rememberCoroutineScope: what escapes it would crash the app, so it is recorded. */
    private val crashes = java.util.Collections.synchronizedList(mutableListOf<Throwable>())
    private val screenScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + kotlinx.coroutines.CoroutineExceptionHandler { _, e -> crashes += e },
    )

    @Test
    fun nativeLoadFailureIsUnavailableNotACrash(): Unit = runBlocking {
        val l = CodeLinker(
            { throw UnsatisfiedLinkError("libiroh_ffi.so not found") }, { RelayConfig.Public }, { deviceHello },
            onLinked = {}, codes = { PairingCode.parse("482913")!! }, clock = { 1_000L }, adbReady = { true },
            lifetime = 10.seconds,
        )
        l.start(screenScope)
        val u = assertIs<CodeLinkState.Unavailable>(l.awaitState { it is CodeLinkState.Unavailable })
        assertEquals("Couldn't start linking: libiroh_ffi.so not found. Try again.", u.message)
        assertEquals(emptyList(), crashes.toList())
        screenScope.cancel()
    }

    @Test
    fun aFailureAfterTheCodeShowsIsUnavailableNotACrash(): Unit = runBlocking {
        val l = linker(onLinked = { throw IllegalStateException("disk full") }) { _, _ ->
            OfferResult.Linked(studio, studioId)
        }
        l.start(screenScope)
        val u = assertIs<CodeLinkState.Unavailable>(l.awaitState { it is CodeLinkState.Unavailable })
        assertEquals("Couldn't start linking: disk full. Try again.", u.message)
        assertEquals(emptyList(), crashes.toList())
        screenScope.cancel()
    }

    @Test
    fun outOfMemoryInTheKdfIsUnavailableNotACrash(): Unit = runBlocking {
        val l = linker { _, _ -> throw OutOfMemoryError("Argon2") }
        l.start(screenScope)
        assertIs<CodeLinkState.Unavailable>(l.awaitState { it is CodeLinkState.Unavailable })
        assertEquals(emptyList(), crashes.toList())
        // Link a computer works again after a failure.
        l.start(screenScope)
        l.awaitState { it is CodeLinkState.Unavailable }
        screenScope.cancel()
    }

    @Test
    fun lostLinkAfterTheCodeShowsGivesNewCode(): Unit = runBlocking {
        val l = linker { _, _ -> if (next == 1) throw IOException("connection reset") else awaitCancellation() }
        l.start(scope)
        val again = assertIs<CodeLinkState.Showing>(l.awaitState { it is CodeLinkState.Showing && it.note != null })
        assertEquals("Lost the connection to the computer. Here is a new code.", again.note)
    }

    @Test
    fun computerLeavingMidAskShowsNewCode(): Unit = runBlocking {
        val l = linker { _, approve ->
            if (next > 1) awaitCancellation()
            kotlinx.coroutines.withTimeoutOrNull(300.milliseconds) { approve(studio, "4821") }
            OfferResult.Abandoned
        }
        l.start(scope)
        l.awaitState { it is CodeLinkState.Asking }
        val again = assertIs<CodeLinkState.Showing>(l.awaitState { it is CodeLinkState.Showing && it.note != null })
        assertEquals("Studio stopped waiting. Here is a new code.", again.note)
        assertTrue(linked.all.value.isEmpty())
    }

    @Test
    fun askEndsBeforeTheComputerGivesUp() {
        // The computer waits 2 minutes from the match code; the device must answer first, or a late Allow would be
        // stored here while the computer has already given up.
        assertTrue(DEVICE_ASK_TIMEOUT < 2.minutes - 5.seconds, "device ask $DEVICE_ASK_TIMEOUT")
    }

    @Test
    fun cancelledScopeGoesBackToIdle(): Unit = runBlocking {
        // The screen that started the codes went away (its scope ended) without calling stop().
        val screen = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val l = linker { _, approve -> approve(studio, "4821"); awaitCancellation() }
        l.start(screen)
        l.awaitState { it is CodeLinkState.Asking }
        screen.cancel()
        l.awaitState { it == CodeLinkState.Idle }
        l.start(scope)
        l.awaitState { it is CodeLinkState.Showing || it is CodeLinkState.Asking }
    }

    @Test
    fun linkedIsStoredOffTheCallersThread(): Unit = runBlocking {
        val main = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "fake-main") }
        val linkedThread = AtomicReference<String>()
        val l = linker(onLinked = { linkedThread.set(Thread.currentThread().name) }) { _, _ -> OfferResult.Linked(studio, studioId) }
        val mainScope = CoroutineScope(SupervisorJob() + main.asCoroutineDispatcher())
        try {
            l.start(mainScope)
            l.awaitState { it is CodeLinkState.Linked }
            assertTrue(linkedThread.get()?.startsWith("fake-main") == false, "stored on ${linkedThread.get()}")
        } finally {
            mainScope.cancel()
            main.shutdownNow()
        }
    }

    @Test
    fun aShownCodeIsAlreadyLive(): Unit = runBlocking {
        // The owner may type fast: by the time the code shows, its endpoint answers.
        val keys = PairingCode.parse(codeList[0])!!.deriveKeys() // derived ahead, so the connect below is immediate
        val l = linker()
        l.start(scope)
        assertIs<CodeLinkState.Showing>(l.awaitState { it is CodeLinkState.Showing })
        val desktop = transport.bind(SecretIdentity.generate(), RelayConfig.Public, ALPN_REMOTE)
        withTimeout(1.seconds) { desktop.connect(transport.peerIdOf(keys.endpoint), alpn = ALPN_PAIR) }.close()
    }
}
