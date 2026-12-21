package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.capture.BodyTap
import com.programmersbox.scrcpyviewer.capture.COMPANION_PACKAGE
import com.programmersbox.scrcpyviewer.capture.InstalledPackage
import com.programmersbox.scrcpyviewer.capture.CompanionStatus
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.capture.Kind
import com.programmersbox.scrcpyviewer.capture.Timing
import com.programmersbox.scrcpyviewer.capture.WsMessage
import com.programmersbox.scrcpyviewer.database.RootState
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.settings.helpScene
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.EmptyCoroutineContext

val NOTES = DeviceApp("com.example.notes", "Notes", false, "2.4.0", 24, debuggable = true)
val CHROME = DeviceApp("com.android.chrome", "Chrome", true, "131", 677)
val MAPS = DeviceApp("com.example.maps", "Maps", false, "1.0", 1)
internal const val NOTES_UID = 10_001

/** A [NetworkController] over the fakes, on a test scheduler that [advance] runs (it never runs on its own). */
class NetRig(
    status: CompanionStatus = CompanionStatus.Current,
    vpn: String? = null,
    root: RootState = RootState.None,
    bodyBudget: Long = NetworkController.BODY_BUDGET,
    apps: List<DeviceApp> = listOf(NOTES, CHROME),
    agentTakeBack: (String) -> Unit = {},
    radios: com.programmersbox.scrcpyviewer.capture.PhoneRadios? = null,
    onUsb: () -> Boolean = { true },
    repair: com.programmersbox.scrcpyviewer.capture.RadioRepair? = null,
) {
    val scheduler = TestCoroutineScheduler()
    val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(scheduler))
    val installer = FakeInstaller(current = status)
    val setup = FakeSetup(vpn = vpn, uids = mapOf(NOTES_UID to NOTES.packageName, 10_002 to CHROME.packageName))
    val notes = CopyOnWriteArrayList<String>()
    val registry = CaptureRegistry(scope)
    lateinit var capture: FakeCapture
    val controller = NetworkController(
        serial = "serial",
        installer = installer,
        setup = setup,
        sessionFactory = { sink -> FakeCapture(sink).also { capture = it } },
        probe = FakeProbe(root),
        apps = { apps },
        parentScope = scope,
        registry = registry,
        notify = { notes += it },
        telemetry = FakeTelemetry(),
        autoStart = false,
        saveAutoStart = {},
        io = EmptyCoroutineContext,
        computerName = { "Studio" },
        bodyBudget = bodyBudget,
        agentTakeBack = agentTakeBack,
        radios = radios,
        onUsb = onUsb,
        radioRepair = repair,
    )

    init {
        advance()
    }

    /** Runs what is due, then one flush interval. */
    fun advance(ms: Long = NetworkController.FLUSH_MS + 1) {
        scheduler.runCurrent()
        scheduler.advanceTimeBy(ms)
        scheduler.runCurrent()
    }

    /** Starts watching Notes in the sheet's view and feeds [exchanges] through one flush. */
    fun watching(exchanges: List<Exchange> = sampleExchanges()): NetRig {
        controller.refreshCompanion()
        controller.sheet.app = NOTES
        controller.start()
        advance()
        exchanges.forEach(capture.onExchange)
        advance()
        return this
    }

    fun close() {
        scope.cancel()
    }
}

private fun tap(text: String) = BodyTap().also { val b = text.toByteArray(); it.append(b, 0, b.size) }

private fun ex(
    id: Long,
    method: String,
    url: String,
    status: Int?,
    kind: Kind = Kind.Http,
    req: List<Pair<String, String>> = emptyList(),
    res: List<Pair<String, String>> = emptyList(),
    reqBody: String? = null,
    resBody: String? = null,
    ws: List<WsMessage> = emptyList(),
    total: Long? = 182,
    down: Long = 4_301,
    error: String? = null,
    uid: Int = NOTES_UID,
) = Exchange(
    id = id, uid = uid, method = method, url = url, host = java.net.URI(url).host ?: url, status = status, kind = kind,
    requestHeaders = req, responseHeaders = res, requestBody = reqBody?.let(::tap), responseBody = resBody?.let(::tap),
    wsMessages = ws, startedAt = 1_780_000_000_000L + id * 1_000, timing = Timing(24, 31, total?.let { it * 2 / 3 }, total),
    bytesUp = 300, bytesDown = down, error = error,
)

