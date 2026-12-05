package com.programmersbox.scrcpyviewer.capture.remote.restore

import com.programmersbox.scrcpyviewer.capture.remote.RemotePrefs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.IOException
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.time.Duration.Companion.seconds

/** Scripted [SelfAdb]: records every call, in order. */
private class FakeAdb : SelfAdb {
    val calls = mutableListOf<String>()
    var listening = false
    /** Answers for connectPort(), one per call; the last one repeats. */
    var connectPorts = mutableListOf<Int?>(40123)
    var pairingPortValue: Int? = 37001
    var goodCode = "123456"
    /** When set, pair() waits for it before answering, ignoring cancellation (like blocking socket I/O). */
    var pairGate: CompletableDeferred<Unit>? = null
    /** What tcpip() does; by default adbd starts listening on 5555. */
    var onTcpip: suspend () -> Unit = { listening = true }
    /** How many of the next calls to each probe throw an IOException. */
    var connectThrows = 0
    var pairingThrows = 0
    var listeningThrows = 0

    override suspend fun pairingPort(): Int? {
        calls += "pairingPort"
        if (pairingThrows > 0) { pairingThrows--; throw IOException("nsd") }
        return pairingPortValue
    }

    override suspend fun connectPort(): Int? {
        calls += "connectPort"
        if (connectThrows > 0) { connectThrows--; throw IOException("nsd") }
        return if (connectPorts.size > 1) connectPorts.removeAt(0) else connectPorts.first()
    }

    override suspend fun pair(port: Int, code: String): Boolean {
        calls += "pair($port,$code)"
        pairGate?.let { gate -> suspendCoroutine { c -> gate.invokeOnCompletion { c.resume(Unit) } } }
        return code == goodCode
    }

    override suspend fun tcpip(port: Int) {
        calls += "tcpip($port)"
        onTcpip()
    }

    /** What usb() does; by default adbd leaves network mode, so 5555 stops listening. */
    var onUsb: suspend () -> Unit = { listening = false }

    override suspend fun usb() {
        calls += "usb"
        onUsb()
    }

