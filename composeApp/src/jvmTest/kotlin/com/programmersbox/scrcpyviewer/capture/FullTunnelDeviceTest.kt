package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.BuildInfo
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.ShellRunner
import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import com.programmersbox.scrcpyviewer.database.RootState
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import com.programmersbox.scrcpyviewer.ui.mirror.network.CaptureRegistry
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeProbe
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkController
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assume.assumeTrue
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Full tunnel on a real device (Picked and All apps modes): MQTT, DNS, raw UDP, HTTPS, Block QUIC and the companion
 * being killed. Needs:
 * - the probe app (a debug build, `com.ftspike.probe`, and a copy as `com.ftspike.probe2`; `-PprobeDir=DIR` holding
 *   `probe1.apk` and `probe2.apk`). Each `am start` with `--es mode <m> --es run <id>` logs `RESULT <id> <m> PASS|FAIL`
 *   under the tag Probe; modes mqtt, dnstcp, udp, http(s), quic (HttpEngine with a QUIC hint) and loop.
 * - `mosquitto` on this computer (Homebrew's), started per test on a free port. An emulator reaches it as `10.0.2.2`
 *   ("Let emulator apps reach this computer"); a phone reaches it at this computer's LAN address, which the test
 *   session's [UpstreamPolicy.AllowAll] lets through (the app's own policy refuses this computer).
 *
 * HTTPS decryption needs the system CA, so that test needs `adb root` and skips without it. The Private DNS test
 * changes a global setting and runs on emulators only; it puts the setting back.
 *
 * Excluded from the default `jvmTest` run. Run with `./gradlew :composeApp:jvmTest -PdeviceTests
 * --tests '*FullTunnelDeviceTest' -PdeviceSerials=SERIAL -PprobeDir=DIR`.
 */
class FullTunnelDeviceTest {
    private val adbPath: Path = System.getenv("PATH").split(java.io.File.pathSeparator)
        .map { Paths.get(it, "adb") }.first { Files.isExecutable(it) }
    private val adb = AdbClient(adbPath = { adbPath })
    private val serial: String = System.getProperty("scrcpyviewer.deviceSerials")?.split(',')?.first() ?: "emulator-5554"
    private val emulator = serial.startsWith("emulator-")
    private val probeDir: Path = Paths.get(System.getProperty("scrcpyviewer.probeDir") ?: "probe")
    private val runner = ShellRunner(adb, serial)
    private val setup = PhoneSetup(runner, serial)
    private val caDir: Path = Files.createTempDirectory("tunnel-device-ca")
    private val ca = CertAuthority(caDir)
    private val savedCa: Path = caDir.resolve("phone-ca-before.crt")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val exchanges = ConcurrentHashMap<Long, Exchange>()

    @Volatile
    private var blockQuic = true
    private val session = session { exchanges[it.id] = it }

    private val apk: Path = Paths.get(System.getProperty("scrcpyviewer.bundledDir") ?: "bundled", "common", "scrcpy-vwr-capture.apk")
    private val installer = CompanionInstaller(adb, runner, serial, apk, BuildInfo.COMPANION_VERSION_CODE.toInt(), setup)

    /** This computer as the phone dials it, and the address the test servers listen on. */
    private val phoneHost: String = if (emulator) "10.0.2.2" else lanAddress().hostAddress
    private val bindHost: InetAddress = if (emulator) InetAddress.getLoopbackAddress() else lanAddress()
    private var mosquitto: Process? = null
    private var mqttPort = 0
    private val udpEcho = DatagramSocket(InetSocketAddress(bindHost, 0))
    private var phoneHadCa = false
    private var installedProbes = mutableListOf<String>()

    private fun session(onExchange: (Exchange) -> Unit) = CaptureSession(
        serial, adb, setup, { ca }, scope, onExchange,
        upstreamPolicy = if (emulator) UpstreamPolicy.ThisComputer else UpstreamPolicy.AllowAll,
        emulatorHostAccess = { emulator },
        blockQuic = { blockQuic },
    )

