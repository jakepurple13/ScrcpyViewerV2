package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.ShellRunner
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.apps.DeviceApps
import com.programmersbox.scrcpyviewer.capture.CompanionInstaller
import com.programmersbox.scrcpyviewer.capture.CompanionStatus
import com.programmersbox.scrcpyviewer.capture.FakeAdb
import com.programmersbox.scrcpyviewer.capture.FakeShell
import com.programmersbox.scrcpyviewer.capture.InstalledPackage
import com.programmersbox.scrcpyviewer.database.AppDataAccess
import com.programmersbox.scrcpyviewer.database.DeviceDatabase
import com.programmersbox.scrcpyviewer.database.DeviceDatabases
import com.programmersbox.scrcpyviewer.database.RootProbe
import com.programmersbox.scrcpyviewer.database.RootState
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.mirror.apps.InstalledApps
import com.programmersbox.scrcpyviewer.ui.mirror.database.DatabaseController
import com.programmersbox.scrcpyviewer.ui.mirror.network.CaptureRegistry
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeCapture
import com.programmersbox.scrcpyviewer.ui.mirror.network.FakeSetup
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkController
import com.programmersbox.scrcpyviewer.ui.mirror.network.exchange
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Frame times around tab switches in the quick actions sheet, with motion on and realistic data: 434 installed packages
 * (76 on uid 1000), 120 listed apps, 2,000 stored exchanges of the watched app, and an open database. The UI thread is
 * the test's: it pumps the window's coroutines (as the EDT would) and renders. Device fakes record their threads.
 */
class SheetTabSwitchPerfTest {
    private val uiThread = Thread.currentThread()
    private val deviceThreads = CopyOnWriteArrayList<Pair<String, Thread>>()

    private fun device(call: String) {
        deviceThreads += call to Thread.currentThread()
    }

    private val noAdb = object : AdbClient(adbPath = { error("no adb") }) {}

    private val listed: List<DeviceApp> = List(120) { i ->
        DeviceApp("com.example.app$i", "App $i", system = i % 3 == 0, "1.$i", i.toLong(), debuggable = i == 7)
    }
    private val watched = listed[7]

    private val phonePackages: List<InstalledPackage> = buildList {
        listed.forEachIndexed { i, a -> add(InstalledPackage(a.packageName, listOf(10_100 + i), a.system, a.debuggable)) }
        repeat(76) { add(InstalledPackage("android.shared.p$it", listOf(1000), system = true)) }
        repeat(434 - size) { add(InstalledPackage("com.vendor.service$it", listOf(11_000 + it), system = true)) }
    }

    private inner class Setup : FakeSetup() {
        override suspend fun installedPackages(): List<InstalledPackage> {
            device("installedPackages")
            return phonePackages
        }

        override suspend fun packageUids(): Map<Int, List<String>> {
            device("packageUids")
            val byUid = LinkedHashMap<Int, MutableList<String>>()
            phonePackages.forEach { p -> p.uids.forEach { byUid.getOrPut(it) { mutableListOf() } += p.name } }
            return byUid
        }

        override suspend fun otherVpn(): String? {
            device("otherVpn")
            return null
        }
    }

    private inner class Installer : CompanionInstaller(FakeAdb(), FakeShell(), "serial", Path.of("companion.apk"), 1) {
        override suspend fun status(): CompanionStatus {
            device("companion status")
            return CompanionStatus.Current
        }
    }

    private inner class Probe : RootProbe(FakeShell()) {
        override suspend fun detect(): RootState {
            device("root detect")
            return RootState.None
        }
    }

    private inner class Apps : DeviceApps(noAdb, "SER", { null }, "5.0") {
        override suspend fun list(): List<DeviceApp> {
            device("apps list")
            return listed
        }
    }

