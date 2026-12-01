package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.BuildInfo
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.ShellRunner
import com.programmersbox.scrcpyviewer.capture.protocol.RELAY_UPSTREAM_PORT
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Real-device network capture: installs the bundled companion, watches a debuggable test app, launches it and checks
 * what the desktop records, then checks that Stop and a lost link leave the phone with direct networking.
 *
 * The test app must, on each launch (and on each new `am start` intent), request http://example.com/ and
 * https://example.com/ and open a websocket to wss://echo.websocket.org/ that sends one text message, logging lines
 * tagged `NetTest` (`GET http://example.com/ -> 200`). The websocket and root CA tests need `adb root` (a userdebug
 * emulator) and are skipped without it; they root the device only for the test and unroot it after.
 *
 * Excluded from the default `jvmTest` run. Run with `./gradlew :composeApp:jvmTest -PdeviceTests
 * --tests '*NetworkCaptureDeviceTest' -PdeviceSerials=SERIAL -PdebugPackage=PKG`.
 */
class NetworkCaptureDeviceTest {
    private val adbPath: Path = System.getenv("PATH").split(java.io.File.pathSeparator)
        .map { Paths.get(it, "adb") }.first { Files.isExecutable(it) }
    private val adb = AdbClient(adbPath = { adbPath })
    private val serial: String = System.getProperty("scrcpyviewer.deviceSerials")?.split(',')?.first() ?: "emulator-5554"
    private val pkg: String = System.getProperty("scrcpyviewer.debugPackage") ?: "com.example.nettest"
    private val runner = ShellRunner(adb, serial)
    private val setup = PhoneSetup(runner, serial)
    private val caDir: Path = Files.createTempDirectory("capture-device-ca")
    private val ca = CertAuthority(caDir)
    private val savedCa: Path = caDir.resolve("phone-ca-before.crt")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val exchanges = ConcurrentHashMap<Long, Exchange>()
    private val session = CaptureSession(serial, adb, setup, { ca }, scope, onExchange = { exchanges[it.id] = it })

    private val apk: Path = Paths.get(System.getProperty("scrcpyviewer.bundledDir") ?: "bundled", "common", "scrcpy-vwr-capture.apk")
    private val installer = CompanionInstaller(adb, runner, serial, apk, BuildInfo.COMPANION_VERSION_CODE.toInt(), setup)

    @BeforeTest
    fun installCompanion() = runBlocking<Unit> {
        assertTrue(Files.isRegularFile(apk), "bundled companion at $apk")
        assertEquals(InstallResult.Ok, installer.install())
        assertEquals(CompanionStatus.Current, installer.status())
        shell("am force-stop $pkg")
        // Each start pushes this test's throwaway CA over the computer's real one; keep the real one to put back.
        phoneHadCa = shell("[ -f ${CaptureSession.CA_DEVICE_PATH} ] && echo yes").trim() == "yes"
        if (phoneHadCa) adb.exec("-s", serial, "pull", CaptureSession.CA_DEVICE_PATH, savedCa.toString())
    }

    /** Whether the phone had a CA file before the test; a failed pull must not turn into deleting it. */
    private var phoneHadCa = false

    @AfterTest
    fun cleanUp() = runBlocking<Unit> {
        withTimeoutOrNull(30_000) { session.stop() }
        scope.cancel()
        shell("am force-stop $pkg")
        when {
            Files.isRegularFile(savedCa) -> adb.exec("-s", serial, "push", savedCa.toString(), CaptureSession.CA_DEVICE_PATH)
            // Only a file this test created goes; one the pull missed stays (the next start pushes the real one anyway).
            !phoneHadCa -> shell("rm -f ${CaptureSession.CA_DEVICE_PATH}")
        }
        caDir.toFile().deleteRecursively()
    }

    @Test
    fun `an http exchange from the watched app arrives`() = runBlocking<Unit> {
        val uid = appUid()
        startWatching()
        launchApp()
        val http = waitFor(20_000) {
            exchanges.values.firstOrNull { it.uid == uid && it.kind == Kind.Http && it.url.startsWith("http://example.com") && it.status != null }
        }
        assertNotNull(http, "an Http exchange for uid $uid within 20 s; got ${describe()}")
        assertEquals(200, http.status)
        assertEquals("GET", http.method)
    }