    @BeforeTest
    fun prepare() = runBlocking<Unit> {
        assertTrue(Files.isRegularFile(apk), "bundled companion at $apk")
        assertEquals(InstallResult.Ok, installer.install())
        assertEquals(CompanionStatus.Current, installer.status())
        installProbe(PROBE, "probe1.apk")
        phoneHadCa = shell("[ -f ${CaptureSession.CA_DEVICE_PATH} ] && echo yes").trim() == "yes"
        if (phoneHadCa) adb.exec("-s", serial, "pull", CaptureSession.CA_DEVICE_PATH, savedCa.toString())
        thread(isDaemon = true, name = "udp-echo") {
            val buf = ByteArray(2048)
            while (!udpEcho.isClosed) {
                val p = DatagramPacket(buf, buf.size)
                try {
                    udpEcho.receive(p)
                    val reply = "echo:" + String(buf, 0, p.length)
                    udpEcho.send(DatagramPacket(reply.toByteArray(), reply.length, p.socketAddress))
                } catch (_: Exception) {
                }
            }
        }
    }

    @AfterTest
    fun cleanUp() = runBlocking<Unit> {
        withTimeoutOrNull(30_000) { session.stop() }
        scope.cancel()
        installedProbes.forEach { shell("am force-stop $it") }
        when {
            Files.isRegularFile(savedCa) -> adb.exec("-s", serial, "push", savedCa.toString(), CaptureSession.CA_DEVICE_PATH)
            !phoneHadCa -> shell("rm -f ${CaptureSession.CA_DEVICE_PATH}")
        }
        caDir.toFile().deleteRecursively()
        mosquitto?.destroy()
        udpEcho.close()
    }

    @Test
    fun `an mqtt publish is decoded with its topic, payload and qos`() = runBlocking<Unit> {
        startMosquitto()
        val uid = uidOf(PROBE)
        startWatching()
        val topic = "ft/${System.nanoTime() % 100_000}/hello"
        val result = probe(PROBE, "mqtt", "--es host $phoneHost --ei port $mqttPort --es topic $topic --es payload hi --ei qos 1")
        assertTrue(result.contains("PASS") && "PUBACK" in result, "the probe's MQTT round trip: $result")
        val mqtt = waitFor(10_000) {
            exchanges.values.firstOrNull { e -> e.uid == uid && e.kind == Kind.Mqtt && e.mqtt.any { it.type == MqttType.Puback } }
        }
        assertNotNull(mqtt, "an MQTT exchange for uid $uid; got ${describe()}")
        val pub = mqtt.mqtt.first { it.type == MqttType.Publish && it.outgoing }
        assertEquals(topic, pub.topic)
        assertEquals("hi", pub.payload?.bytes?.decodeToString())
        assertEquals(1, pub.qos)
        assertTrue(mqtt.mqtt.any { it.type == MqttType.Publish && !it.outgoing && it.topic == topic }, "the echo is decoded too")
        println("MQTT ${mqtt.url}: ${mqtt.mqtt.joinToString { "${if (it.outgoing) ">" else "<"}${it.type}${it.topic?.let { t -> " $t" } ?: ""}${it.qos?.let { q -> " qos$q" } ?: ""}" }}")
    }

    @Test
    fun `a lookup is recorded and the flow to its address is named after it`() = runBlocking<Unit> {
        val uid = uidOf(PROBE)
        startWatching()
        val result = probe(PROBE, "dnstcp", "--es name example.com")
        assertTrue(result.contains("PASS"), "the probe resolved and connected: $result")
        val ip = Regex("""ip=(\S+)""").find(result)!!.groupValues[1]
        val dns = waitFor(10_000) {
            exchanges.values.firstOrNull { e -> e.kind == Kind.Dns && e.dns?.let { it.question.name.trimEnd('.') == "example.com" && it.rcode != null } == true }
        }
        assertNotNull(dns, "a DNS exchange for example.com; got ${describe()}")
        val info = assertNotNull(dns.dns)
        assertEquals(0, info.rcode)
        assertTrue(info.answers.any { it.address?.hostAddress == ip }, "the answer has $ip: ${info.answers}")
        println("DNS uid=${dns.uid} reason=${dns.uidReason} server=${info.server} answers=${info.answers.map { it.address?.hostAddress }}")
        val tcp = waitFor(10_000) { exchanges.values.firstOrNull { it.uid == uid && it.kind == Kind.Tcp && it.url.endsWith(":80") } }
        assertNotNull(tcp, "the raw TCP flow; got ${describe()}")
        assertEquals("example.com", tcp.host, "the IP row shows the name it was looked up as: ${tcp.url}")
        println("TCP ${tcp.url} host=${tcp.host}")
    }