    override suspend fun adbListening(): Boolean {
        if (listeningThrows > 0) { listeningThrows--; throw IOException("ECONNRESET") }
        return listening
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AdbTurnOnTest {
    private val dir: File = createTempDirectory("adb-turn-on").toFile()
    private val prefs = RemotePrefs(dir)
    private val adb = FakeAdb()

    @AfterTest fun tearDown() { dir.deleteRecursively() }

    private fun TestScope.turnOn(sdk: Int = 34) = AdbTurnOn(adb, prefs, sdk, backgroundScope)

    @Test fun alreadyListeningIsOn() = runTest {
        adb.listening = true
        val t = turnOn()
        t.start()
        runCurrent()
        assertEquals(TurnOnState.On, t.state.value)
        assertEquals(emptyList(), adb.calls)
    }

    @Test fun android10Unsupported() = runTest {
        val t = turnOn(sdk = 29)
        t.start()
        runCurrent()
        assertEquals(TurnOnState.Unsupported, t.state.value)
        assertEquals(emptyList(), adb.calls)
    }

    @Test fun pairsThenTurnsOn() = runTest {
        adb.connectPorts = mutableListOf(null, null, 40123)
        val t = turnOn()
        t.start()
        runCurrent()
        assertEquals(TurnOnState.WaitingForWirelessDebugging, t.state.value)
        advanceTimeBy(4.seconds)
        runCurrent()
        assertEquals(TurnOnState.WaitingForCode(null), t.state.value)
        t.code(" 123456 ")
        runCurrent()
        assertEquals(TurnOnState.On, t.state.value)
        assertTrue(prefs.adbPaired)
        assertTrue("pair(37001,123456)" in adb.calls)
        assertEquals("tcpip(5555)", adb.calls.last())
    }

    @Test fun wrongCodeAsksAgain() = runTest {
        val t = turnOn()
        t.start()
        runCurrent()
        t.code("111111")
        runCurrent()
        assertEquals(TurnOnState.WaitingForCode(WRONG_CODE), t.state.value)
        assertFalse(prefs.adbPaired)
        assertFalse(adb.calls.any { it.startsWith("tcpip") })
        t.code("123456")
        runCurrent()
        assertEquals(TurnOnState.On, t.state.value)
        assertTrue(prefs.adbPaired)
    }

    @Test fun pairingDialogClosedAsksAgain() = runTest {
        adb.pairingPortValue = null
        val t = turnOn()
        t.start()
        runCurrent()
        t.code("123456")
        runCurrent()
        assertEquals(TurnOnState.WaitingForCode(WRONG_CODE), t.state.value)
        assertFalse(adb.calls.any { it.startsWith("pair(") })
    }

    @Test fun pairedSkipsCode() = runTest {
        prefs.adbPaired = true
        val t = turnOn()
        t.start()
        runCurrent()
        assertEquals(TurnOnState.On, t.state.value)
        assertEquals(listOf("connectPort", "tcpip(5555)"), adb.calls)
    }

    @Test fun lostPairingAsksAgain() = runTest {
        prefs.adbPaired = true
        var rejected = true
        adb.onTcpip = { if (rejected) throw AdbNotPaired() else adb.listening = true }
        val t = turnOn()
        t.start()
        runCurrent()
        assertEquals(TurnOnState.WaitingForCode(null), t.state.value)
        assertFalse(prefs.adbPaired)
        rejected = false
        t.code("123456")
        runCurrent()
        assertEquals(TurnOnState.On, t.state.value)
        assertTrue(prefs.adbPaired)
    }

    @Test fun tcpipReplyNotTrusted() = runTest {
        prefs.adbPaired = true
        var tries = 0
        adb.onTcpip = { throw IOException("closed") }
        val t = object : SelfAdb by adb {
            override suspend fun adbListening(): Boolean = adb.calls.any { it.startsWith("tcpip") } && ++tries > 2
        }
        val turnOn = AdbTurnOn(t, prefs, 34, backgroundScope)
        turnOn.start()
        runCurrent()
        assertEquals(TurnOnState.TurningOn, turnOn.state.value)
        advanceTimeBy(5.seconds)
        runCurrent()
        assertEquals(TurnOnState.On, turnOn.state.value)
        assertTrue(prefs.adbPaired)
    }

    @Test fun tcpipWithoutListeningFails() = runTest {
        prefs.adbPaired = true
        adb.onTcpip = { } // says yes, but 5555 never listens
        val t = turnOn()
        t.start()
        runCurrent()
        advanceTimeBy(9.seconds)
        runCurrent()
        assertEquals(TurnOnState.TurningOn, t.state.value)
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals(TurnOnState.Failed(DIDNT_TURN_ON), t.state.value)
        assertTrue(prefs.adbPaired) // a plain failure keeps the pairing
    }

    @Test fun otherTcpipFailureFails() = runTest {
        prefs.adbPaired = true
        adb.onTcpip = { throw IOException("connection reset") }
        val t = turnOn()
        t.start()
        advanceTimeBy(11.seconds)
        runCurrent()
        assertEquals(TurnOnState.Failed(DIDNT_TURN_ON), t.state.value)
        assertTrue(prefs.adbPaired)
    }

    @Test fun probeThrowsKeepsPolling() = runTest {
        adb.listeningThrows = 1
        adb.connectThrows = 1
        adb.pairingThrows = 1
        val t = turnOn()
        t.start()
        runCurrent()
        assertEquals(TurnOnState.WaitingForWirelessDebugging, t.state.value)
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals(TurnOnState.WaitingForCode(null), t.state.value)
        t.code("123456") // pairingPort throws: counts as no pairing dialog
        runCurrent()
        assertEquals(TurnOnState.WaitingForCode(WRONG_CODE), t.state.value)
        adb.onTcpip = { adb.listeningThrows = 1; adb.listening = true } // adbd restarting: one reset probe
        t.code("123456")
        runCurrent()
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals(TurnOnState.On, t.state.value)
    }

    @Test fun unexpectedThrowFails() = runTest {
        val notADir = File(dir, "file").apply { writeText("x") }
        val t = AdbTurnOn(adb, RemotePrefs(notADir), 34, backgroundScope) // saving adbPaired throws
        t.start()
        runCurrent()
        t.code("123456")
        runCurrent()
        assertEquals(TurnOnState.Failed(DIDNT_TURN_ON), t.state.value)
    }

    @Test fun tcpipTimeoutIsAFailureNotSilence() = runTest {
        prefs.adbPaired = true
        adb.onTcpip = { withTimeout(1.seconds) { adb.listening = true; awaitCancellation() } }
        val t = turnOn()
        t.start()
        advanceTimeBy(3.seconds)
        runCurrent()
        assertEquals(TurnOnState.On, t.state.value)
    }

    @Test fun tcpipTimeoutWithoutListeningFails() = runTest {
        prefs.adbPaired = true
        adb.onTcpip = { withTimeout(1.seconds) { awaitCancellation() } }
        val t = turnOn()
        t.start()
        advanceTimeBy(12.seconds)
        runCurrent()
        assertEquals(TurnOnState.Failed(DIDNT_TURN_ON), t.state.value)
    }

    @Test fun givesUpWhenWirelessDebuggingNeverAppears() = runTest {
        adb.connectPorts = mutableListOf(null)
        val t = turnOn()
        t.start()
        advanceTimeBy(1.minutes + 59.seconds)
        runCurrent()
        assertEquals(TurnOnState.WaitingForWirelessDebugging, t.state.value)
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals(TurnOnState.Failed(NO_WIRELESS_DEBUGGING), t.state.value)
        val polls = adb.calls.count { it == "connectPort" }
        advanceTimeBy(1.minutes)
        assertEquals(polls, adb.calls.count { it == "connectPort" })
    }

    @Test fun givesUpWhenNoCodeComes() = runTest {
        val t = turnOn()
        t.start()
        runCurrent()
        advanceTimeBy(9.minutes)
        t.code("111111") // a try restarts the wait
        runCurrent()
        advanceTimeBy(9.minutes + 59.seconds)
        runCurrent()
        assertIs<TurnOnState.WaitingForCode>(t.state.value)
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals(TurnOnState.Failed(NO_CODE), t.state.value)
        assertFalse(prefs.adbPaired)
    }

    @Test fun cancelStopsWithoutWrites() = runTest {
        adb.connectPorts = mutableListOf(null, 40123)
        adb.pairGate = CompletableDeferred()
        val t = turnOn()
        t.start()
        advanceTimeBy(3.seconds)
        runCurrent()
        t.code("123456")
        runCurrent()
        t.cancel()
        adb.pairGate!!.complete(Unit)
        runCurrent()
        assertEquals(TurnOnState.Idle, t.state.value)
        assertFalse(prefs.adbPaired)
        assertFalse(adb.calls.any { it.startsWith("tcpip") })
        assertFalse(File(dir, "remote.json").exists())
    }

    @Test fun cancelStopsPolling() = runTest {
        adb.connectPorts = mutableListOf(null)
        val t = turnOn()
        t.start()
        advanceTimeBy(5.seconds)
        t.cancel()
        val polls = adb.calls.size
        advanceTimeBy(5.minutes)
        assertEquals(polls, adb.calls.size)
        assertEquals(TurnOnState.Idle, t.state.value)
        assertFalse(File(dir, "remote.json").exists())
    }

    @Test fun startWhileRunningIsANoOp() = runTest {
        adb.connectPorts = mutableListOf(null)
        val t = turnOn()
        t.start()
        runCurrent()
        t.start()
        runCurrent()
        assertEquals(1, adb.calls.count { it == "connectPort" })
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals(2, adb.calls.count { it == "connectPort" })
    }

    @Test fun startAgainAfterFailureRuns() = runTest {
        adb.connectPorts = mutableListOf(null)
        val t = turnOn()
        t.start()
        advanceTimeBy(3.minutes)
        assertIs<TurnOnState.Failed>(t.state.value)
        adb.connectPorts = mutableListOf(40123)
        prefs.adbPaired = true
        t.start()
        runCurrent()
        assertEquals(TurnOnState.On, t.state.value)
    }

    private companion object {
        const val WRONG_CODE = "That code didn't work. Check Wireless debugging still shows it, and type it again."
        const val NO_WIRELESS_DEBUGGING = "Wireless debugging didn't turn on. Check it's on and you're on Wi-Fi, then try again."
        const val NO_CODE = "No pairing code came in. Tap Turn on remote debugging to try again."
        const val DIDNT_TURN_ON = "Remote debugging didn't turn on. Try again."
    }

    @Test fun turnOffWhenPairedClosesNetworkAdb() = runTest {
        prefs.adbPaired = true
        adb.listening = true
        assertTrue(turnOn().closeNetworkAdb())
        assertEquals(listOf("usb"), adb.calls)
        assertFalse(adb.listening)
    }

    @Test fun turnOffWhenNotPairedLeavesAdbAlone() = runTest {
        adb.listening = true
        assertFalse(turnOn().closeNetworkAdb())
        assertEquals(emptyList(), adb.calls)
    }

    @Test fun turnOffWithAdbAlreadyOffSendsNothing() = runTest {
        prefs.adbPaired = true
        assertTrue(turnOn().closeNetworkAdb())
        assertEquals(emptyList(), adb.calls)
    }

    @Test fun turnOffTrustsOnly5555NotTheReply() = runTest {
        prefs.adbPaired = true
        adb.listening = true
        adb.onUsb = {} // adbd answered, but kept listening
        assertFalse(turnOn().closeNetworkAdb())
        assertEquals(listOf("usb"), adb.calls)
    }

    @Test fun turnOffFailureNeverThrows() = runTest {
        prefs.adbPaired = true
        adb.listening = true
        adb.onUsb = { throw IOException("closed") }
        assertFalse(turnOn().closeNetworkAdb())
        adb.onUsb = { throw AdbNotPaired() }
        assertFalse(turnOn().closeNetworkAdb())
    }

    @Test fun turnOffStopsARunningTurnOn() = runTest {
        prefs.adbPaired = true
        adb.connectPorts = mutableListOf(null)
        val t = turnOn()
        t.start()
        runCurrent()
        assertEquals(TurnOnState.WaitingForWirelessDebugging, t.state.value)
        t.closeNetworkAdb()
        assertEquals(TurnOnState.Idle, t.state.value)
    }
}
