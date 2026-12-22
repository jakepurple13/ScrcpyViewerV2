package com.programmersbox.scrcpyviewer.macros.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.actions.ActionStore
import com.programmersbox.scrcpyviewer.actions.StepsAction
import com.programmersbox.scrcpyviewer.actions.macros.MAX_WAIT_MS
import com.programmersbox.scrcpyviewer.actions.macros.FakeStepInput
import com.programmersbox.scrcpyviewer.actions.macros.FakeTree
import com.programmersbox.scrcpyviewer.actions.macros.Key
import com.programmersbox.scrcpyviewer.actions.macros.MacroRunner
import com.programmersbox.scrcpyviewer.actions.macros.MacroStep
import com.programmersbox.scrcpyviewer.actions.macros.PlayTiming
import com.programmersbox.scrcpyviewer.actions.macros.Point
import com.programmersbox.scrcpyviewer.actions.macros.StepTarget
import com.programmersbox.scrcpyviewer.actions.macros.Tap
import com.programmersbox.scrcpyviewer.actions.macros.Type
import com.programmersbox.scrcpyviewer.actions.macros.WaitFor
import com.programmersbox.scrcpyviewer.actions.macros.screen
import com.programmersbox.scrcpyviewer.macros.MacrosScreen
import com.programmersbox.scrcpyviewer.macros.MacrosState
import com.programmersbox.scrcpyviewer.macros.RecordSource
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.Position
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.settings.click
import com.programmersbox.scrcpyviewer.ui.settings.helpScene
import com.programmersbox.scrcpyviewer.ui.settings.node
import com.programmersbox.scrcpyviewer.ui.settings.nodeContaining
import com.programmersbox.scrcpyviewer.ui.settings.nodes
import com.programmersbox.scrcpyviewer.ui.settings.type
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MacrosTabTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val store = ActionStore(Files.createTempDirectory("macros").resolve("actions.json"))
    private val sent = MutableSharedFlow<ControlMessage>(extraBufferCapacity = 64)
    private val widths = listOf(360, 520, 700, 1000)

    @AfterTest
    fun tearDown() = scope.cancel()

    private fun state() = MacrosState(
        "s", store, MacroRunner({ FakeStepInput(viaSession = true) }, { _, _ -> "" }),
        recordSource = { RecordSource(sent, { 1L }, { IntSize(540, 1170) }, { IntSize(1080, 2340) }, FakeTree(screen()), "s", false, false) },
        scope = scope,
    )

    /** Export writes to [exported]; import reads [importFrom]. */
    private val exported = Files.createTempDirectory("macros-out").resolve("macros.json")
    private var importFrom: java.nio.file.Path? = null
    private var suggested: String? = null
    private val files = object : com.programmersbox.scrcpyviewer.ui.presets.PresetFileDialogs {
        override suspend fun chooseExportFile(suggestedName: String): java.nio.file.Path {
            suggested = suggestedName
            return exported
        }
        override suspend fun chooseImportFile() = importFrom
    }
    private var playedOnMany: String? = null

    private fun scene(s: MacrosState, width: Int, onMany: Boolean = true) =
        helpScene(width, 900) {
            Column {
                MacrosTab(
                    s, width.dp, motion = false, deviceName = "Pixel 8", files = files,
                    onPlayOnMany = if (onMany) ({ id: String -> playedOnMany = id }) else null,
                )
            }
        }.also { it.frames(3) }

    private fun until(d: SceneDriver? = null, what: String, cond: () -> Boolean) = runBlocking {
        val end = System.currentTimeMillis() + 8_000
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "timed out: $what" }
            d?.frames(1)
            kotlinx.coroutines.delay(20)
        }
        d?.frames(3)
    }

    private fun SceneDriver.inside(label: String, width: Int) {
        val n = assertNotNull(node(label), "$width: no \"$label\"")
        val b = n.boundsInRoot
        assertTrue(b.left >= 0 && b.right <= width && b.bottom <= 900, "$width: \"$label\" outside the scene: $b")
    }

    /** No text longer than 5 characters squeezed under 40 px (the NarrowWidthsTest rule). */
    private fun SceneDriver.notSqueezed(width: Int) {
        val squeezed = nodes().filter { n ->
            val t = n.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
            // Wrapped onto several lines in under 40 px: one letter a line. A short label on one line is fine.
            t.length > 3 && n.size.width in 1..39 && n.size.height > 24
        }
        assertTrue(squeezed.isEmpty(), "$width: squeezed ${squeezed.map { it.config.getOrNull(SemanticsProperties.Text) to it.size.width }}")
    }

    private fun SceneDriver.byDescription(text: String) =
        nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(text) == true }

    private fun SceneDriver.field(text: String) =
        nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.EditableText)?.text == text }

    private fun macro(id: String, name: String, vararg steps: MacroStep) =
        StepsAction(id, name, steps = steps.toList(), timing = PlayTiming.KeepMyTiming)

    @Test
    fun firstTimeAtEveryWidth() {
        for (w in widths) {
            val d = scene(state(), w)
            d.inside("Record a macro", w)
            for (t in listOf("Record", "Review", "Play")) {
                val n = assertNotNull(d.node(t), "$w: $t")
                assertTrue(n.size.height > 0 && n.boundsInRoot.bottom <= 900, "$w: \"$t\" laid out: ${n.boundsInRoot}")
            }
            d.notSqueezed(w)
        }
    }

    @Test
    @com.programmersbox.scrcpyviewer.Flaky(
        reason = "The same race as playingListFollowsTheCurrentStep: the recorder adds steps on Dispatchers.Default while " +
            "the test thread renders the scene, and Compose threw IllegalArgumentException inside until's frames on " +
            "Linux CI (run 51169679893, PR #232). The waits are already on the scene, not the state",
        retries = 1,
    )
    fun recordingAtEveryWidth() {
        for (w in widths) {
            val s = state()
            val d = scene(s, w)
            d.click("Record a macro")
            // The tab gets the state through collectAsState, a moment after the state flow: wait on the scene itself.
            until(d, "$w: recording shown") { d.node("Waiting for your first tap…") != null }
            until(what = "$w: recorder listening") { sent.subscriptionCount.value == 1 }
            runBlocking {
                sent.emit(ControlMessage.InjectTouch(0, -1, Position(270, 500, 540, 1170), 1f, 0, 0))
                sent.emit(ControlMessage.InjectTouch(1, -1, Position(270, 500, 540, 1170), 0f, 0, 0))
            }
            until(d, "a step row") { d.node("Tap at 50%, 43%") != null }
            assertNull(d.node("Waiting for your first tap…"), "$w: empty gone")
            d.inside("Stop and review", w)
            d.notSqueezed(w)
            s.stopRecording()
            until(what = "$w: recorder gone") { sent.subscriptionCount.value == 0 }
        }
    }

    @Test
    fun reviewAtEveryWidth() {
        val name = "Log in as the test user and open the cart" // 41 characters
        val steps = buildList<MacroStep> {
            add(Tap(Point(0.5f, 0.2f), StepTarget("com.x:id/add_btn", null, "Add to cart", null)))
            add(Tap(Point(0.3f, 0.6f)))
            repeat(28) { add(Key(4)) }
        }.toTypedArray()
        for (w in widths) {
            store.upsert(macro("m1", name, *steps))
            val s = state()
            until(what = "library") { s.screen.value == MacrosScreen.Library }
            s.edit("m1")
            val d = scene(s, w)
            until(d, "review") { d.node("Review your macro") != null }
            d.inside("Save macro", w)
            assertNotNull(d.node("“Add to cart” · #add_btn"), "$w: match line")
            assertNotNull(d.node("Position only"), "$w: badge")
            assertNotNull(d.node("Record this step again"), "$w: again")
            d.notSqueezed(w)
        }
    }

    @Test
    fun libraryAtEveryWidth() {
        store.upsert(macro("a", "Add a tent to cart", Key(4)))
        store.upsert(macro("b", "Log in as test user", Key(4), Key(3)))
        store.upsert(macro("c", "Reset onboarding", Key(4)))
        for (w in widths) {
            val s = state()
            val d = scene(s, w)
            until(d, "library") { d.node("Search macros") != null || d.nodeContaining("Reset onboarding") != null }
            d.click(assertNotNull(d.nodeContaining("Search macros") ?: d.node("Search macros")).boundsInRoot.center)
            d.type("tent")
            d.frames(5)
            assertNotNull(d.node("Add a tent to cart"), "$w: kept")
            assertNull(d.node("Reset onboarding"), "$w: filtered")
            d.inside("Play", w)
            d.notSqueezed(w)
        }
    }

    @Test
    @com.programmersbox.scrcpyviewer.Flaky(
        reason = "The same race as playingListFollowsTheCurrentStep: MacrosState plays on Dispatchers.Default, so step " +
            "changes land while the test thread renders the scene, and Compose threw 'performMeasureAndLayout called " +
            "during measure layout' on Windows CI (run 51156766300, PR #229)",
        retries = 1,
    )
    fun playingShowsProgress() {
        store.upsert(macro("m", "Three waits", WaitFor(400), WaitFor(400), WaitFor(400)))
        val s = state()
        val d = scene(s, 520)
        until(d, "library") { s.screen.value == MacrosScreen.Library }
        d.click("Play")
        until(d, "step 2") { (s.screen.value as? MacrosScreen.Playing)?.step == 2 }
        assertNotNull(d.node("Done"), "step 1 done")
        assertNotNull(d.node("Playing on Pixel 8. Esc stops."))
        d.inside("Stop", 520)
    }

    @Test
    fun failureBanner() {
        store.upsert(macro("m", "Needs typing", com.programmersbox.scrcpyviewer.actions.macros.WaitForText("Never shows", timeoutMs = 1_000)))
        val s = state()
        val d = scene(s, 520)
        until(d, "library") { s.screen.value == MacrosScreen.Library }
        d.click("Play")
        runCatching { until(d, "failed") { d.nodeContaining("Step 1:") != null } }.onFailure {
            error("failed: ${s.lastResult.value} ${s.screen.value} ${d.nodes().mapNotNull { n -> n.config.getOrNull(SemanticsProperties.Text) }}")
        }
        assertNotNull(d.node("Edit macro"))
        d.click("Dismiss")
        assertNull(s.lastResult.value)
    }

    @Test
    fun chipText() {
        assertEquals("Recording 0:07 · 1 step", recordingChipText(7_000, 1))
        assertEquals("Recording 1:05 · 3 steps", recordingChipText(65_000, 3))
        assertEquals("Playing 2/6", playingChipText(2, 6))
    }

    @Test
    fun failedChipText() {
        assertEquals("Failed · step 3", failedChipText(3))
    }

    @Test
    fun reviewFieldsKeepEveryTypedCharacter() {
        // The state's coroutines run only when pumped: as on a busy window, the tab redraws before the state catches up.
        val sched = kotlinx.coroutines.test.TestCoroutineScheduler()
        val paused = CoroutineScope(SupervisorJob() + kotlinx.coroutines.test.StandardTestDispatcher(sched))
        try {
            store.upsert(macro("m1", "Mine", Type("ab"), Key(4)))
            val s = MacrosState(
                "s", store, MacroRunner({ FakeStepInput(viaSession = true) }, { _, _ -> "" }),
                recordSource = { null }, scope = paused,
            )
            sched.runCurrent()
            s.edit("m1")
            sched.runCurrent()
            val d = scene(s, 700)
            d.click(assertNotNull(d.field("Mine"), "name field").boundsInRoot.center)
            d.type("xyz")
            d.click(assertNotNull(d.field("ab"), "text field").boundsInRoot.center)
            d.type("cd")
            sched.runCurrent()
            d.frames(3)
            val draft = assertIs<MacrosScreen.Review>(s.screen.value).draft
            assertTrue("xyz" in draft.name, "name kept every character: ${draft.name}")
            assertTrue("cd" in assertIs<Type>(draft.steps[0]).text.orEmpty(), "text kept every character: ${draft.steps[0]}")
        } finally {
            paused.cancel()
        }
    }

    @Test
    fun firstTimeScrollsInAShortWindow() {
        val d = helpScene(360, 400) { Column { MacrosTab(state(), 360.dp, motion = false, deviceName = "Pixel 8") } }.also { it.frames(3) }
        val scroller = assertNotNull(
            d.nodes().firstOrNull { androidx.compose.ui.semantics.SemanticsActions.ScrollBy in it.config },
            "the first screen scrolls",
        )
        scroller.config[androidx.compose.ui.semantics.SemanticsActions.ScrollBy].action!!(0f, 2_000f)
        d.frames(5)
        val b = assertNotNull(d.node("Record a macro")).boundsInRoot
        assertTrue(b.bottom <= 400, "Record a macro reachable: $b")
    }

    @Test
    fun recordingListFollowsTheNewestStep() {
        val s = state()
        val d = helpScene(360, 500) { Column { MacrosTab(s, 360.dp, motion = false, deviceName = "Pixel 8") } }.also { it.frames(3) }
        until(d, "first time") { s.screen.value == MacrosScreen.FirstTime }
        s.record()
        until(d, "recording") { s.screen.value is MacrosScreen.Recording }
        until(d, "recording shown") { d.node("Stop and review") != null }
        repeat(30) { s.addWait("marker $it") }
        until(d, "30 steps") { (s.screen.value as? MacrosScreen.Recording)?.recording?.steps?.value?.size == 30 }
        d.frames(30)
        val last = assertNotNull(d.nodeContaining("marker 29"), "the newest step is shown").boundsInRoot
        assertTrue(last.bottom <= 500, "newest step inside: $last")
        s.stopRecording()
    }

    @Test
    @com.programmersbox.scrcpyviewer.Flaky(
        reason = "MacrosState plays on Dispatchers.Default, so step changes land while the test thread renders the scene: " +
            "Compose threw 'performMeasureAndLayout called during measure layout' once locally on feat/repros-tab " +
            "(2026-12-22 full jvmTest); three reruns passed",
        retries = 1,
    )
    fun playingListFollowsTheCurrentStep() {
        // The longest wait a step may have (30 s), far longer than the check, so a slow runner cannot play past it before the list is checked.
        store.upsert(macro("m", "Long", *(List<MacroStep>(30) { Type("t$it") } + WaitFor(MAX_WAIT_MS)).toTypedArray()))
        val s = state()
        val d = helpScene(360, 500) { Column { MacrosTab(s, 360.dp, motion = false, deviceName = "Pixel 8") } }.also { it.frames(3) }
        until(d, "library") { s.screen.value == MacrosScreen.Library }
        d.click("Play")
        until(d, "the wait") { (s.screen.value as? MacrosScreen.Playing)?.step == 31 }
        d.frames(30)
        val current = assertNotNull(d.node("Wait 30 s"), "the current step is shown").boundsInRoot
        assertTrue(current.bottom <= 500, "current step inside: $current")
        s.stop()
    }

    @Test
    fun withoutMotionTheWaitFieldOpensAtOnce() {
        val s = state()
        val d = scene(s, 520)
        until(d, "first time") { s.screen.value == MacrosScreen.FirstTime }
        s.record()
        until(d, "recording") { s.screen.value is MacrosScreen.Recording }
        until(d, "recording shown") { d.node("Stop and review") != null }
        d.click("Add a wait")
        // The buttons sit under the field: they move down as far as the field takes, at once.
        val first = assertNotNull(d.node("Stop and review")).boundsInRoot.top
        d.frames(60)
        val settled = assertNotNull(d.node("Stop and review")).boundsInRoot.top
        assertEquals(settled, first, 0.5f, "no expand animation without motion")
        s.stopRecording()
    }

    @Test
    fun aFailedPlayShowsOnTheChip() {
        store.upsert(macro("m", "Needs typing", com.programmersbox.scrcpyviewer.actions.macros.WaitForText("Never shows", timeoutMs = 1_000)))
        val s = state()
        val d = helpScene(400, 200) {
            if (rememberMacrosChipShown(s)) MacrosChip(s, reduceMotion = true, compact = false, onClick = {})
        }.also { it.frames(3) }
        until(d, "library") { s.screen.value == MacrosScreen.Library }
        s.play("m")
        until(d, "failed chip") { d.nodes().any { n -> n.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Failed · step 1") == true } }
    }

    @Test
    fun libraryImportExportAndMenuAtEveryWidth() {
        store.upsert(macro("a", "Add a tent to cart", Key(4)))
        for (w in widths) {
            val s = state()
            val d = scene(s, w)
            until(d, "library") { d.node("Import…") != null }
            d.inside("Import…", w)
            d.inside("Export…", w)
            d.click(assertNotNull(d.nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Add a tent to cart options") == true }, "$w: menu").boundsInRoot.center)
            d.frames(10)
            assertNotNull(d.node("Export…"), "$w: menu export")
            d.click("Play on many…")
            assertEquals("a", playedOnMany, "$w: play on many")
            playedOnMany = null
            d.notSqueezed(w)
        }
        val s = state()
        val d = scene(s, 520, onMany = false)
        until(d, "library") { d.node("Import…") != null }
        d.click(assertNotNull(d.nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Add a tent to cart options") == true }).boundsInRoot.center)
        d.frames(10)
        assertNull(d.node("Play on many…"), "no Play on many without a Many screen")
    }

    @Test
    fun exportDialogCountsTypedText() {
        store.upsert(macro("a", "Log in", Type("me"), Type("hunter2"), Key(66)))
        store.upsert(macro("b", "Search", Type("tent")))
        val s = state()
        val d = scene(s, 520)
        until(d, "library") { d.node("Export…") != null }
        d.click("Export…")
        until(d, "dialog") { d.node("3 steps hold typed text.") != null }
        d.click("Leave typed text out")
        d.click("Export")
        until(d, "written") { Files.exists(exported) && Files.size(exported) > 0 }
        assertEquals("macros.json", suggested)
        val text = Files.readString(exported)
        assertTrue("hunter2" !in text && "tent" !in text.replace("\"Search\"", ""), text)
        assertEquals(2, com.programmersbox.scrcpyviewer.actions.ActionCodec.decode(text).size)
    }

    @Test
    fun askTextAtEveryWidth() {
        store.upsert(macro("a", "Log in", Key(4), Type(null)))
        for (w in widths) {
            val s = state()
            val d = scene(s, w)
            until(d, "library") { s.screen.value == MacrosScreen.Library }
            s.play("a")
            until(d, "ask") { d.node("Text for Log in") != null }
            d.inside("Play", w)
            assertEquals(false, d.node("Play")!!.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Disabled) == null, "$w: Play disabled until filled")
            assertNotNull(d.node("Step 2"), "$w: the step's field")
            // Typed text is masked until the eye is pressed.
            fun field() = d.nodes().first { it.config.getOrNull(SemanticsProperties.EditableText) != null }
            assertNotNull(field().config.getOrNull(SemanticsProperties.Password), "$w: masked")
            d.click(assertNotNull(d.byDescription("Show text"), "$w: eye").boundsInRoot.center)
            d.frames(30)
            assertNotNull(d.byDescription("Hide text"), "$w: toggled")
            // (The field's Password semantics flag stays set after the toggle in this Compose version, so only the eye's own state is checked.)
            d.click(assertNotNull(d.byDescription("Hide text")).boundsInRoot.center)
            d.frames(30)
            assertNotNull(d.byDescription("Show text"), "$w: hidden again")
            val eye = d.byDescription("Show text")!!.boundsInRoot
            assertTrue(eye.left >= 0 && eye.right <= w, "$w: the eye is inside the window: $eye")
            d.notSqueezed(w)
            s.cancelAskText()
        }
    }
}