    @Test
    fun `a udp echo shows as raw udp`() = runBlocking<Unit> {
        val uid = uidOf(PROBE)
        startWatching()
        val result = probe(PROBE, "udp", "--es host $phoneHost --ei port ${udpEcho.localPort} --es msg ping-ft")
        assertTrue("PASS" in result && "echo:ping-ft" in result, "the probe's UDP round trip: $result")
        val udp = waitFor(10_000) {
            exchanges.values.firstOrNull { it.uid == uid && it.kind == Kind.Udp && (it.udp?.packetsDown ?: 0) > 0 }
        }
        assertNotNull(udp, "a UDP exchange for uid $uid; got ${describe()}")
        assertEquals("ping-ft", udp.requestBody?.bytes?.decodeToString())
        assertEquals("echo:ping-ft", udp.responseBody?.bytes?.decodeToString())
        println("UDP ${udp.url} ${udp.udp}")
    }

    @Test
    fun `https is decrypted with the system ca`() = runBlocking<Unit> {
        withAdbRoot {
            val uid = uidOf(PROBE)
            startWatching(RootAccess.AdbRoot)
            assertTrue(session.rootCaInstalled.value, "the system CA installed")
            val result = probe(PROBE, "https", "--es url https://example.com/")
            assertTrue("PASS HTTP 200" in result, "the probe's HTTPS request: $result")
            val http = waitFor(10_000) {
                exchanges.values.firstOrNull { it.uid == uid && it.kind == Kind.Http && it.url.startsWith("https://example.com") && it.status != null }
            }
            assertNotNull(http, "a decrypted HTTPS exchange; got ${describe()}")
            assertEquals(200, http.status)
        }
    }

    @Test
    fun `all apps captures two apps and the app filter narrows to one`() = runBlocking<Unit> {
        installProbe(PROBE2, "probe2.apk")
        val ui = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        val uiScope = CoroutineScope(SupervisorJob() + ui)
        var own: CaptureSession? = null
        val controller = NetworkController(
            serial = serial, installer = installer, setup = setup,
            sessionFactory = { sink -> session(sink).also { own = it } },
            probe = FakeProbe(RootState.None), apps = { null }, parentScope = uiScope,
            registry = CaptureRegistry(uiScope), notify = { println("note: $it") }, telemetry = FakeTelemetry(),
            autoStart = false, saveAutoStart = {}, computerName = { "device-test" },
        )
        try {
            onUi(ui) {
                controller.sheet.app = DeviceApp(PROBE, "FT Probe", false, null, null)
                controller.requestMode(CaptureMode.All)
                controller.confirmWholePhone()
                controller.start()
            }
            assertTrue(waitUntil(20_000) { controller.session is SessionState.Watching }, "watching: ${controller.session}")
            assertEquals(CaptureMode.All, controller.mode)
            val uid1 = uidOf(PROBE)
            val uid2 = uidOf(PROBE2)
            val first = probe(PROBE, "http", "--es url http://example.com/")
            val second = probe(PROBE2, "http", "--es url http://example.com/")
            assertTrue("PASS HTTP 200" in first && "PASS HTTP 200" in second, "both probes' requests: $first / $second")
            val both = waitUntil(15_000) {
                val uids = onUi(ui) { controller.sheet.appRows.map { it.uid }.toSet() }
                uid1 in uids && uid2 in uids
            }
            assertTrue(both, "rows of both probes in All apps: ${onUi(ui) { controller.sheet.appRows.map { "${it.uid} ${it.kind} ${it.url}" } }}")
            val everyApp = onUi(ui) { controller.sheet.appRows.map { it.uid }.toSet() }
            println("All apps rows by uid: $everyApp (probe $uid1, probe2 $uid2)")
            onUi(ui) { controller.sheet.appFilter = setOf(PROBE2) }
            val narrowed = waitUntil(5_000) {
                onUi(ui) { controller.sheet.appRows.let { rows -> rows.isNotEmpty() && rows.all { it.uid == uid2 } } }
            }
            assertTrue(narrowed, "only probe2's rows: ${onUi(ui) { controller.sheet.appRows.map { "${it.uid} ${it.url}" } }}")
        } finally {
            onUi(ui) { controller.stop() }
            waitUntil(15_000) { own?.state?.value is SessionState.Off }
            uiScope.cancel()
            ui.close()
        }
    }

