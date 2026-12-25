package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.emulator.AndroidSdk
import com.programmersbox.scrcpyviewer.emulator.Avd
import com.programmersbox.scrcpyviewer.emulator.AvdKind
import com.programmersbox.scrcpyviewer.emulator.AvdState
import com.programmersbox.scrcpyviewer.emulator.InstallFolder
import com.programmersbox.scrcpyviewer.emulator.NewAvd
import com.programmersbox.scrcpyviewer.emulator.PendingEmulator
import com.programmersbox.scrcpyviewer.emulator.PendingState
import com.programmersbox.scrcpyviewer.emulator.SdkLookup
import com.programmersbox.scrcpyviewer.emulator.deviceProfiles
import com.programmersbox.scrcpyviewer.state.EmulatorPrefs
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.endlessAnimationsHeld
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.nio.file.Path
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The rows of new emulators that aren't real yet. Motion is passed explicitly: CI runners report reduce motion on. */
@OptIn(ExperimentalComposeUiApi::class)
class PendingRowTest {
    private val root = Path.of("sdk-root")
    private val sdk = SdkLookup.Found(AndroidSdk(root, root.resolve("emulator").resolve("emulator"), "37.3.9"))
    private val total = 2_326_003_186L
    private fun downloading(share: Double) = PendingState.Downloading((total * share).toLong(), total)
    private val failed = PendingState.Failed("Download stopped. Check your connection.")

    private fun pending(state: PendingState, name: String = "Mine", key: Long = 1, api: Int = 37) =
        PendingEmulator(key, NewAvd(name, deviceProfiles.first(), testDownload(api)), state)

    private fun real(name: String) = EmulatorRow(
        Avd(name.replace(' ', '_'), name, 36, "16", AvdKind.Phone, root.resolve(name)), AvdState.Stopped, 8_804_682_956L, EmulatorPrefs(),
    )

    private fun ui(vararg pending: PendingEmulator, rows: List<EmulatorRow> = emptyList()) =
        EmulatorsUiState(sdk = sdk, rows = rows, pending = pending.toList(), installFolder = InstallFolder.Ready(root))

    private var section by mutableStateOf(EmulatorsUiState())
    private val events = mutableListOf<EmulatorEvent>()

