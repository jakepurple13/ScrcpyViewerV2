package com.programmersbox.scrcpyviewer.ui.settings

import com.programmersbox.scrcpyviewer.capture.noCompanionSaver
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.actions.AiSkillInstaller
import com.programmersbox.scrcpyviewer.APP_VERSION
import com.programmersbox.scrcpyviewer.agent.AgentAccess
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolBuild
import com.programmersbox.scrcpyviewer.capture.ApkSaveState
import com.programmersbox.scrcpyviewer.capture.CompanionEdition
import com.programmersbox.scrcpyviewer.ui.common.LocalSharer
import com.programmersbox.scrcpyviewer.ui.common.Sharer
import dev.nucleusframework.share.ShareAnchor
import dev.nucleusframework.share.ShareRequest
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolFailure
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolPlatform
import com.programmersbox.scrcpyviewer.bugreport.trace.ToolState
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorManifest
import com.programmersbox.scrcpyviewer.presets.PresetStore
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.telemetry.Telemetry
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.bugreport.FakeTraceTool
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import com.programmersbox.scrcpyviewer.ui.common.revealLabel
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.update.UpdateUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Settings › Tools: the trace processor row in each state, its inline remove question, and search. */
class ToolsSettingsTest {
    private val build = TraceProcessorManifest.builds.getValue(ToolPlatform.MacArm64)
    private val path: Path = Path.of("/data/tools/trace_processor/v59.1/trace_processor_shell")
    private val ready = ToolState.Ready(path, "v59.1", build.bytes)

    @Test
    fun `the row's lines read as the brief says`() {
        assertEquals("v59.1 · 14.4 MB · used for the Trace section", installedLine("v59.1", build.bytes))
        assertEquals("Not downloaded · 14.4 MB when needed", notDownloadedLine(build.bytes))
    }

    @Test
    fun `each tool state picks its row, and Checking waits for the first scan`() {
        fun kind(s: ToolState, scanned: Boolean = true, confirm: Boolean = false, b: ToolBuild? = build) =
            toolsKind(ToolsUiState(s, scanned, b), confirm)
        assertEquals(ToolsKind.Checking, kind(ToolState.NotDownloaded, scanned = false))
        assertEquals(ToolsKind.NotDownloaded, kind(ToolState.NotDownloaded))
        assertEquals(ToolsKind.Downloading, kind(ToolState.Downloading(1, 2, 0)))
        assertEquals(ToolsKind.Verifying, kind(ToolState.Verifying))
        assertEquals(ToolsKind.Installed, kind(ready))
        assertEquals(ToolsKind.ConfirmRemove, kind(ready, confirm = true))
        assertEquals(ToolsKind.Installed, kind(ToolState.UpdateAvailable(ready, build)))
        assertEquals(ToolsKind.Failed, kind(ToolState.Failed(ToolFailure.Offline)))
        assertEquals(ToolsKind.Unavailable, kind(ToolState.Failed(ToolFailure.Unsupported)))
        assertEquals(ToolsKind.Unavailable, kind(ToolState.NotDownloaded, b = null))
    }

    @Test
    fun `settings search finds the trace processor by its name and by perfetto`() {
        for (query in listOf("trace processor", "perfetto", "Tools")) {
            val hits = searchSettings(settingsCategories, query)
            assertTrue(
                hits.any { it.category.id == SettingsCategoryId.Tools && it.entries.any { e -> e.id == TRACE_PROCESSOR_ENTRY_ID } },
                "\"$query\" finds the row",
            )
        }
    }

