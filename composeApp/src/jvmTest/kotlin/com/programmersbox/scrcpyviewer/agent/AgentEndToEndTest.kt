package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.BuildInfo
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.ShellRunner
import com.programmersbox.scrcpyviewer.capture.COMPANION_PACKAGE
import com.programmersbox.scrcpyviewer.capture.CaptureSession
import com.programmersbox.scrcpyviewer.capture.CertAuthority
import com.programmersbox.scrcpyviewer.capture.CompanionInstaller
import com.programmersbox.scrcpyviewer.capture.CompanionStatus
import com.programmersbox.scrcpyviewer.capture.InstallResult
import com.programmersbox.scrcpyviewer.capture.PhoneSetup
import com.programmersbox.scrcpyviewer.capture.SessionState
import com.programmersbox.scrcpyviewer.capture.UpstreamPolicy
import com.programmersbox.scrcpyviewer.database.RootState
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import com.programmersbox.scrcpyviewer.ui.mirror.network.CaptureRegistry
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeProbe
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkController
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.sse.SSE
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.StreamableHttpClientTransport
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assume.assumeTrue
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * AI agent access end to end on a real phone: the agent server in process with a test key on a free port, an MCP SDK
 * client connecting with that key, control set to Allow, and a real capture of the probe app.
 *
 * `start_capture` watches the probe; the probe's plain-HTTP request (with an `Authorization` header the desktop can
 * read) comes back from `wait_for_request`; `get_request` shows that header as `•••` with Hide secrets on;
 * `stop_capture` stops the capture (idle, the phone's VPN down within 5 s). A request with an `Origin` header is
 * refused with 403.
 *
 * Needs the probe app (`com.ftspike.probe`, `-PprobeDir=DIR` holding `probe1.apk`, whose `http` mode takes
 * `--es auth <value>` and sends it as `Authorization`) and the phone on the internet (it fetches http://example.com/).
 * The probe is a maintainer's test app and is not in this repo: FullTunnelDeviceTest's probe with that one header added.
 * Skips without a device or the probe. Installs the bundled companion only when the phone's isn't current. Run with
 * `./gradlew :composeApp:jvmTest -PdeviceTests --tests '*AgentEndToEndTest' -PdeviceSerials=SERIAL -PprobeDir=DIR`.
 */
class AgentEndToEndTest {
    @Test
    fun `an agent captures, reads with secrets hidden and stops, and a browser page is refused`() = runBlocking<Unit> {
        assumeTrue("device tests only (-PdeviceTests)", System.getProperty("scrcpyviewer.deviceTests") == "true")
        val adbPath = System.getenv("PATH").orEmpty().split(File.pathSeparator).map { Paths.get(it, "adb") }
            .firstOrNull { Files.isExecutable(it) }
        assumeTrue("adb on the PATH", adbPath != null)
        val adb = AdbClient(adbPath = { adbPath!! })
        val attached = adb.exec("devices").stdout.lines().drop(1).mapNotNull { line ->
            line.split('\t').takeIf { it.size == 2 && it[1].trim() == "device" }?.first()?.trim()
        }
        val serial = System.getProperty("scrcpyviewer.deviceSerials")?.split(',')?.first()?.trim()
            ?: attached.singleOrNull()
        assumeTrue("one attached device, or -PdeviceSerials (attached: $attached)", serial != null && serial in attached)
        serial!!
        val probeApk: Path = Paths.get(System.getProperty("scrcpyviewer.probeDir") ?: "probe").resolve("probe1.apk")
        assumeTrue("probe APK at $probeApk (-PprobeDir)", Files.isRegularFile(probeApk))

        E2e(adb, serial, probeApk).use { it.run() }
    }

    private class E2e(private val adb: AdbClient, private val serial: String, private val probeApk: Path) : AutoCloseable {
        private val runner = ShellRunner(adb, serial)
        private val setup = PhoneSetup(runner, serial)
        private val caDir: Path = Files.createTempDirectory("agent-e2e-ca")
        private val ca = CertAuthority(caDir)
        private val savedCa: Path = caDir.resolve("phone-ca-before.crt")
        private var phoneHadCa = false
        private var probeInstalled = false
        private val apk: Path = Paths.get(System.getProperty("scrcpyviewer.bundledDir")!!, "common", "scrcpy-vwr-capture.apk")
        private val installer = CompanionInstaller(adb, runner, serial, apk, BuildInfo.COMPANION_VERSION_CODE.toInt(), setup)
        private val executor = Executors.newSingleThreadExecutor { Thread(it, "e2e-ui") }
        private val ui = executor.asCoroutineDispatcher()
        private val uiScope = CoroutineScope(SupervisorJob() + ui)
        private val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val registry = CaptureRegistry(uiScope)
        private val key = AccessKey.generate()
        private var settings = AgentSettings(enabled = true, key = key, hideSecrets = true, changeMode = ChangeMode.Allow)
        private var server: AgentServer? = null
        private var controller: NetworkController? = null
        private var own: CaptureSession? = null
        private val http = HttpClient(CIO) { install(SSE) }
        private var client: Client? = null

        suspend fun run() {
            if (installer.status() != CompanionStatus.Current) assertEquals(InstallResult.Ok, installer.install())
            assertEquals(CompanionStatus.Current, installer.status())
            install()
            phoneHadCa = shell("[ -f ${CaptureSession.CA_DEVICE_PATH} ] && echo yes").trim() == "yes"
            if (phoneHadCa) adb.exec("-s", serial, "pull", CaptureSession.CA_DEVICE_PATH, savedCa.toString())

            val c = withContext(ui) {
                NetworkController(
                    serial = serial, installer = installer, setup = setup,
                    sessionFactory = { sink ->
                        CaptureSession(
                            serial, adb, setup, { ca }, sessionScope, sink,
                            upstreamPolicy = if (serial.startsWith("emulator-")) UpstreamPolicy.ThisComputer else UpstreamPolicy.AllowAll,
                        ).also { own = it }
                    },
                    probe = FakeProbe(RootState.None), apps = { null }, parentScope = uiScope, registry = registry,
                    notify = { println("note: $it") }, telemetry = FakeTelemetry(), autoStart = false, saveAutoStart = {},
                    computerName = { "agent-e2e" },
                ).also { it.refreshCompanion() }
            }
            controller = c
            assertTrue(waitUntil(15_000) { c.agentState().companion == CompanionStatus.Current }, "the window sees the companion")

            val port = startServer()
            val agent = connect(port)

            // Start: Allow means no prompt.
            val started = agent.call("start_capture", "serial" to serial, "apps" to listOf(PROBE)).ok()
            println("start_capture: ${started.text}")
            assertTrue(waitUntil(20_000) { onUi { c.session } is SessionState.Watching }, "watching: ${onUi { c.session }}")
            assertTrue(waitUntil(5_000) { ourVpnUp() }, "our VPN connected")
            assertEquals(setOf(PROBE), onUi { c.agentApps.value["claude-code"] })
            assertEquals(null, onUi { c.sheet.app }, "the user's view is untouched")

            // Wait first, then make the probe's request.
            val run = "e2e${System.nanoTime() % 1_000_000}"
            val waiting = CoroutineScope(Dispatchers.IO).async {
                agent.call("wait_for_request", "serial" to serial, "apps" to listOf(PROBE), "text" to run, "timeout_s" to 60)
            }
            delay(500)
            shell("logcat -c")
            shell("am start -n $PROBE/com.ftspike.probe.ProbeActivity --es mode http --es run $run --es url http://example.com/$run --es auth 'Bearer $SECRET'")
            val result = waitFor(30_000) { shell("logcat -d -s Probe:I").lines().firstOrNull { "RESULT $run http" in it } }
            println("probe: $result")
            assertTrue(result != null && "PASS HTTP" in result, "the probe's request to example.com (is the phone online?): $result")
            val waited = waiting.await().ok().obj
            println("wait_for_request: $waited")
            assertFalse(waited["timedOut"]!!.jsonPrimitive.boolean, "wait_for_request timed out: $waited")
            val row = waited["request"]!!.jsonObject
            assertTrue(run in row["url"]!!.jsonPrimitive.content, "the probe's request: $row")
            val id = row["id"]!!.jsonPrimitive.long

            // get_request: Authorization masked, the secret nowhere in the result.
            val detail = waitFor(10_000) {
                val r = agent.call("get_request", "serial" to serial, "id" to id).ok()
                r.takeIf { auth(it.obj) != null }
            }
            assertNotNull(detail, "the request's headers")
            println("get_request: ${detail.text.take(1_500)}")
            assertEquals(SecretMask.MASK, auth(detail.obj))
            assertFalse(SECRET in detail.text, "the secret reached the agent")

            // Origin: a browser page is refused before MCP, even with the key.
            val origin = http.post("http://127.0.0.1:$port/mcp") {
                header(HttpHeaders.Authorization, "Bearer $key")
                header(HttpHeaders.Origin, "http://evil.example")
                contentType(ContentType.Application.Json)
                setBody("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""")
            }
            println("Origin request: ${origin.status}")
            assertEquals(403, origin.status.value)

            // Stop: idle, and the phone's VPN goes down within 5 s.
            val stopped = agent.call("stop_capture", "serial" to serial).ok()
            println("stop_capture: ${stopped.text}")
            val t0 = System.currentTimeMillis()
            assertTrue(waitUntil(5_000) { !ourVpnUp() }, "our VPN went down within 5 s")
            println("VPN down after ${System.currentTimeMillis() - t0} ms")
            val status = agent.call("capture_status", "serial" to serial).ok().obj
            println("capture_status after stop: $status")
            assertTrue(waitUntil(10_000) {
                agent.call("capture_status", "serial" to serial).ok().obj["state"]?.jsonPrimitive?.content == "idle"
            }, "capture idle")
            assertTrue(onUi { c.agentApps.value.isEmpty() }, "the agent's watch list is gone")
            println("activity: ${activityLog.events.value.joinToString("\n") { "${it.tool} ${it.call} ${it.summary} refused=${it.refused}" }}")
        }

        private val activityLog = AgentActivity()

        private suspend fun startServer(): Int {
            val captures = AgentCaptures(registry, { emptyList() }, { settings }, Dispatchers.IO)
            val gate = PermissionGate({ settings }, registry)
            val tools = AgentToolsImpl(captures, gate, registry, { settings }, appVersion = "e2e")
            settings = settings.copy(port = ServerSocket(0, 0, InetAddress.getLoopbackAddress()).use { it.localPort })
            val s = AgentServer(MutableStateFlow(settings), tools, activityLog, appVersion = "e2e").also { server = it }
            s.start()
            return (s.state.value as? ServerState.Listening)?.port ?: fail("server: ${s.state.value}")
        }

        private suspend fun connect(port: Int): Client {
            val c = Client(Implementation(name = "claude-code", version = "e2e"))
            c.connect(StreamableHttpClientTransport(http, "http://127.0.0.1:$port/mcp") { header(HttpHeaders.Authorization, "Bearer $key") })
            client = c
            return c
        }

        private fun auth(detail: JsonObject): String? = (detail["requestHeaders"] as? JsonArray)
            ?.map { it.jsonObject }?.firstOrNull { it["name"]?.jsonPrimitive?.content.equals("Authorization", ignoreCase = true) }
            ?.get("value")?.jsonPrimitive?.content

        private suspend fun install() {
            val out = adb.exec("-s", serial, "install", "-r", "-t", probeApk.toString())
            assertTrue("Success" in out.stdout, "install $PROBE: ${out.stdout} ${out.stderr}")
            probeInstalled = true
            shell("am force-stop $PROBE")
        }

        private suspend fun ourVpnUp(): Boolean {
            val owners = PhoneSetup.vpnOwnerUids(runner.run("dumpsys connectivity", 30_000).output)
            val ours = setup.packageUids().entries.firstOrNull { COMPANION_PACKAGE in it.value }?.key ?: return false
            return ours in owners
        }

        private suspend fun shell(cmd: String): String = adb.exec("-s", serial, "shell", cmd).stdout

        private suspend fun <T> onUi(block: () -> T): T = withContext(ui) { block() }

        override fun close() = runBlocking<Unit> {
            runCatching { client?.close() }
            http.close()
            withTimeoutOrNull(10_000) { server?.stop() }
            controller?.let { c -> withContext(ui) { c.close() } }
            withTimeoutOrNull(30_000) {
                while (own?.state?.value?.let { it !is SessionState.Off } == true) delay(200)
            }
            withTimeoutOrNull(30_000) { own?.stop() }
            uiScope.cancel()
            sessionScope.cancel()
            executor.shutdownNow()
            if (probeInstalled) {
                shell("am force-stop $PROBE")
                adb.exec("-s", serial, "uninstall", PROBE)
            }
            when {
                Files.isRegularFile(savedCa) -> adb.exec("-s", serial, "push", savedCa.toString(), CaptureSession.CA_DEVICE_PATH)
                !phoneHadCa -> shell("rm -f ${CaptureSession.CA_DEVICE_PATH}")
            }
            caDir.toFile().deleteRecursively()
        }
    }

    private companion object {
        const val PROBE = "com.ftspike.probe"
        const val SECRET = "e2e-secret-4f9c"
    }
}

private suspend fun Client.call(name: String, vararg args: Pair<String, Any?>): CallToolResult {
    val json = JsonObject(args.associate { (k, v) -> k to toJson(v) })
    return callTool(CallToolRequest(CallToolRequestParams(name = name, arguments = json)))
}

private fun toJson(v: Any?): JsonElement = when (v) {
    null -> kotlinx.serialization.json.JsonNull
    is String -> JsonPrimitive(v)
    is Number -> JsonPrimitive(v)
    is Boolean -> JsonPrimitive(v)
    is List<*> -> JsonArray(v.map(::toJson))
    else -> error("unsupported $v")
}

private val CallToolResult.text: String get() = (content.single() as TextContent).text
private val CallToolResult.obj: JsonObject get() = Json.parseToJsonElement(text).jsonObject

private fun CallToolResult.ok(): CallToolResult = apply { assertTrue(isError != true, "expected success, got $text") }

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