    @Test
    fun `a websocket records a message each way`() = runBlocking<Unit> {
        withAdbRoot {
            val uid = appUid()
            startWatching(RootAccess.AdbRoot)
            assertTrue(session.rootCaInstalled.value, "the system CA installed, so the wss handshake is readable")
            launchApp()
            val ws = waitFor(20_000) {
                exchanges.values.firstOrNull { e ->
                    e.uid == uid && e.kind == Kind.WebSocket &&
                        e.wsMessages.any { it.outgoing } && e.wsMessages.any { !it.outgoing && it.text?.contains("hello from nettest") == true }
                }
            }
            assertNotNull(ws, "a WebSocket exchange with a message each way; got ${describe()}")
            assertTrue(ws.wsMessages.any { it.outgoing && it.text == "hello from nettest" }, ws.wsMessages.toString())
        }
    }

    @Test
    fun `stop removes the vpn and the adb tunnels`() = runBlocking<Unit> {
        startWatching()
        val port = assertNotNull(session.relayPort)
        assertTrue(ourVpnUp(), "our VPN is up while watching")
        assertNull(setup.otherVpn(), "our own VPN is not reported as another app's")
        assertTrue("tcp:$RELAY_UPSTREAM_PORT tcp:$port" in reverseList(), "reverse in place: ${reverseList()}")
        assertTrue(forwardList().any { "localabstract:" in it }, "control forward in place")
        session.stop()
        assertEquals(SessionState.Off(), session.state.value)
        assertTrue(waitUntil(5_000) { !ourVpnUp() }, "no VPN of ours after stop:\n${vpnSection()}")
        assertFalse("tcp:$RELAY_UPSTREAM_PORT" in reverseList(), "reverse removed: ${reverseList()}")
        assertTrue(forwardList().none { "localabstract:" in it }, "forward removed: ${forwardList()}")
    }

    @Test
    fun `a lost link disconnects the companion and the app goes direct`() = runBlocking<Unit> {
        startWatching()
        shell("logcat -c")
        // `adb forward --remove` leaves an open forwarded connection up (heartbeats kept flowing for 30 s on API 34),
        // so the link is cut by closing the session's control socket, as a dropped cable or a dead adb would.
        val killedAt = System.currentTimeMillis()
        controlSocket().close()
        // Polled with slack; the deadline is checked on the phone's own log time (adb round trips add ~0.3 s here).
        val line = waitForNotNull(10_000) {
            shell("logcat -d -v epoch -s CaptureVpn").lines().firstOrNull { "heartbeats stopped" in it }
        }
        val firedAt = (line.trim().substringBefore(' ').toDouble() * 1000).toLong()
        val tookMs = firedAt - killedAt
        println("companion watchdog fired $tookMs ms after the control link closed")
        assertTrue(tookMs <= 6_000, "the companion went Disconnected within 6 s, took $tookMs ms: $line")
        assertTrue(waitUntil(5_000) { !ourVpnUp() }, "no VPN of ours after the disconnect:\n${vpnSection()}")
        assertTrue(waitUntil(10_000) { session.state.value is SessionState.Off }, "desktop session ended: ${session.state.value}")
        // The app's own request now goes straight out.
        shell("logcat -c")
        val before = exchanges.size
        launchApp()
        assertTrue(
            // Any request of the app that succeeds shows its network works again.
            waitUntil(20_000) { Regex("""GET \S+ -> 200""").containsMatchIn(shell("logcat -d -s NetTest")) },
            "the app reached the network directly:\n${shell("logcat -d -s NetTest")}",
        )
        assertEquals(before, exchanges.size, "nothing went through the proxy after the disconnect")
    }

    @Test
    fun `the root ca reaches the system store and a running app's conscrypt apex, and stop removes it`() = runBlocking<Unit> {
        withAdbRoot {
            launchApp()
            val pid = waitForNotNull(10_000) { shell("pidof $pkg").trim().takeIf { it.isNotEmpty() }?.split(' ')?.first() }
            val hash = ca.caHashName()
            val system = "/system/etc/security/cacerts/$hash"
            val apex = "/apex/com.android.conscrypt/cacerts/$hash"
            assertFalse(exists(system), "not installed before the test")
            startWatching(RootAccess.AdbRoot)
            assertTrue(session.rootCaInstalled.value, "rootCaInstalled")
            assertTrue(exists(system), "$system after start")
            val sdk = setup.sdk()
            if (sdk >= 34) {
                assertTrue(existsIn(pid, apex), "$apex in the running app's namespace (pid $pid)")
                val zygote = shell("pidof zygote64").trim().split(' ').first()
                assertTrue(existsIn(zygote, apex), "$apex in zygote64's namespace")
            }
            session.stop()
            assertFalse(session.rootCaInstalled.value)
            assertFalse(exists(system), "$system gone after stop")
            if (sdk >= 34) assertFalse(existsIn(pid, apex), "$apex gone from the app's namespace after stop")
            assertTrue(shell("grep ' /system/etc/security/cacerts tmpfs ' /proc/mounts").isBlank(), "no tmpfs over cacerts after stop")
        }
    }