    @Test
    fun `block quic drops udp 443 and the app falls back to tcp`() = runBlocking<Unit> {
        assumeTrue("HttpEngine needs API 34", setup.sdk() >= 34)
        val uid = uidOf(PROBE)
        // Off first: QUIC goes through as UDP, so the host answers QUIC through the tunnel.
        blockQuic = false
        startWatching()
        val open = probe(PROBE, "quic", "--es url https://www.google.com/ --ei tries 3", timeoutMs = 75_000, orNull = true)
        println("Block QUIC off: $open")
        assertTrue(open != null && "proto=h3" in open, "with Block QUIC off the app speaks HTTP/3: $open")
        fun quicFlows() = exchanges.values.filter { it.uid == uid && it.kind == Kind.Udp && it.url.endsWith(":443") }
        // A UDP flow's counts arrive with its next report, after the app already has its answer.
        val answered = waitUntil(5_000) { quicFlows().any { it.note == "QUIC" && (it.udp?.packetsDown ?: 0) > 0 } }
        println("flows with Block QUIC off:${describe()}")
        assertTrue(answered, "QUIC answered through the tunnel")
        session.stop()

        blockQuic = true
        exchanges.clear()
        startWatching()
        val blocked = probe(PROBE, "quic", "--es url https://www.google.com/ --ei tries 3", timeoutMs = 75_000, orNull = true)
        println("Block QUIC on: $blocked")
        assertTrue(blocked != null && "PASS HTTP" in blocked && "proto=h3" !in blocked, "the app fell back from QUIC: $blocked")
        delay(2_000)
        println("flows with Block QUIC on:${describe()}")
        val udp443 = exchanges.values.filter { it.uid == uid && it.kind == Kind.Udp && it.url.endsWith(":443") }
        assertTrue(udp443.all { (it.udp?.packetsUp ?: 0) == 0L && (it.udp?.packetsDown ?: 0) == 0L }, "no QUIC datagram went through")
        val tcp = exchanges.values.filter { it.uid == uid && it.kind != Kind.Udp && it.kind != Kind.Dns && "google" in it.host }
        println("TCP flows to google: ${tcp.map { "${it.kind} ${it.url} ${it.status} ${it.error}" }}")
        assertTrue(tcp.isNotEmpty(), "the fallback went over TCP through the tunnel; got ${describe()}")
    }

    @Test
    fun `a force-stopped companion gives the phone its network back within 5 s`() = runBlocking<Unit> {
        startWatching()
        shell("logcat -c")
        // An address, not a name: an emulator's own DNS (10.0.2.3) often doesn't answer once the tunnel is gone.
        launch(PROBE, "loop", "loop", "--es url http://1.1.1.1/ --ei secs 25")
        delay(5_000)
        val stoppedAt = shell("date +%s%3N; am force-stop $COMPANION_PACKAGE").lines().first().trim().toLong()
        val vpnGone = waitUntil(5_000) { !ourVpnUp() }
        val vpnGoneMs = shell("date +%s%3N").trim().toLong() - stoppedAt
        assertTrue(vpnGone, "our VPN went down after the force-stop")
        val done = waitForNotNull(25_000) { logcat().lines().firstOrNull { "RESULT loop loop" in it } }
        val tries = logcat().lines().mapNotNull { line ->
            Regex("""LOOP start=(\d+) took=\d+ (OK|FAIL)(.*)""").find(line)?.let { Triple(it.groupValues[1].toLong(), it.groupValues[2] == "OK", it.groupValues[3]) }
        }
        val after = tries.filter { it.first >= stoppedAt }
        val firstOk = after.firstOrNull { it.second }
        println("force-stop at $stoppedAt; VPN gone check ${vpnGoneMs} ms; tries before ${tries.count { it.first < stoppedAt }} (ok ${tries.count { it.first < stoppedAt && it.second }}), after ${after.map { "${it.first - stoppedAt}ms ${if (it.second) "OK" else "FAIL" + it.third}" }}; $done")
        assertNotNull(firstOk, "a request succeeded after the force-stop")
        assertTrue(firstOk.first - stoppedAt <= 5_000, "the first request after the force-stop that worked started within 5 s: ${firstOk.first - stoppedAt} ms")
        assertTrue(after.filter { it.first - stoppedAt > 5_000 }.all { it.second }, "every request from 5 s on worked")
        assertTrue(waitUntil(15_000) { session.state.value is SessionState.Off }, "desktop session ended: ${session.state.value}")
    }