/** The mockup's Notes traffic: JSON GET and POST, a websocket, an encrypted tunnel, a 409, a 500 and a pending GET. */
internal fun sampleExchanges(): List<Exchange> = listOf(
    ex(
        1, "GET", "https://api.example.com/v1/notes?folder=all&limit=50", 200,
        req = listOf("Accept" to "application/json", "Authorization" to "Bearer eyJhbGciOiJIUzI1NiJ9", "User-Agent" to "okhttp/4.12.0"),
        res = listOf("Content-Type" to "application/json; charset=utf-8", "Cache-Control" to "private, max-age=0"),
        resBody = """{"notes":[{"id":1,"title":"Grocery run","pinned":true,"folder":{"id":1,"name":"Home"}},""" +
            """{"id":2,"title":"Release checklist","pinned":true,"folder":null}],"next_cursor":"c_9f12","total":12}""",
    ),
    ex(
        2, "GET", "wss://sync.example.com/v2/socket?device=a15", 101, kind = Kind.WebSocket,
        req = listOf("Upgrade" to "websocket", "Connection" to "Upgrade"), res = listOf("Upgrade" to "websocket"),
        ws = listOf(
            WsMessage(true, 1, """{"op":"hello","v":2}""", 20, 1_780_000_002_100L),
            WsMessage(false, 1, """{"op":"welcome","session":"s_44a1"}""", 36, 1_780_000_002_180L),
            WsMessage(false, 1, """{"op":"note.updated","id":2,"rev":17}""", 38, 1_780_000_004_990L),
        ),
        total = null, down = 94,
    ),
    ex(3, "CONNECT", "https://firebaselogging-pa.googleapis.com", null, kind = Kind.Encrypted, total = 180, down = 3_100),
    ex(
        4, "POST", "https://api.example.com/v1/notes", 201,
        req = listOf("Content-Type" to "application/json"), res = listOf("Content-Type" to "application/json"),
        reqBody = """{"title":"Parking","body":"Level 3, row F","pinned":false}""", resBody = """{"id":13,"title":"Parking"}""",
        total = 240, down = 612,
    ),
    ex(
        5, "PATCH", "https://api.example.com/v1/notes/2", 409,
        res = listOf("Content-Type" to "application/problem+json"), reqBody = """{"pinned":true,"rev":16}""",
        resBody = """{"type":"conflict","title":"Note changed on another device","current_rev":17}""", total = 133, down = 214,
    ),
    ex(6, "GET", "https://api.example.com/v1/folders", 500, resBody = """{"error":"upstream timeout"}""", total = 812, down = 91),
    ex(7, "GET", "https://api.example.com/v1/notes/13", null, total = null, down = 0),
)

/**
 * A rig whose phone lists the Galaxy A15's kinds of packages: Notes (a debug build), Maps, Chrome (a system app), and
 * packages the Apps tab never lists, three of them on the shared uid 1000, plus the companion.
 */
internal fun pickerRig(): NetRig = NetRig(apps = listOf(NOTES, CHROME, MAPS)).also { r ->
    r.setup.shared = mapOf(1000 to listOf("android", "com.android.keychain", "com.samsung.oda.service"))
    r.setup.installed = listOf(
        InstalledPackage(NOTES.packageName, listOf(NOTES_UID), system = false),
        InstalledPackage(MAPS.packageName, listOf(10_003), system = false),
        InstalledPackage(CHROME.packageName, listOf(10_002), system = true),
        InstalledPackage("android", listOf(1000), system = true),
        InstalledPackage("com.android.keychain", listOf(1000), system = true),
        InstalledPackage("com.samsung.oda.service", listOf(1000), system = true),
        InstalledPackage("com.google.android.gms", listOf(10_233), system = true),
        InstalledPackage(COMPANION_PACKAGE, listOf(10_346), system = false),
    )
}

/** The Network tab of [rig]'s controller in a window [width] wide (the panel takes all of it). */
fun netScene(rig: NetRig, width: Int, height: Int = 700, motion: Boolean = false, content: (@Composable () -> Unit)? = null): SceneDriver =
    helpScene(width, height) {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, height)
        }
        CompositionLocalProvider(LocalReduceMotion provides !motion, LocalWindowInfo provides info) {
            Box(Modifier.width(width.dp).fillMaxHeight()) {
                content?.invoke() ?: NetworkSheetTab(rig.controller, width.dp, motion)
            }
        }
    }.also { it.frames(30) }