    @Test
    fun `the view model removes and cancels through the tool, and shows its state`() {
        val dir = Files.createTempDirectory("tools-vm")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val tool = FakeTraceTool(initial = ready)
        val vm = SettingsViewModel(
            AppSettings(dir.resolve("settings.json")), PresetStore(dir.resolve("presets.json"), scope),
            object : SettingsAdb {
                override fun bundledAdb(): Path = dir.resolve("adb")
                override suspend fun version(path: Path): String? = null
                override fun restartTracker() = Unit
            },
            AiSkillInstaller(dir.resolve("home"), dir.resolve("inbox"), dir.resolve("actions.json")),
            Telemetry.Noop, AgentAccess.None, tool, noCompanionSaver(), com.programmersbox.scrcpyviewer.remote.RemoteDevices.None, scope,
        )
        val shown = runBlocking { withTimeout(5_000) { vm.state.first { it.tools.trace == ready } } }
        assertEquals(build, shown.tools.build)
        vm.removeTraceTool()
        assertEquals(1, tool.removes)
        assertEquals(ToolState.NotDownloaded, tool.state.value)
        val after = runBlocking { withTimeout(5_000) { vm.state.first { it.tools.trace == ToolState.NotDownloaded } } }
        assertEquals(ToolState.NotDownloaded, after.tools.trace)
        vm.cancelTraceTool()
        assertEquals(1, tool.cancels)
        scope.cancel()
    }

    private val windowInfo = object : WindowInfo {
        override val isWindowFocused = true
        override val containerSize get() = IntSize(1000, 800)
    }

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            if (!node.config.isClearingSemantics) node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.has(label: String): Boolean = label in texts() || children.any { it.has(label) }
    private fun SceneDriver.shows(label: String) = nodes().any { label in it.texts() && it.size.width > 0 }