    private inner class Databases(dir: Path) : DeviceDatabases(noAdb, ShellRunner(noAdb, "s"), "s") {
        private val fixture = dir.resolve("fixture.db").also { f ->
            DriverManager.getConnection("jdbc:sqlite:$f").use { c ->
                c.createStatement().use { s ->
                    s.execute("CREATE TABLE notes (id INTEGER PRIMARY KEY, title TEXT NOT NULL, pinned INTEGER NOT NULL DEFAULT 0)")
                    s.execute(
                        "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 1200) " +
                            "INSERT INTO notes SELECT i, 'note ' || i, i % 2 FROM n",
                    )
                }
            }
        }

        override suspend fun list(access: AppDataAccess): List<DeviceDatabase> {
            device("db list")
            return listOf(DeviceDatabase("notes.db", 4096, null, false))
        }

        override suspend fun pull(access: AppDataAccess, db: DeviceDatabase, into: Path): Path {
            device("db pull")
            Files.createDirectories(into)
            return Files.copy(fixture, into.resolve(db.name), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }

        override suspend fun fingerprint(access: AppDataAccess, db: String): String {
            device("db fingerprint")
            return "100:1"
        }

        override suspend fun isRunning(pkg: String): Boolean {
            device("pidof")
            return false
        }

        override suspend fun forceStop(pkg: String) = device("force stop")
    }

    private class Rig(val qa: QuickActions, val scheduler: TestCoroutineScheduler, val scope: CoroutineScope, val capture: FakeCapture)

    private fun rig(widths: SheetWidths): Rig {
        val scheduler = TestCoroutineScheduler()
        val ui = StandardTestDispatcher(scheduler)
        val scope = CoroutineScope(SupervisorJob() + ui)
        val explorer = AppExplorer(Apps(), null, scope) {}
        val setup = Setup()
        val shared = InstalledApps(setup::installedPackages, scope)
        val temp = Files.createTempDirectory("tabperf")
        val db = DatabaseController(
            devices = Databases(Files.createTempDirectory(temp, "fx")), probe = Probe(), apps = { explorer.listed },
            tempRoot = temp.resolve("work"), parentScope = scope, notify = {}, launch = {}, installedApps = shared,
        )
        lateinit var capture: FakeCapture
        val network = NetworkController(
            serial = "SER", installer = Installer(), setup = setup,
            sessionFactory = { sink -> FakeCapture(sink).also { capture = it } }, probe = Probe(), apps = { explorer.listed },
            parentScope = scope, registry = CaptureRegistry(scope), notify = {}, telemetry = FakeTelemetry(), autoStart = false,
            saveAutoStart = {}, installedApps = shared,
        )
        val adb = object : AdbClient(adbPath = { error("no adb") }) {
            override suspend fun shell(serial: String, cmd: String): String {
                device("shell $cmd")
                return ""
            }
        }
        val qa = QuickActions(DeviceQuickActions(adb, "SER"), scope, serial = "SER", widths = widths, apps = explorer, database = db, network = network) {}
        return Rig(qa, scheduler, scope, capture)
    }

    private class Switch(val from: SheetTab, val to: SheetTab, val frames: List<Double>) {
        val worst get() = frames.max()
        val mean get() = frames.average()
        override fun toString() = "%s→%s worst %.1f ms, mean %.1f ms, over 16 ms: %d".format(from, to, worst, mean, frames.count { it > 16.0 })
    }

    private class Result(val plain: List<Switch>, val heavy: List<Switch>, val heavyPerCycle: Int) {
        /** The first cycles warm the JIT up; the rest is what a user feels on each switch. */
        val plainWorst get() = plain.drop(WARM_CYCLES * 2).maxOf { it.worst }
        val heavyWorst get() = heavy.drop(WARM_CYCLES * heavyPerCycle).maxOf { it.worst }

        /**
         * The 75th percentile of the switches' worst frames: what a switch usually costs at its worst, without the odd
         * GC pause or scheduler hiccup a single max would fail a test on.
         */
        val plainTypical get() = p75(plain.drop(WARM_CYCLES * 2).map { it.worst })
        val heavyTypical get() = p75(heavy.drop(WARM_CYCLES * heavyPerCycle).map { it.worst })

        private fun p75(values: List<Double>) = values.sorted()[(values.size * 3 / 4).coerceAtMost(values.size - 1)]
    }

    /**
     * Opens the sheet in [window] (true: the mirror window's content, growing and shrinking around each switch as
     * [MirrorWindow] does; false: the panel alone), loads the data, then [CYCLES] times switches through [heavyOrder]
     * (back to Actions after it) and Actions ⇄ Apps, timing each frame's UI-thread work (coroutines due, then the render).
     * [live] feeds two exchanges every 100 ms; [detail] opens a [bodyItems]-item JSON response on that detail tab.
     */
    private fun measure(
        window: Boolean,
        live: Boolean = false,
        detail: com.programmersbox.scrcpyviewer.ui.mirror.network.DetailTab? = null,
        widths: SheetWidths = SheetWidths(),
        /** Items in the open response's JSON list: 1,500 is about 150 KB, 15,000 about 1.5 MB. */
        bodyItems: Int = 1_500,
        heavyOrder: List<SheetTab> = listOf(SheetTab.Database, SheetTab.Network, SheetTab.Database, SheetTab.Actions),
    ): Result {
        val r = rig(widths)
        val height = 900
        val stagePx = 700
        fun windowFor(tab: SheetTab) = stagePx + SIDE_TOOLBAR_WIDTH.value.toInt() + widths[tab].value.toInt()
        val windowWidth = mutableIntStateOf(if (window) windowFor(SheetTab.Actions) else 2200)
        val pinned = mutableStateOf<Int?>(null)
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(windowWidth.intValue, height)
        }
        val videoFrame = mutableStateOf<com.programmersbox.scrcpyviewer.media.VideoFrame?>(null)
        // The scene's effects run on the window's dispatcher, pumped on this thread before each render, as the EDT runs them.
        val uiDispatcher = r.scope.coroutineContext[kotlin.coroutines.ContinuationInterceptor]!!
        val scene = ImageComposeScene(2200, height, Density(1f), uiDispatcher) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides false, LocalWindowInfo provides info) {
                    Surface(Modifier.width(windowWidth.intValue.dp).fillMaxHeight()) {
                        if (window) {
                            val qa = r.qa
                            val narrow = QuickActionsUiState(open = qa.open, enabled = qa.enabled, tab = qa.shownTab, widths = qa.sheetWidths)
                            MirrorContent(
                                MirrorUiState(
                                    model = "Galaxy A15", details = "", status = com.programmersbox.scrcpyviewer.scrcpy.SessionStatus.Running,
                                    frameSize = IntSize(1080, 2340), quickActions = narrow,
                                ),
                                videoFrame, {}, {}, {}, {}, {}, {},
                                quickActionsPanelState = { qa.uiState },
                                onQuickAction = qa::onEvent,
                                pinnedStageWidth = pinned.value,
                                database = qa.database,
                                network = qa.network,
                            )
                        } else {
                            QuickActionsPanel(
                                r.qa.uiState, r.qa::onEvent, console = null, motion = true, database = r.qa.database, network = r.qa.network,
                            )
                        }
                    }
                }
            }
        }
        var time = 0L
        var frameCount = 0
        var liveFrom = 0L
        fun frame(): Double {
            // Device threads finish what they were given, as they would between real frames.
            Thread.sleep(2)
            if (live && ++frameCount % 6 == 0 && liveFrom > 0) repeat(2) { r.capture.onExchange(exchange(liveFrom++, 10_107, url = "https://api.example.com/v1/live/$liveFrom")) }
            val start = System.nanoTime()
            r.scheduler.advanceTimeBy(16)
            r.scheduler.runCurrent()
            time += 16_000_000
            scene.render(time).close()
            return (System.nanoTime() - start) / 1e6
        }
        try {
            r.qa.onSessionStatus(com.programmersbox.scrcpyviewer.scrcpy.SessionStatus.Running)
            r.qa.toggleSheet()
            repeat(20) { frame() }
            // Watch the debug app with 2,000 stored exchanges; open its database.
            val net = r.qa.network!!
            net.loadInstalled()
            repeat(10) { frame() }
            net.sheet.app = watched
            net.start()
            repeat(10) { frame() }
            repeat(2_000) { i -> r.capture.onExchange(exchange(i + 1L, 10_107, url = "https://api.example.com/v1/items/$i")) }
            if (detail != null) {
                // The last request returned a 150 KB JSON list, and it is open in the detail pane.
                val json = (1..bodyItems).joinToString(",", "{\"items\":[", "]}") { """{"id":$it,"title":"Item number $it","pinned":${it % 2 == 0},"tags":["a","b"]}""" }
                val body = com.programmersbox.scrcpyviewer.capture.BodyTap().also { val b = json.toByteArray(); it.append(b, 0, b.size) }
                r.capture.onExchange(
                    exchange(2_001L, 10_107, url = "https://api.example.com/v1/items")
                        .copy(responseBody = body, responseHeaders = listOf("Content-Type" to "application/json")),
                )
            }
            r.qa.database!!.pick(watched)
            repeat(40) { frame() }
            if (detail != null) {
                net.sheet.detailTab = detail
                r.qa.onEvent(QuickActionEvent.SelectTab(SheetTab.Network))
                repeat(40) { frame() }
                fun nodes() = buildList<androidx.compose.ui.semantics.SemanticsNode> {
                    fun walk(n: androidx.compose.ui.semantics.SemanticsNode) {
                        add(n)
                        n.children.forEach(::walk)
                    }
                    scene.semanticsOwners.forEach { walk(it.rootSemanticsNode) }
                }
                fun textOf(n: androidx.compose.ui.semantics.SemanticsNode) =
                    n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).orEmpty().joinToString { it.text }
                // Click the request (the newest row): the detail pushes over the list.
                val row = nodes().first { n ->
                    n.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Text).orEmpty().any { it.text == "/v1/items" }
                }.boundsInRoot.center
                scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Move, row, type = androidx.compose.ui.input.pointer.PointerType.Mouse)
                scene.sendPointerEvent(
                    androidx.compose.ui.input.pointer.PointerEventType.Press, row, type = androidx.compose.ui.input.pointer.PointerType.Mouse,
                    button = androidx.compose.ui.input.pointer.PointerButton.Primary,
                )
                scene.sendPointerEvent(
                    androidx.compose.ui.input.pointer.PointerEventType.Release, row, type = androidx.compose.ui.input.pointer.PointerType.Mouse,
                    button = androidx.compose.ui.input.pointer.PointerButton.Primary,
                )
                repeat(40) { frame() }
                check(net.sheet.selected == 2_001L) { "selected ${net.sheet.selected}" }
                net.sheet.detailTab = detail
                repeat(20) { frame() }
                val texts = nodes().map(::textOf)
                check(texts.any { "Item number 1" in it }) { "the response isn't shown: ${texts.take(40)}" }
                r.qa.onEvent(QuickActionEvent.SelectTab(SheetTab.Actions))
                repeat(40) { frame() }
            }
            check(net.sheet.appRows.size == 2_000 + (if (detail != null) 1 else 0)) { "stored ${net.sheet.appRows.size}" }
            check(r.qa.database!!.db != null) { "no database open" }
            liveFrom = 10_000L

            fun switch(to: SheetTab): Switch {
                val from = r.qa.shownTab
                val start = System.nanoTime()
                r.qa.onEvent(QuickActionEvent.SelectTab(to))
                val event = (System.nanoTime() - start) / 1e6
                val frames = mutableListOf<Double>()
                if (window) {
                    // MirrorWindow: the stage is pinned while the window grows or shrinks by the sheet's change, then let go.
                    val a = windowFor(from)
                    val b = windowFor(to)
                    pinned.value = stagePx
                    for (i in 1..GROW_FRAMES) {
                        windowWidth.intValue = a + (b - a) * i / GROW_FRAMES
                        frames += frame()
                    }
                    pinned.value = null
                }
                while (frames.size < FRAMES_PER_SWITCH) frames += frame()
                frames[0] += event
                return Switch(from, to, frames)
            }

            val plain = mutableListOf<Switch>()
            val heavy = mutableListOf<Switch>()
            repeat(CYCLES) {
                heavyOrder.forEach { heavy += switch(it) }
                if (r.qa.shownTab != SheetTab.Actions) switch(SheetTab.Actions)
                plain += switch(SheetTab.Apps)
                plain += switch(SheetTab.Actions)
            }
            val result = Result(plain, heavy, heavyOrder.size)
            println("=== tab switch frame times (ms), ${if (window) "mirror window" else "panel"} ===")
            heavy.forEachIndexed { i, s -> println("heavy[$i] $s") }
            plain.forEachIndexed { i, s -> println("plain[$i] $s") }
            println(
                "plain worst %.1f ms (p75 %.1f), heavy worst %.1f ms (p75 %.1f)"
                    .format(result.plainWorst, result.plainTypical, result.heavyWorst, result.heavyTypical),
            )
            return result
        } finally {
            runCatching { scene.close() } // a closing scene can throw over a failure; keep the failure
            r.scope.cancel()
        }
    }

    private fun assertNoDeviceCallOnUi() {
        // DeviceQuickActions' toggle read goes through AdbClient.shell, which the fake overrides: it is not under test.
        val onUi = deviceThreads.filter { it.second == uiThread && !it.first.startsWith("shell ") && it.first != "apps list" }.map { it.first }.distinct()
        assertTrue(onUi.isEmpty(), "device calls on the UI thread: $onUi")
    }

    /**
     * The hand test that froze: capture running, a big JSON response open beside the request list (Response or
     * Preview), a table open on the Data tab, then Network ⇄ Data. Each switch's worst frame stays under twice a plain
     * switch's (Actions ⇄ Apps, same run), and no body is decoded, parsed or highlighted on the UI thread.
     */
    @Test
    fun `capturing with a big response open, Network and Data switches are as smooth as a plain switch`() {
        val bodyThreads = CopyOnWriteArrayList<Pair<Int, Thread>>()
        com.programmersbox.scrcpyviewer.ui.mirror.network.BodyWork.observer = { size, thread -> bodyThreads += size to thread }
        try {
            val order = listOf(SheetTab.Network, SheetTab.Database)
            for (detail in listOf(com.programmersbox.scrcpyviewer.ui.mirror.network.DetailTab.Response, com.programmersbox.scrcpyviewer.ui.mirror.network.DetailTab.Preview)) {
                for (items in BODY_ITEMS) {
                    println("--- $detail, $items items")
                    // The hand test's widths: Data and Network 1200 dp, so the request list and its detail show side by side.
                    val r = measure(window = true, live = true, detail = detail, bodyItems = items, heavyOrder = order, widths = HAND_TEST_WIDTHS)
                    assertTrue(
                        r.heavyTypical < 2 * r.plainTypical,
                        "$detail, $items items: Network ⇄ Data worst frames (p75) %.1f ms, plain %.1f ms".format(r.heavyTypical, r.plainTypical),
                    )
                }
            }
        } finally {
            com.programmersbox.scrcpyviewer.ui.mirror.network.BodyWork.observer = null
        }
        assertTrue(bodyThreads.any { it.first > com.programmersbox.scrcpyviewer.ui.mirror.network.SYNC_BODY_BYTES }, "the big bodies went through renderBody")
        assertTrue(
            bodyThreads.none { it.second == uiThread && it.first > com.programmersbox.scrcpyviewer.ui.mirror.network.SYNC_BODY_BYTES },
            "a big body was worked out on the UI thread",
        )
        assertNoDeviceCallOnUi()
    }

    private companion object {
        /** The hand test's saved widths (settings.json), clamped as the app reads them. */
        val HAND_TEST_WIDTHS = SheetWidths.fromSettings(529, 400, 817, 440, database = 1672, network = 1253)
        /** About 150 KB and 1.5 MB of JSON. */
        val BODY_ITEMS = listOf(1_500, 15_000)
        const val CYCLES = 8
        // Half the cycles: the first measurement in a JVM is still compiling hot paths into its third cycle.
        const val WARM_CYCLES = 4
        const val FRAMES_PER_SWITCH = 40
        const val GROW_FRAMES = 20
    }
}
