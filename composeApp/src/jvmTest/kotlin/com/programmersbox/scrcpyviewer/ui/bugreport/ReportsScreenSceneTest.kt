package com.programmersbox.scrcpyviewer.ui.bugreport

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.bugreport.BugReportJob
import com.programmersbox.scrcpyviewer.bugreport.JobState
import com.programmersbox.scrcpyviewer.ui.Rail
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.LocalSharer
import com.programmersbox.scrcpyviewer.ui.common.RecordingSharer
import com.programmersbox.scrcpyviewer.ui.common.Sharer
import dev.nucleusframework.share.ShareItem
import com.programmersbox.scrcpyviewer.ui.navigation.TopLevelNavigator
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The Reports screen's job rows, the rail's Reports ring and the take-report dialog, read off the semantics tree.
 * Motion is passed explicitly: CI runners report reduce motion on.
 */
@OptIn(ExperimentalComposeUiApi::class)
class ReportsScreenSceneTest {
    private val serial = "R5CX12GDWPZ"
    private fun job(state: JobState) = BugReportJob(serial, "Galaxy A15 5G", state, startedAtMillis = 0L)

    /**
     * The timers' time: 2:41 after a job that started at 0. Tests move it and release ticks by hand; no real time
     * passes. [tickRequests] records the elapsed time each wait for a tick was asked at.
     */
    private var nowMillis = 161_000L
    private val tickRequests = mutableListOf<Long>()
    private val ticks = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.UNLIMITED)
    private val clock = ElapsedClock(now = { nowMillis }, awaitTick = { tickRequests += it; ticks.receive() })

    private fun scene(width: Int, height: Int = 700, reduceMotion: Boolean = true, content: @androidx.compose.runtime.Composable () -> Unit): SceneDriver =
        SceneDriver(ImageComposeScene(width, height, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalReduceMotion provides reduceMotion, LocalElapsedClock provides clock) {
                    Surface { content() }
                }
            }
        })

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
    private fun SceneDriver.texts() = nodes().flatMap { it.texts() }
    private fun SceneDriver.text(label: String) = nodes().firstOrNull { label in it.texts() }
    private fun SceneDriver.tagged(tag: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
    private fun SceneDriver.progressNodes() = nodes().filter { it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) != null }

    private fun SceneDriver.click(label: String) {
        fun SemanticsNode.has(): Boolean = label in texts() || children.any { it.has() }
        val node = assertNotNull(nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.has() }, "no $label to click")
        node.config[SemanticsActions.OnClick].action?.invoke()
    }

    private fun SemanticsNode.inside(width: Int): Boolean {
        val r = Rect(positionInRoot, size.toSize())
        return r.width > 0f && r.left >= -0.5f && r.right <= width + 0.5f
    }

    @androidx.compose.runtime.Composable
    private fun screen(jobs: Map<String, BugReportJob>) {
        ReportsScreen(
            jobs = jobs, open = emptyList(), recent = emptyList(),
            onOpenFile = {}, onOpen = {}, onFocus = {}, onCancel = {},
        )
    }

    @Test
    fun `a running job's row says its step`() = onEdt {
        val cases = listOf(
            JobState.Collecting(0.42f) to "Collecting · 42%",
            JobState.Collecting(null) to "Collecting",
            JobState.Copying(18_400_000) to "Copying to this computer",
            JobState.Opening to "Opening",
        )
        for ((state, label) in cases) {
            val d = scene(700) { screen(mapOf(serial to job(state))) }
            try {
                d.frames(60)
                assertNotNull(d.text(label), "$state shows \"$label\" in ${d.texts()}")
                assertNotNull(d.text("· 2:41"), "$state shows the time in ${d.texts()}")
                assertNotNull(d.text("Galaxy A15 5G"))
                assertNotNull(d.text("Cancel"))
                assertTrue(d.progressNodes().isNotEmpty(), "$state: the row has a ring")
            } finally {
                d.scene.close()
            }
        }
    }

    @Test
    fun `the drop hint names the places a zip can be dropped`() = onEdt {
        val d = scene(700) { screen(emptyMap()) }
        try {
            d.frames(10)
            // Mirror windows push a dropped file to the phone: only here and report windows open it.
            assertNotNull(d.text("Or drop a bug report .zip here or on a report window."), "${d.texts()}")
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `a running row's time changes once per tick and ticks are asked for from the elapsed time`() = onEdt {
        nowMillis = 161_400L
        val d = scene(360) { screen(mapOf(serial to job(JobState.Collecting(0.42f)))) }
        try {
            d.frames(30)
            assertNotNull(d.text("Collecting · 42%"), "${d.texts()}")
            assertNotNull(d.text("· 2:41"), "${d.texts()}")
            val cancel = assertNotNull(d.text("Cancel"))
            assertTrue(cancel.inside(360), "Cancel inside 360")
            // The ticker waits on the elapsed time (startedAt 0), and nothing changes without a tick.
            assertEquals(listOf(161_400L), tickRequests)
            nowMillis = 161_900L
            d.frames(10)
            assertNotNull(d.text("· 2:41"), "no tick, no change: ${d.texts()}")
            // A tick within the same whole second leaves the text as it is; the next second moves it once.
            ticks.trySend(Unit)
            d.frames(10)
            assertNotNull(d.text("· 2:41"), "${d.texts()}")
            nowMillis = 162_000L
            ticks.trySend(Unit)
            d.frames(10)
            assertNotNull(d.text("· 2:42"), "ticked in ${d.texts()}")
            assertNull(d.text("· 2:41"))
            assertEquals(listOf(161_400L, 161_900L, 162_000L), tickRequests)
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `no ticker runs without a running job`() = onEdt {
        val empty = scene(700) { screen(emptyMap()) }
        val failed = scene(700) { TakeReportDialog(job(JobState.Failed("x")), onCancel = {}, onKeepWorking = {}) }
        val done = scene(700) { TakeReportDialog(job(JobState.Done(Paths.get("a.zip"))), onCancel = {}, onKeepWorking = {}) }
        try {
            for (d in listOf(empty, failed, done)) d.frames(40)
            assertEquals(emptyList(), tickRequests, "nothing waits for a tick")
        } finally {
            empty.scene.close()
            failed.scene.close()
            done.scene.close()
        }
    }

    @Test
    fun `at 360 the time stays whole while a long step gives way`() = onEdt {
        nowMillis = 36_638_000L
        val d = scene(360) { screen(mapOf(serial to job(JobState.Copying(18_400_000)))) }
        try {
            d.frames(40)
            val time = assertNotNull(d.text("· 10:10:38"), "${d.texts()}")
            assertTrue(time.inside(360), "the time is inside 360")
            val layout = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            time.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layout)
            // The whole text sits on one line (not ellipsized or wrapped) and the node is as wide as the text.
            val text = layout.single()
            assertEquals(1, text.lineCount, "the time is one line")
            assertEquals("· 10:10:38".length, text.getLineEnd(0, visibleEnd = true), "no character of the time is cut")
            assertTrue(time.size.width >= text.getLineRight(0) - text.getLineLeft(0) - 0.5f, "the node holds the whole time")
            assertNotNull(d.text("Cancel")).let { assertTrue(it.inside(360), "Cancel inside 360") }
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `Cancel on a job row cancels that device's job`() = onEdt {
        var cancelled: String? = null
        val d = scene(700) {
            ReportsScreen(
                jobs = mapOf(serial to job(JobState.Collecting(0.1f))), open = emptyList(), recent = emptyList(),
                onOpenFile = {}, onOpen = {}, onFocus = {}, onCancel = { cancelled = it },
            )
        }
        try {
            d.frames(30)
            d.click("Cancel")
            d.frames(5)
            assertEquals(serial, cancelled)
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `a job row expands in and collapses out`() = onEdt {
        var jobs by mutableStateOf(emptyMap<String, BugReportJob>())
        val d = scene(700, reduceMotion = false) { screen(jobs) }
        try {
            d.frames(30)
            assertNull(d.tagged(jobRowTag(serial)), "no row before the job")
            jobs = mapOf(serial to job(JobState.Collecting(null)))
            d.frames(4)
            val growing = assertNotNull(d.tagged(jobRowTag(serial))).size.height
            d.frames(90)
            val full = assertNotNull(d.tagged(jobRowTag(serial))).size.height
            assertTrue(growing in 1 until full, "row grows: $growing then $full")

            jobs = emptyMap()
            d.frames(4)
            val shrinking = assertNotNull(d.tagged(jobRowTag(serial)), "the row stays while it collapses").size.height
            assertTrue(shrinking in 1 until full, "row collapses: $shrinking of $full")
            assertNotNull(d.text("Galaxy A15 5G"), "the leaving row keeps its last content")
            d.frames(90)
            assertNull(d.tagged(jobRowTag(serial)), "gone once collapsed")
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `the rail's Reports item has a progress ring while a job runs`() = onEdt {
        var running by mutableStateOf(false)
        val d = scene(700, 600) {
            Rail(
                TopLevelNavigator(), settingsBadge = false, windowWidth = 700.dp,
                reportsRunning = running, reportsProgress = 0.42f,
            )
        }
        try {
            d.frames(60)
            assertTrue(d.progressNodes().isEmpty(), "no ring without a job")
            running = true
            d.frames(60)
            val ring = d.progressNodes().singleOrNull()
            assertNotNull(ring, "a ring while a job runs")
            assertEquals(0.42f, ring.config[SemanticsProperties.ProgressBarRangeInfo].current, 0.01f)
            running = false
            d.frames(60)
            assertTrue(d.progressNodes().isEmpty(), "the ring scales away when the last job ends")
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `the dialog shows three steps and both buttons at 360`() = onEdt {
        val states = listOf(JobState.Collecting(0.42f), JobState.Copying(18_400_000), JobState.Opening)
        for (state in states) {
            val d = scene(360, 640) {
                Box(Modifier.width(360.dp).height(640.dp)) { TakeReportDialog(job(state), onCancel = {}, onKeepWorking = {}) }
            }
            try {
                d.frames(60)
                assertNotNull(d.text("Taking a bug report on Galaxy A15 5G"))
                assertNotNull(d.text("This can take several minutes. You can keep using the phone."))
                for (label in listOf("Collecting on the phone", "Opening", "Cancel", "Keep working")) {
                    val node = assertNotNull(d.text(label), "$state: \"$label\" in ${d.texts()}")
                    assertTrue(node.inside(360), "$state: \"$label\" inside 360")
                }
                assertTrue(d.texts().any { it.startsWith("Copying to this computer") }, "$state: the copy step in ${d.texts()}")
            } finally {
                d.scene.close()
            }
        }
    }

    @Test
    fun `the dialog shows how long the report has been running`() = onEdt {
        for (width in listOf(360, 700)) {
            val d = scene(width, 640) {
                Box(Modifier.width(width.dp).height(640.dp)) {
                    TakeReportDialog(job(JobState.Collecting(0.42f)), onCancel = {}, onKeepWorking = {})
                }
            }
            try {
                d.frames(30)
                val node = assertNotNull(d.text("Elapsed 2:41"), "$width: ${d.texts()}")
                assertTrue(node.inside(width), "Elapsed inside $width")
                assertNotNull(d.text("Keep working"))
            } finally {
                d.scene.close()
            }
        }
    }

    @Test
    fun `the dialog's steps show the percent and the copied size`() = onEdt {
        var state by mutableStateOf<JobState>(JobState.Collecting(0.42f))
        val d = scene(700) { TakeReportDialog(job(state), onCancel = {}, onKeepWorking = {}) }
        try {
            d.frames(30)
            assertNotNull(d.text("42%"), "percent beside Collecting in ${d.texts()}")
            state = JobState.Copying(18_400_000)
            d.frames(30)
            assertNotNull(d.text("Copying to this computer · 17.5 MB"), "size beside Copying in ${d.texts()}")
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `Keep working shrinks the dialog toward the Reports rail item`() = onEdt {
        val state = TakeReportDialogState()
        val jobs = mapOf(serial to job(JobState.Collecting(0.3f)))
        val d = scene(1000, 700, reduceMotion = false) {
            Box(Modifier.fillMaxSize()) { TakeReportDialogHost(state, jobs, onCancel = {}) }
        }
        try {
            state.railBounds = Rect(10f, 260f, 50f, 290f)
            state.show(serial)
            d.frames(90)
            val card = assertNotNull(d.tagged(TakeReportCardTag), "the dialog opened")
            val start = card.boundsInRoot
            assertEquals(serial, state.coveredSerial, "the rail leaves this job to the dialog")
            d.click("Keep working")
            assertNull(state.coveredSerial, "the rail ring takes the job at once")
            d.frames(8)
            val mid = assertNotNull(d.tagged(TakeReportCardTag), "the dialog is still leaving").boundsInRoot
            assertTrue(mid.width < start.width, "shrinks: ${start.width} -> ${mid.width}")
            assertTrue(mid.center.x < start.center.x && mid.center.y < start.center.y, "moves toward the rail: ${start.center} -> ${mid.center}")
            d.frames(90)
            assertNull(d.tagged(TakeReportCardTag), "gone")
            assertNull(state.serial, "the host let the dialog go")
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `the dialog closes when its job ends`() = onEdt {
        val state = TakeReportDialogState()
        var jobs by mutableStateOf(mapOf(serial to job(JobState.Opening)))
        val d = scene(1000, 700, reduceMotion = true) {
            Box(Modifier.fillMaxSize()) { TakeReportDialogHost(state, jobs, onCancel = {}) }
        }
        try {
            state.show(serial)
            d.frames(30)
            assertNotNull(d.tagged(TakeReportCardTag))
            jobs = emptyMap()
            d.frames(60)
            assertNull(d.tagged(TakeReportCardTag))
            assertNull(state.serial)
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `a dialog asked for before its job shows up waits for it, and lets go of one that never comes`() = onEdt {
        val state = TakeReportDialogState()
        var jobs by mutableStateOf(emptyMap<String, BugReportJob>())
        val d = scene(1000, 700) { Box(Modifier.fillMaxSize()) { TakeReportDialogHost(state, jobs, onCancel = {}) } }
        try {
            state.show(serial)
            d.frames(2)
            assertEquals(serial, state.serial, "still waiting for the job")
            jobs = mapOf(serial to job(JobState.Collecting(null)))
            d.frames(30)
            assertNotNull(d.tagged(TakeReportCardTag), "shown once the job arrives")

            jobs = emptyMap()
            d.frames(60)
            state.show("emulator-5554")
            d.frames(60)
            assertNull(state.serial, "a job that never arrived is let go")
            assertNull(d.tagged(TakeReportCardTag))
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `Cancel in the dialog cancels the job`() = onEdt {
        val state = TakeReportDialogState()
        var cancelled: String? = null
        val d = scene(1000, 700) {
            Box(Modifier.fillMaxSize()) {
                TakeReportDialogHost(state, mapOf(serial to job(JobState.Collecting(null))), onCancel = { cancelled = it })
            }
        }
        try {
            state.show(serial)
            d.frames(30)
            d.click("Cancel")
            d.frames(5)
            assertEquals(serial, cancelled)
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `rows fill the window width less the padding on a big window`() = onEdt {
        val old = Paths.get("/tmp/reports/bugreport-husky-2026-11-21.zip").toAbsolutePath()
        for (width in listOf(1000, 1400)) {
            val d = scene(width) {
                ReportsScreen(
                    jobs = mapOf(serial to job(JobState.Collecting(0.3f))), open = emptyList(), recent = listOf(old),
                    onOpenFile = {}, onOpen = {}, onFocus = {}, onCancel = {},
                )
            }
            try {
                d.frames(60)
                fun SemanticsNode.has(label: String): Boolean = label in texts() || children.any { it.has(label) }
                val jobRow = assertNotNull(d.tagged(jobRowTag(serial)), "job row at $width")
                val recentRow = assertNotNull(
                    d.nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.has("bugreport-husky-2026-11-21.zip") },
                    "recent row at $width",
                )
                for ((name, node) in listOf("job" to jobRow, "recent" to recentRow)) {
                    val r = Rect(node.positionInRoot, node.size.toSize())
                    assertEquals(16f, r.left, 1f, "$name row's left at $width")
                    assertEquals(width - 16f, r.right, 1f, "$name row's right at $width")
                }
            } finally {
                d.scene.close()
            }
        }
    }

    @Test
    fun `open reports focus their window and recent ones open`() = onEdt {
        val zip = Paths.get("/tmp/reports/dumpstate-2026-11-30-14-02-49.zip").toAbsolutePath()
        val old = Paths.get("/tmp/reports/bugreport-husky-2026-11-21.zip").toAbsolutePath()
        var focused: java.nio.file.Path? = null
        var opened: java.nio.file.Path? = null
        val d = scene(700) {
            ReportsScreen(
                jobs = emptyMap(),
                open = listOf(
                    com.programmersbox.scrcpyviewer.bugreport.OpenReport(
                        zip, com.programmersbox.scrcpyviewer.bugreport.ReportSource.FromDevice,
                        com.programmersbox.scrcpyviewer.bugreport.ReportSection.Overview, null,
                    ),
                ),
                recent = listOf(old),
                onOpenFile = {}, onOpen = { opened = it }, onFocus = { focused = it }, onCancel = {},
            )
        }
        try {
            d.frames(30)
            assertNotNull(d.text("Open now"))
            assertNotNull(d.text("Recent"))
            d.click("dumpstate-2026-11-30-14-02-49.zip")
            d.click("bugreport-husky-2026-11-21.zip")
            d.frames(5)
            assertEquals(zip, focused)
            assertEquals(old, opened)
        } finally {
            d.scene.close()
        }
    }

    // Share on the file rows.

    private val zipA = Paths.get("/tmp/reports/bugreport-a.zip")
    private val zipB = Paths.get("/tmp/reports/bugreport-b.zip")

    private fun shareScene(width: Int, sharer: Sharer?, opened: MutableList<java.nio.file.Path> = mutableListOf()): SceneDriver =
        scene(width) {
            CompositionLocalProvider(*(sharer?.let { arrayOf(LocalSharer provides it) } ?: emptyArray())) {
                ReportsScreen(
                    jobs = emptyMap(), open = emptyList(), recent = listOf(zipA, zipB),
                    onOpenFile = {}, onOpen = { opened.add(it) }, onFocus = {}, onCancel = {},
                )
            }
        }

    private fun SceneDriver.shareButtons() = nodes().filter {
        it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Share") == true
    }.sortedBy { it.positionInRoot.y }

    private fun SceneDriver.press(node: SemanticsNode) {
        val c = Rect(node.positionInRoot, node.size.toSize()).center
        scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Move, c, type = androidx.compose.ui.input.pointer.PointerType.Mouse)
        scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Press, c, type = androidx.compose.ui.input.pointer.PointerType.Mouse, button = androidx.compose.ui.input.pointer.PointerButton.Primary)
        scene.sendPointerEvent(androidx.compose.ui.input.pointer.PointerEventType.Release, c, type = androidx.compose.ui.input.pointer.PointerType.Mouse, button = androidx.compose.ui.input.pointer.PointerButton.Primary)
        frames(10)
    }

    @Test
    fun `a recent row's Share shares that row's zip and does not open it`() = onEdt {
        val sharer = RecordingSharer()
        val opened = mutableListOf<java.nio.file.Path>()
        val d = shareScene(700, sharer, opened)
        try {
            d.frames(40)
            val buttons = d.shareButtons()
            assertEquals(2, buttons.size, "one Share per row")
            d.press(buttons[1])
            assertEquals(ShareItem.File(zipB.toString(), "application/zip"), sharer.requests.single().items.single())
            assertEquals(emptyList(), opened, "the row did not open")
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun `no row Share without a sharer`() = onEdt {
        for (sharer in listOf<Sharer?>(null, RecordingSharer(supported = false))) {
            val d = shareScene(700, sharer)
            try {
                d.frames(40)
                assertTrue(d.shareButtons().isEmpty(), "no Share button")
            } finally {
                d.scene.close()
            }
        }
    }

    @Test
    fun `Share keeps the row's height and the name at least 40 px wide at every width`() = onEdt {
        for (w in listOf(360, 520, 700, 1000)) {
            val plain = shareScene(w, null)
            val shared = shareScene(w, RecordingSharer())
            try {
                plain.frames(40)
                shared.frames(40)
                val before = plain.text("bugreport-b.zip")!!
                val after = shared.text("bugreport-b.zip")!!
                assertEquals(before.size.height, after.size.height, "$w: the row keeps its height")
                assertEquals(before.positionInRoot.y, after.positionInRoot.y, 0.5f, "$w: and its place")
                assertTrue(after.size.width >= 40, "$w: the name is ${after.size.width} px wide")
                val share = shared.shareButtons().first()
                assertTrue(share.inside(w), "$w: Share inside the window")
            } finally {
                plain.scene.close()
                shared.scene.close()
            }
        }
    }
}