    // --- helpers ---

    private suspend fun startWatching(root: RootAccess = RootAccess.None) {
        session.start(setOf(pkg), "device-test", root)
        val watching = waitUntil(15_000) { session.state.value is SessionState.Watching }
        assertTrue(watching, "session watching; state ${session.state.value}")
        assertTrue(waitUntil(5_000) { ourVpnUp() }, "our VPN connected:\n${vpnSection()}")
    }

    /** The live run's control socket, read by reflection: the session keeps it private. */
    private fun controlSocket(): java.net.Socket {
        val run = CaptureSession::class.java.getDeclaredField("run").apply { isAccessible = true }.get(session)
            ?: fail("no run")
        return run.javaClass.getDeclaredField("control").apply { isAccessible = true }.get(run) as java.net.Socket
    }

    private suspend fun launchApp() {
        val out = shell("am start -W -n $pkg/.MainActivity")
        if ("Error" in out) shell("monkey -p $pkg -c android.intent.category.LAUNCHER 1")
    }

    private suspend fun appUid(): Int = setup.packageUids().entries.firstOrNull { pkg in it.value }?.key
        ?: fail("$pkg is not installed on $serial")

    private suspend fun shell(cmd: String): String = adb.exec("-s", serial, "shell", cmd).stdout

    private suspend fun exists(path: String) = shell("[ -f $path ] && echo yes").trim() == "yes"

    private suspend fun existsIn(pid: String, path: String) =
        shell("nsenter --mount=/proc/$pid/ns/mnt -- sh -c '[ -f $path ] && echo yes'").trim() == "yes"

    private suspend fun reverseList(): String = adb.exec("-s", serial, "reverse", "--list").stdout

    private suspend fun forwardList(): List<String> =
        adb.exec("forward", "--list").stdout.lines().filter { it.startsWith("$serial ") }

    private suspend fun vpnSection(): String =
        runner.run("dumpsys connectivity", 30_000).output.split("NetworkAgentInfo{").drop(1)
            .filter { "ni{VPN" in it }.joinToString("\n") { it.take(400) }

    private suspend fun ourVpnUp(): Boolean {
        val owners = PhoneSetup.vpnOwnerUids(runner.run("dumpsys connectivity", 30_000).output)
        val ours = setup.packageUids().entries.firstOrNull { COMPANION_PACKAGE in it.value }?.key ?: return false
        return ours in owners
    }

    private fun describe(): String = exchanges.values.sortedBy { it.id }
        .joinToString("\n", prefix = "\n") { "#${it.id} uid=${it.uid} ${it.kind} ${it.method} ${it.url} ${it.status} ws=${it.wsMessages.size} err=${it.error}" }

    private suspend fun waitUntil(ms: Long, check: suspend () -> Boolean): Boolean =
        withTimeoutOrNull(ms) {
            while (!check()) delay(200)
            true
        } ?: false

    private suspend fun <T : Any> waitFor(ms: Long, value: () -> T?): T? =
        withTimeoutOrNull(ms) {
            var v = value()
            while (v == null) {
                delay(200)
                v = value()
            }
            v
        }

    private suspend fun <T : Any> waitForNotNull(ms: Long, value: suspend () -> T?): T =
        withTimeoutOrNull(ms) {
            var v = value()
            while (v == null) {
                delay(200)
                v = value()
            }
            v
        } ?: fail("timed out")

    /** Runs [block] with adbd as root; restores the shell user after when this test rooted it. Skips without root. */
    private suspend fun withAdbRoot(block: suspend () -> Unit) {
        val wasRoot = shell("whoami").trim() == "root"
        if (!wasRoot) {
            adb.exec("-s", serial, "root")
            adb.exec("-s", serial, "wait-for-device")
        }
        val rooted = waitUntil(15_000) { runCatching { shell("whoami").trim() == "root" }.getOrDefault(false) }
        assumeTrue("adb root unavailable on $serial", rooted)
        try {
            block()
        } finally {
            if (!wasRoot) {
                withTimeoutOrNull(30_000) { session.stop() }
                adb.exec("-s", serial, "unroot")
                adb.exec("-s", serial, "wait-for-device")
                waitUntil(15_000) { runCatching { shell("whoami").trim() == "shell" }.getOrDefault(false) }
            }
        }
    }
}