    @Test
    fun `strict private dns is reported, passed through and shown as encrypted connections`() = runBlocking<Unit> {
        assumeTrue("changes a global setting: emulators only", emulator)
        val mode = shell("settings get global private_dns_mode").trim()
        val spec = shell("settings get global private_dns_specifier").trim()
        try {
            shell("settings put global private_dns_specifier dns.google")
            shell("settings put global private_dns_mode hostname")
            delay(3_000)
            val uid = uidOf(PROBE)
            startWatching()
            assertTrue(waitUntil(5_000) { session.privateDns.value == "strict:dns.google" }, "status says strict: ${session.privateDns.value}")
            val result = probe(PROBE, "dnstcp", "--es name example.org")
            println("probe with strict Private DNS: $result")
            assertTrue("PASS" in result, "lookups still work while capturing: $result")
            delay(2_000)
            println("exchanges with strict Private DNS:${describe()}")
            assertTrue(exchanges.values.none { it.kind == Kind.Dns && it.dns?.question?.name?.trimEnd('.') == "example.org" }, "no plain DNS row")
            val dot = exchanges.values.filter { it.kind == Kind.Encrypted && it.url.endsWith(":853") }
            assertTrue(dot.isNotEmpty(), "the lookups' DNS over TLS shows as encrypted connections; got ${describe()}")
            assertTrue(dot.all { it.error == null }, "DNS over TLS is passed through, never intercepted: ${dot.map { it.error }}")
            val ip = Regex("""ip=(\S+)""").find(result)!!.groupValues[1]
            val tcp = waitFor(5_000) { exchanges.values.firstOrNull { it.uid == uid && it.kind == Kind.Tcp && it.url.endsWith(":80") } }
            assertEquals(ip, tcp?.host, "with no readable lookup the row shows the address")
        } finally {
            if (mode == "null") shell("settings delete global private_dns_mode") else shell("settings put global private_dns_mode $mode")
            if (spec == "null") shell("settings delete global private_dns_specifier") else shell("settings put global private_dns_specifier $spec")
        }
    }

    // --- helpers ---

    private suspend fun startWatching(root: RootAccess = RootAccess.None) {
        session.start(setOf(PROBE), "device-test", root)
        assertTrue(waitUntil(15_000) { session.state.value is SessionState.Watching }, "session watching; state ${session.state.value}")
        assertTrue(waitUntil(5_000) { ourVpnUp() }, "our VPN connected")
    }

    private suspend fun installProbe(pkg: String, file: String) {
        val path = probeDir.resolve(file)
        assumeTrue("probe APK at $path (-PprobeDir)", Files.isRegularFile(path))
        val out = adb.exec("-s", serial, "install", "-r", "-t", path.toString())
        assertTrue("Success" in out.stdout, "install $pkg: ${out.stdout} ${out.stderr}")
        installedProbes += pkg
        shell("am force-stop $pkg")
    }

    /** Runs probe [mode] in [pkg] and returns its RESULT line. */
    private suspend fun probe(pkg: String, mode: String, extras: String, timeoutMs: Long = 25_000): String =
        probe(pkg, mode, extras, timeoutMs, orNull = false)!!

    /** [probe], or null when no RESULT came within [timeoutMs] and [orNull]. */
    private suspend fun probe(pkg: String, mode: String, extras: String, timeoutMs: Long, orNull: Boolean): String? {
        val run = "r${System.nanoTime() % 1_000_000}"
        launch(pkg, mode, run, extras)
        val line = waitFor(timeoutMs) { logcat().lines().firstOrNull { "RESULT $run $mode" in it } }
        return line ?: if (orNull) null else fail("no RESULT $run $mode within $timeoutMs ms")
    }