    /** The section showing [state]. Endless animations stand still unless [endless]. */
    private fun withSection(
        state: EmulatorsUiState, motion: Boolean = true, width: Int = 460, endless: Boolean = false, block: SceneDriver.() -> Unit,
    ) = onEdt {
        section = state
        events.clear()
        val content: @androidx.compose.runtime.Composable () -> Unit = {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface(Modifier.fillMaxSize()) {
                    Column { EmulatorSection(section, { events += it }, {}, motion = motion, now = { 10_000 }) }
                }
            }
        }
        val scene = if (endless) ImageComposeScene(width, 600, Density(1f), content = content)
        else ImageComposeScene(width, 600, Density(1f), coroutineContext = endlessAnimationsHeld, content = content)
        val d = SceneDriver(scene)
        try {
            d.frames(40)
            d.block()
        } finally {
            scene.close()
        }
    }

    private fun SceneDriver.bar() = nodes().firstOrNull { SemanticsProperties.ProgressBarRangeInfo in it.config }
    private fun SceneDriver.progress() = bar()?.config?.getOrNull(SemanticsProperties.ProgressBarRangeInfo)

    /** Which part of the bar is filled, in the next frame: from the first full-colored pixel to the last, 0 to 1. */
    private fun SceneDriver.filled(): ClosedFloatingPointRange<Float> {
        val at = assertNotNull(bar(), "no bar").let { Rect(it.positionInRoot, it.size.toSize()) }
        val y = at.bottom.toInt() - 2
        val pixels = snapshot()
        val surface = pixels[at.left.toInt() + 2, at.top.toInt() - 1]
        // The track is a fifth of the color, so anything past half is the fill.
        val away = (at.left.toInt() + 2 until at.right.toInt() - 2).map { x ->
            val p = pixels[x, y]
            abs(p.red - surface.red) + abs(p.green - surface.green) + abs(p.blue - surface.blue)
        }
        val full = 1.2f
        val first = away.indexOfFirst { it > full }
        if (first < 0) return 0f..0f
        return first / away.size.toFloat()..(away.indexOfLast { it > full } + 1) / away.size.toFloat()
    }

    @Test
    fun `each state says what it does`() {
        val texts = mapOf(
            PendingState.Waiting to "Waiting",
            downloading(0.5) to "Downloading 1.1 of 2.2 GB",
            PendingState.Downloading(5L shl 20, 763L shl 20) to "Downloading 5.0 of 763.0 MB",
            PendingState.Unpacking() to "Unpacking…",
            PendingState.WaitingForStop to "Stop all emulators to update Android Emulator.",
            PendingState.Creating to "Creating…",
            failed to "Download stopped. Check your connection.",
        )
        for (width in listOf(270, 460)) for ((state, text) in texts) withSection(ui(pending(state)), width = width) {
            assertNotNull(node("Mine"))
            assertNotNull(node(text), "$state")
            assertNull(node("No emulators yet"))
            assertEquals(state is PendingState.Downloading, nodes().any { it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("Progress") && progress() != ProgressBarRangeInfo.Indeterminate })
        }
    }

    @Test
    fun `the bar is spoken as progress in whole percent`() {
        withSection(ui(pending(PendingState.Downloading(12_345, 100_000)))) {
            assertEquals(ProgressBarRangeInfo(0.12f, 0f..1f), progress())
            for (state in listOf(PendingState.Waiting, PendingState.Unpacking(), PendingState.Creating)) {
                section = ui(pending(state))
                frames(40)
                assertEquals(ProgressBarRangeInfo.Indeterminate, progress(), "$state")
            }
            section = ui(pending(failed))
            frames(60)
            assertNull(progress())
        }
    }

    @Test
    fun `only the one whose turn it is shows a moving bar`() {
        val other = pending(PendingState.Waiting, "Other", key = 2, api = 36)
        val same = pending(PendingState.Waiting, "Same", key = 3)
        fun queued(vararg all: PendingEmulator) = listedRows(emptyList(), all.toList(), emptyMap()).filterIsInstance<ListedRow.Pending>()
            .filter { it.queued }.map { it.name }
        assertEquals(listOf("Other"), queued(pending(PendingState.Waiting), other, same))
        assertEquals(listOf("Other"), queued(pending(downloading(0.1)), other))
        assertEquals(listOf("Other"), queued(other, pending(PendingState.Unpacking())), "a retried one keeps its place")
        assertEquals(emptyList(), queued(pending(failed), other))
        assertEquals(emptyList(), queued(pending(PendingState.Creating), other))
        withSection(ui(pending(downloading(0.2)), other)) {
            assertNotNull(node("Waiting"))
            assertEquals(1, nodes().count { SemanticsProperties.ProgressBarRangeInfo in it.config })
        }
    }

    @Test
    fun `Cancel is one press until it is being created`() {
        for (state in listOf(PendingState.Waiting, downloading(0.4), PendingState.Unpacking())) withSection(ui(pending(state))) {
            assertNull(node("More"))
            click("Cancel download")
            assertEquals(listOf<EmulatorEvent>(EmulatorEvent.CancelPending(1)), events, "$state")
        }
        withSection(ui(pending(PendingState.Creating))) {
            assertNull(node("Cancel download"))
            assertNull(node("More"))
        }
    }

    @Test
    fun `a failed one offers Retry and Delete`() = withSection(ui(pending(failed))) {
        assertNull(node("Cancel download"))
        click("Retry")
        assertEquals(listOf<EmulatorEvent>(EmulatorEvent.RetryPending(1)), events)
        click("More")
        frames(40)
        assertNull(node("Cold boot"))
        click("Delete")
        assertEquals(EmulatorEvent.CancelPending(1), events.last())
        assertEquals(2, events.size)
    }

    @Test
    fun `the bar follows the bytes, never ahead and never back`() {
        withSection(ui(pending(downloading(0.0)))) {
            var before = 0f
            for (share in listOf(0.1, 0.2, 0.35, 0.5, 0.9)) {
                section = ui(pending(downloading(share)))
                val seen = List(8) { filled().endInclusive }
                assertTrue(seen.all { it <= share + 0.01 }, "ahead of $share: $seen")
                assertTrue(seen.zipWithNext().all { (a, b) -> b >= a } && seen.first() >= before, "back: $before, $seen")
                assertTrue(seen.first() < share - 0.01, "jumped to $share: $seen")
                before = seen.last()
            }
            frames(30)
            assertEquals(0.9f, filled().endInclusive, 0.01f)
            // Failed, then again from the start.
            section = ui(pending(failed))
            frames(60)
            assertNull(bar())
            section = ui(pending(downloading(0.3)))
            frames(2)
            val again = List(40) { filled().endInclusive }
            assertTrue(again.first() == 0f && again.count { it in 0.02f..0.28f } >= 3, "a retry starts from zero: $again")
            assertEquals(0.3f, filled().endInclusive, 0.01f)
        }
        withSection(ui(pending(downloading(0.6)))) { assertEquals(0.6f, filled().endInclusive, 0.01f, "back on this screen") }
        withSection(ui(pending(downloading(0.2))), motion = false) {
            section = ui(pending(downloading(0.7)))
            frames(2)
            assertEquals(0.7f, filled().endInclusive, 0.01f, "without motion")
        }
    }

    @Test
    fun `without bytes the bar sweeps, or stands still without motion`() {
        for (state in listOf(PendingState.Waiting, PendingState.Unpacking(), PendingState.Creating)) {
            withSection(ui(pending(state)), endless = true) {
                assertTrue(List(20) { filled() }.distinct().size > 10, "$state moves")
            }
            withSection(ui(pending(state)), motion = false, endless = true) {
                val still = List(20) { filled() }.distinct().single()
                assertTrue(still.start > 0.1f && still.endInclusive < 0.9f, "$state isn't a share of the download: $still")
            }
        }
    }

    @Test
    fun `digits changing move nothing`() {
        withSection(ui(pending(downloading(0.081)))) {
            val name = need("Mine").boundsInRoot
            val cancel = need("Cancel download").boundsInRoot
            for (share in listOf(0.095, 0.111, 0.5, 0.995, 1.0)) {
                section = ui(pending(downloading(share)))
                repeat(20) {
                    frame()
                    assertEquals(name, need("Mine").boundsInRoot)
                    assertEquals(cancel, need("Cancel download").boundsInRoot)
                    assertEquals(1, nodes().count { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text.startsWith("Downloading") } == true }, "in place")
                }
            }
        }
    }

    @Test
    fun `Cancel stays whole where it is while the percent comes in beside it`() {
        withSection(ui(pending(PendingState.Waiting))) {
            val cancel = need("Cancel download").let { it.positionInRoot to it.size }
            section = ui(pending(downloading(0.5)))
            repeat(60) {
                frame()
                assertEquals(cancel, need("Cancel download").let { it.positionInRoot to it.size }, "frame $it")
            }
        }
    }

    @Test
    fun `the second click of a double-click on Retry doesn't cancel`() {
        for (motion in listOf(true, false)) withSection(ui(pending(failed)), motion = motion) {
            click("Retry")
            section = ui(pending(PendingState.Waiting))
            frames(2)
            click("Cancel download")
            assertEquals(listOf<EmulatorEvent>(EmulatorEvent.RetryPending(1)), events, "motion $motion")
            frames(60)
            click("Cancel download")
            assertEquals(EmulatorEvent.CancelPending(1), events.last())
        }
    }

    @Test
    fun `only the reason of a failure is spoken by itself`() {
        fun SceneDriver.live(text: String) = need(text).config.getOrNull(SemanticsProperties.LiveRegion)
        withSection(ui(pending(PendingState.Waiting))) {
            assertNull(live("Waiting"))
            section = ui(pending(failed))
            frames(60)
            assertEquals(LiveRegionMode.Polite, live(failed.reason))
        }
    }

    @Test
    fun `both kinds are in one list by name, and all count`() {
        withSection(ui(pending(downloading(0.3), "Beta"), pending(failed, "delta", key = 2), rows = listOf(real("Alpha"), real("Charlie")))) {
            val names = listOf("Alpha", "Beta", "Charlie", "delta")
            assertEquals(names, names.sortedBy { need(it).boundsInRoot.top })
            assertNotNull(node("4"))
        }
    }

    @Test
    fun `a pending row is as tall as a real one`() {
        for (width in listOf(270, 460)) withSection(
            ui(pending(PendingState.Waiting, "Beta"), pending(PendingState.Creating, "Delta", key = 2), rows = listOf(real("Alpha"), real("Charlie"), real("Echo"))),
            width = width,
        ) {
            fun left(name: String) = need(name).boundsInRoot.left
            assertEquals(left("Alpha"), left("Beta"))
            val tops = listOf("Alpha", "Beta", "Charlie", "Delta", "Echo").map { need(it).boundsInRoot.top }
            // The bar adds what it adds to an emulator that boots.
            val heights = tops.zipWithNext { a, b -> b - a }
            assertTrue(heights.max() - heights.min() <= 9f, "$heights at $width")
        }
    }

    @Test
    fun `a pending row becomes the real one in place`() {
        for (motion in listOf(true, false)) {
            withSection(ui(pending(PendingState.Creating, "Beta", key = 7), rows = listOf(real("Alpha"), real("Charlie"))), motion) {
                val node = need("Beta")
                section = ui(rows = listOf(real("Alpha"), real("Beta"), real("Charlie"))).copy(rowKeys = mapOf("Beta" to 7L))
                repeat(60) {
                    frame()
                    val now = nodes().filter { it.says("Beta") }
                    assertEquals(listOf(node.id), now.map { it.id }, "the same row, frame $it")
                    assertEquals(node.positionInRoot.x, now.single().positionInRoot.x)
                    assertTrue(now.single().boundsInRoot.height > 10f, "never folded away")
                    assertNotNull(node("3"), "the count stays")
                }
                assertNull(bar())
                assertEquals(3, nodes().count { it.says("Start") && SemanticsActions.OnClick in it.config })
                assertEquals(3, nodes().count { it.says("API 36 · Android 16 · 8.2 GB") })
            }
        }
    }

    @Test
    fun `the row's states fade into each other`() {
        val states = listOf(PendingState.Waiting, downloading(0.5), PendingState.Unpacking(), PendingState.Creating)
        for (motion in listOf(true, false)) withSection(ui(pending(states[0])), motion = motion) {
            for ((from, to) in (states + failed).zipWithNext()) {
                val old = subtitle(ListedRow.Pending(pending(from))).text
                val new = subtitle(ListedRow.Pending(pending(to))).text
                section = ui(pending(to))
                frames(4)
                assertTrue(node(old) != null && node(new) != null, "$old and $new cross")
                frames(60)
                assertNull(node(old))
            }
        }
    }

    /** Where the SDK line under the rows is each frame after [to], and before it. */
    private fun below(motion: Boolean, from: EmulatorsUiState, to: EmulatorsUiState): Pair<Float, List<Float>> {
        var before = 0f
        var after = emptyList<Float>()
        withSection(from, motion) {
            before = need("Change").positionInRoot.y
            section = to
            after = List(70) { frame(); need("Change").positionInRoot.y }
        }
        return before to after
    }

    @Test
    fun `rows come, go and lose their bar with motion`() {
        val alpha = listOf(real("Alpha"))
        val changes = mapOf(
            "a new row" to (ui(rows = alpha) to ui(pending(PendingState.Waiting), rows = alpha)),
            "a canceled row" to (ui(pending(downloading(0.5)), rows = alpha) to ui(rows = alpha)),
            "a row that became real" to
                (ui(pending(PendingState.Creating), rows = alpha) to ui(rows = alpha + real("Mine")).copy(rowKeys = mapOf("Mine" to 1L))),
        )
        for ((what, change) in changes) {
            below(true, change.first, change.second).let { (from, v) -> assertGlides(from, v, what) }
            below(false, change.first, change.second).let { (from, v) -> assertSnaps(from, v, what) }
        }
    }

    @Test
    fun `a canceled row takes no clicks while it leaves`() {
        withSection(ui(pending(downloading(0.5)), rows = listOf(real("Alpha")))) {
            section = ui(rows = listOf(real("Alpha")))
            frame()
            assertNotNull(node("Downloading 1.1 of 2.2 GB"), "it keeps its look")
            assertTrue(need("Cancel download").off)
            frames(70)
            assertNull(node("Mine"))
        }
    }

    @Test
    fun `a new emulator of another key is another row`() {
        assertNotEquals(ListedRow.Pending(pending(failed)).key, ListedRow.Pending(pending(failed, key = 2)).key)
        assertFalse(listedRows(listOf(real("Mine")), emptyList(), emptyMap()).single().key is Long)
    }
}