    private fun SceneDriver.click(label: String) {
        val node = assertNotNull(nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.size.width > 0 && it.has(label) }, "no $label to click")
        node.config[SemanticsActions.OnClick].action?.invoke()
        frames(120)
    }

    /** The Tools page driven by [tool], as the real screen wires it. */
    private fun page(tool: FakeTraceTool, onReveal: (Path) -> Unit = {}, block: SceneDriver.() -> Unit) = onEdt {
        val actions = SettingsActions(
            onToolsDownload = { Thread { runBlocking { tool.download() } }.start() },
            onToolsCancel = tool::cancel,
            onToolsRemove = { runBlocking { tool.remove() } },
            onToolsReveal = onReveal,
        )
        val driver = SceneDriver(ImageComposeScene(1000, 800, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides windowInfo) {
                    Surface {
                        Box(Modifier.width(1000.dp).height(800.dp)) {
                            val state by tool.state.collectAsState()
                            val scanned by tool.scanned.collectAsState()
                            SettingsContent(
                                SettingsUiState(tools = ToolsUiState(state, scanned, tool.build), companion = CompanionUiState(phoneAvailable = false, wearAvailable = false)), UpdateUiState(),
                                SettingsNav(selected = SettingsCategoryId.Tools), actions,
                            )
                        }
                    }
                }
            }
        })
        try {
            driver.frames(120)
            driver.block()
        } finally {
            driver.scene.close()
        }
    }

    @Test
    fun `Ready shows its line and location, and Remove asks inline before deleting`() {
        val tool = FakeTraceTool(initial = ready)
        page(tool) {
            assertTrue(shows(installedLine("v59.1", build.bytes)), "the ready line")
            assertTrue(shows(path.toString()), "the location")
            click("Remove")
            assertTrue(shows(TOOLS_REMOVE_QUESTION), "the question")
            assertEquals(0, tool.removes)
            click("Keep")
            assertTrue(shows(installedLine("v59.1", build.bytes)), "Keep goes back")
            assertEquals(0, tool.removes)
            click("Remove")
            click("Remove")
            assertEquals(1, tool.removes)
            assertEquals(ToolState.NotDownloaded, tool.state.value)
            frames(120)
            assertTrue(shows(notDownloadedLine(build.bytes)), "now not downloaded")
            assertTrue(shows("Download"), "with a Download button")
        }
    }

    @Test
    fun `Show in folder hands the installed path to the opener`() {
        val opened = mutableListOf<Path>()
        page(FakeTraceTool(initial = ready), onReveal = { opened.add(it) }) {
            click(revealLabel(OpenPlatform.current()))
            assertEquals(listOf(path), opened)
        }
    }

    @Test
    fun `Checking shows until the scan is done`() {
        val tool = FakeTraceTool(initial = ToolState.NotDownloaded, scanned = false)
        page(tool) {
            assertTrue(shows(TOOLS_CHECKING))
            assertTrue(!shows("Download"))
            tool.state.value = ready
            tool.scanned.value = true
            frames(120)
            assertTrue(shows(installedLine("v59.1", build.bytes)))
        }
    }

    @Test
    fun `Downloading shows progress and Cancel, an update offers Update to the pinned version`() {
        val tool = FakeTraceTool(initial = ToolState.Downloading(4_000_000, build.bytes, 2_000_000))
        page(tool) {
            assertTrue(shows("4.0 of 14.4 MB"))
            click("Cancel")
            assertEquals(1, tool.cancels)
        }
        val old = ToolState.Ready(path, "v58.0", 1_000_000)
        page(FakeTraceTool(initial = ToolState.UpdateAvailable(old, build))) {
            assertTrue(shows("Update to v59.1"))
            assertTrue(shows(installedLine("v58.0", 1_000_000)))
        }
    }

    @Test
    fun `an unsupported computer has no button, a failed download has Try again`() {
        page(FakeTraceTool(build = null, initial = ToolState.Failed(ToolFailure.Unsupported))) {
            assertTrue(shows(TOOLS_UNAVAILABLE))
            assertTrue(!shows("Download") && !shows("Try again"))
        }
        val tool = FakeTraceTool(initial = ToolState.Failed(ToolFailure.Offline))
        page(tool) {
            assertTrue(shows("Try again"))
            click("Try again")
            val deadline = System.currentTimeMillis() + 3_000
            while (tool.downloads == 0 && System.currentTimeMillis() < deadline) Thread.sleep(20)
            assertEquals(1, tool.downloads)
        }
    }

    @Test
    fun `asking to remove glides the height under motion, then settles`() {
        val tool = FakeTraceTool(initial = ready)
        var out = Triple(0f, 0f, 0f)
        onEdt {
            val driver = SceneDriver(ImageComposeScene(1000, 800, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides false, LocalWindowInfo provides windowInfo) {
                        Surface {
                            Box(Modifier.width(1000.dp).height(800.dp)) {
                                SettingsContent(
                                    SettingsUiState(tools = ToolsUiState(ready, true, tool.build)), UpdateUiState(),
                                    SettingsNav(selected = SettingsCategoryId.Tools), SettingsActions(),
                                )
                            }
                        }
                    }
                }
            })
            try {
                driver.frames(120)
                // The card's bottom: the lowest text of the page.
                fun bottom() = driver.nodes().filter { it.texts().isNotEmpty() && it.boundsInRoot.left > 240f }.maxOf { it.boundsInRoot.bottom }
                val before = bottom()
                val remove = driver.nodes().last { SemanticsActions.OnClick in it.config && it.has("Remove") }
                remove.config[SemanticsActions.OnClick].action?.invoke()
                driver.frames(6)
                val mid = bottom()
                driver.frames(200)
                out = Triple(before, mid, bottom())
            } finally {
                driver.scene.close()
            }
        }
        val (before, mid, after) = out
        assertTrue(before != after, "the question changes the height: $before -> $after")
        assertTrue(mid > minOf(before, after) && mid < maxOf(before, after), "mid $mid strictly between $before and $after")
    }

    private object FakeSharer : Sharer {
        override val supported = true
        override suspend fun share(request: ShareRequest, anchor: ShareAnchor?) = Unit
    }

    /** The Tools page at [width] dp with the companion cards in [companion]; [downloads] records the editions asked for. */
    private fun cards(
        companion: CompanionUiState, width: Int = 1000, downloads: MutableList<CompanionEdition> = mutableListOf(),
        motion: Boolean = false, block: SceneDriver.() -> Unit,
    ) = onEdt {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, 800)
        }
        val actions = SettingsActions(onCompanionDownload = { downloads += it })
        val driver = SceneDriver(ImageComposeScene(width, 800, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides !motion, LocalWindowInfo provides info, LocalSharer provides FakeSharer) {
                    Surface {
                        Box(Modifier.width(width.dp).height(800.dp)) {
                            SettingsContent(
                                SettingsUiState(tools = ToolsUiState(scanned = false), companion = companion), UpdateUiState(),
                                SettingsNav(selected = SettingsCategoryId.Tools), actions,
                            )
                        }
                    }
                }
            }
        })
        try {
            driver.frames(120)
            driver.block()
        } finally {
            driver.scene.close()
        }
    }

    private fun SceneDriver.top(label: String) = nodes().first { label in it.texts() && it.size.width > 0 }.boundsInRoot.top

    @Test
    fun `two cards sit side by side at 1000 dp and stack at 360 dp`() {
        cards(CompanionUiState()) {
            assertTrue(shows("Phone & tablet") && shows("Wear OS watch"))
            assertEquals(top("Phone & tablet"), top("Wear OS watch"), "same row")
            assertTrue(shows("Android 10+ · v$APP_VERSION") && shows("Wear OS 3+ · v$APP_VERSION"))
        }
        cards(CompanionUiState(), width = 360) {
            assertTrue(top("Wear OS watch") > top("Phone & tablet"), "stacked")
        }
    }

    @Test
    fun `an idle card has Download, then progress in its place, then the saved line with reveal and Share`() {
        val downloads = mutableListOf<CompanionEdition>()
        cards(CompanionUiState(wearAvailable = false), downloads = downloads) {
            click("Download")
            assertEquals(listOf(CompanionEdition.PhoneTablet), downloads)
        }
        cards(CompanionUiState(phone = ApkSaveState.Saving)) {
            assertTrue(nodes().any { SemanticsProperties.ProgressBarRangeInfo in it.config }, "a progress bar")
        }
        val file = Path.of("/home/u/Downloads/Scrcpy Vwr/Companion/scrcpy-vwr-companion-1.0.apk")
        cards(CompanionUiState(phone = ApkSaveState.Saved(file))) {
            assertTrue(shows("scrcpy-vwr-companion-1.0.apk saved to Downloads"))
            assertTrue(shows(revealLabel(OpenPlatform.current())))
            assertTrue(shows("Share…"))
        }
    }

    @Test
    fun `a failed save shows its message and Try again, a missing APK shows no button`() {
        cards(CompanionUiState(wear = ApkSaveState.Failed("Disk full"))) {
            assertTrue(shows("Disk full"), "message")
            assertTrue(shows("Try again"), "retry")
        }
        cards(CompanionUiState(phoneAvailable = false, wearAvailable = false)) {
            assertEquals(2, nodes().count { COMPANION_UNAVAILABLE in it.texts() })
            assertTrue(!shows("Download"))
        }
    }

    @Test
    fun `saving to saved glides the card height under motion, then settles`() {
        val file = Path.of("/d/scrcpy-vwr-companion-1.0.apk")
        var out = Triple(0f, 0f, 0f)
        for (w in listOf(1000, 360)) {
            val state = androidx.compose.runtime.mutableStateOf(CompanionUiState(phone = ApkSaveState.Saving))
            onEdt {
                val info = object : WindowInfo {
                    override val isWindowFocused = true
                    override val containerSize get() = IntSize(w, 800)
                }
                val driver = SceneDriver(ImageComposeScene(w, 800, Density(1f)) {
                    ScrcpyViewerTheme(ThemeMode.Light) {
                        CompositionLocalProvider(LocalReduceMotion provides false, LocalWindowInfo provides info) {
                            Surface {
                                Box(Modifier.width(w.dp).height(800.dp)) {
                                    SettingsContent(
                                        SettingsUiState(companion = state.value), UpdateUiState(),
                                        SettingsNav(selected = SettingsCategoryId.Tools), SettingsActions(),
                                    )
                                }
                            }
                        }
                    }
                })
                try {
                    driver.frames(120)
                    fun bottom() = driver.nodes().filter { it.texts().isNotEmpty() && it.boundsInRoot.left > 60f }.maxOf { it.boundsInRoot.bottom }
                    val before = bottom()
                    state.value = CompanionUiState(phone = ApkSaveState.Saved(file))
                    driver.frames(6)
                    val mid = bottom()
                    driver.frames(240)
                    out = Triple(before, mid, bottom())
                } finally {
                    driver.scene.close()
                }
            }
            val (before, mid, after) = out
            assertTrue(before != after, "width $w: $before -> $after")
            assertTrue(mid > minOf(before, after) && mid < maxOf(before, after), "width $w: mid $mid strictly between $before and $after")
        }
    }
}