    private suspend fun launch(pkg: String, mode: String, run: String, extras: String) {
        shell("am start -n $pkg/com.ftspike.probe.ProbeActivity --es mode $mode --es run $run $extras")
    }

    private suspend fun logcat(): String = shell("logcat -d -s Probe:I")

    private suspend fun uidOf(pkg: String): Int = setup.packageUids().entries.firstOrNull { pkg in it.value }?.key
        ?: fail("$pkg is not installed on $serial")

    private suspend fun shell(cmd: String): String = adb.exec("-s", serial, "shell", cmd).stdout

    private suspend fun ourVpnUp(): Boolean {
        val owners = PhoneSetup.vpnOwnerUids(runner.run("dumpsys connectivity", 30_000).output)
        val ours = setup.packageUids().entries.firstOrNull { COMPANION_PACKAGE in it.value }?.key ?: return false
        return ours in owners
    }

    private fun startMosquitto() {
        val bin = listOf("/opt/homebrew/sbin/mosquitto", "/usr/local/sbin/mosquitto").firstOrNull { Files.isExecutable(Paths.get(it)) }
        assumeTrue("mosquitto installed", bin != null)
        mqttPort = java.net.ServerSocket(0, 1, bindHost).use { it.localPort }
        val conf = caDir.resolve("mosquitto.conf")
        Files.writeString(conf, "listener $mqttPort ${bindHost.hostAddress}\nallow_anonymous true\n")
        mosquitto = ProcessBuilder(bin, "-c", conf.toString()).redirectErrorStream(true)
            .redirectOutput(caDir.resolve("mosquitto.log").toFile()).start()
        val up = (0 until 50).any {
            Thread.sleep(100)
            runCatching { java.net.Socket(bindHost, mqttPort).close() }.isSuccess
        }
        assertTrue(up, "mosquitto listening on ${bindHost.hostAddress}:$mqttPort")
    }

    private fun describe(): String = exchanges.values.sortedBy { it.id }
        .joinToString("\n", prefix = "\n") { "#${it.id} uid=${it.uid} ${it.kind} ${it.method} ${it.url} host=${it.host} ${it.status} note=${it.note} udp=${it.udp} err=${it.error}" }

    private suspend fun <T> onUi(ui: kotlinx.coroutines.CoroutineDispatcher, block: () -> T): T =
        kotlinx.coroutines.withContext(ui) { block() }

    private suspend fun waitUntil(ms: Long, check: suspend () -> Boolean): Boolean =
        withTimeoutOrNull(ms) {
            while (!check()) delay(200)
            true
        } ?: false

    private suspend fun <T : Any> waitFor(ms: Long, value: suspend () -> T?): T? =
        withTimeoutOrNull(ms) {
            var v = value()
            while (v == null) {
                delay(200)
                v = value()
            }
            v
        }

    private suspend fun <T : Any> waitForNotNull(ms: Long, value: suspend () -> T?): T = waitFor(ms, value) ?: fail("timed out")

    /** Runs [block] with adbd as root; restores the shell user after when this test rooted it. Skips without root. */
    private suspend fun withAdbRoot(block: suspend () -> Unit) {
        val wasRoot = shell("whoami").trim() == "root"
        if (!wasRoot) {
            adb.exec("-s", serial, "root")
            adb.exec("-s", serial, "wait-for-device")
        }
        val rooted = waitUntil(15_000) { runCatching { shell("whoami").trim() == "root" }.getOrDefault(false) }
        assumeTrue("adb root unavailable on $serial (HTTPS of apps that trust user CAs needs the CA installed by hand)", rooted)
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

    private companion object {
        const val PROBE = "com.ftspike.probe"
        const val PROBE2 = "com.ftspike.probe2"

        /** This computer's first site-local IPv4 address, which a phone's tunneled flows are dialed to. */
        fun lanAddress(): InetAddress = NetworkInterface.networkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && !it.isVirtual }
            .flatMap { it.inetAddresses.toList() }
            .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }
            ?: InetAddress.getLoopbackAddress()
    }
}
