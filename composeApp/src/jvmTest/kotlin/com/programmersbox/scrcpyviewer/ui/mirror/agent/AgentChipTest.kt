package com.programmersbox.scrcpyviewer.ui.mirror.agent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.agent.AgentRecordingNote
import com.programmersbox.scrcpyviewer.scrcpy.SessionStatus
import com.programmersbox.scrcpyviewer.ui.bugreport.ElapsedClock
import com.programmersbox.scrcpyviewer.ui.bugreport.LocalElapsedClock
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorUiState
import com.programmersbox.scrcpyviewer.ui.mirror.TopStrip
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.ArrangeState
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.ArrangeStrip
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.arrangeStrip
import com.programmersbox.scrcpyviewer.ui.mirror.follow.FollowCandidate
import com.programmersbox.scrcpyviewer.ui.mirror.follow.FollowRole
import com.programmersbox.scrcpyviewer.ui.mirror.follow.FollowStrip
import com.programmersbox.scrcpyviewer.ui.mirror.follow.StripMins
import com.programmersbox.scrcpyviewer.ui.mirror.follow.stripRoom
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.settings.click
import com.programmersbox.scrcpyviewer.ui.settings.key
import com.programmersbox.scrcpyviewer.ui.settings.node
import com.programmersbox.scrcpyviewer.ui.settings.nodes
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.window.AppTitleBarScope
import com.programmersbox.scrcpyviewer.ui.window.WindowChrome
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The agent chip in the mirror window's title bar: shown while an agent is on the phone, its name from 520 dp up, a
 * dot below, the popover with Take back. One scene per width; motion is passed explicitly (CI runners report reduce
 * motion on).
 */
@OptIn(ExperimentalComposeUiApi::class)
class AgentChipTest {
    private val scenes = ArrayList<ImageComposeScene>()

    @AfterTest
    fun tearDown() = scenes.forEach { it.close() }

    private object Bar : AppTitleBarScope {
        override val chrome get() = WindowChrome.Custom
        override fun Modifier.interactive(key: String): Modifier = this
    }

    private val ui = MirrorUiState(
        model = "Pixel 8 Pro",
        details = "Android 15 · USB",
        status = SessionStatus.Running,
        frameSize = IntSize(1344, 2992),
        fps = 59.8,
        fittedScale = 0.37f,
        command = "scrcpy -s 39121FDJH004AB",
    )

    private val claude = AgentPresence("claude-code", "Claude Code", "set_apps Chrome", granted = true)
    private val codex = AgentPresence("codex", "Codex", null, granted = false)
    private val takenBack = ArrayList<String>()
    private var stops = 0

    /** The timer's time: 1:05 after a recording that started at 0. Tests move it and release ticks by hand. */
    private var nowMillis = 65_000L
    private val ticks = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.UNLIMITED)
    private val clock = ElapsedClock(now = { nowMillis }, awaitTick = { ticks.receive() })

    private val recording = AgentRecordingNote("claude-code", 0L)

    private fun strip(vararg agents: AgentPresence, reduce: Boolean = true, recording: AgentRecordingNote? = null) =
        AgentStrip(agents.toList(), reduce, onTakeBack = { takenBack += it }, recording = recording, onStopRecording = { stops++ })

    private class Rig(val driver: SceneDriver, val set: (AgentStrip?) -> Unit)

    private fun scene(
        width: Int,
        agent: AgentStrip?,
        follow: FollowStrip? = null,
        arrange: ArrangeStrip? = null,
    ): Rig {
        var current by mutableStateOf(agent)
        val s = ImageComposeScene(width, 300, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(LocalElapsedClock provides clock) {
                    Box(Modifier.fillMaxSize()) { Bar.TopStrip(ui, follow, arrange, current) {} }
                }
            }
        }
        scenes += s
        val d = SceneDriver(s)
        d.frames(40)
        return Rig(d) { current = it }
    }

    private fun SceneDriver.chip(): SemanticsNode? =
        nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == "agent chip" && it.boundsInRoot.width >= 1f }

    private fun SceneDriver.shown(text: String) = node(text)?.let { it.boundsInRoot.width >= 1f } == true

    private fun SceneDriver.description(): String? =
        chip()?.config?.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()

    @Test
    fun `no agents, no chip`() = onEdt {
        assertNull(scene(1000, null).driver.chip())
        assertNull(scene(1000, strip()).driver.chip())
    }

    @Test
    fun `chip shows the name at 520 and up`() = onEdt {
        listOf(520, 1000).forEach {
            val r = scene(it, strip(claude))
            assertNotNull(r.driver.chip(), "chip at $it")
            assertTrue(r.driver.shown("Claude Code"), "name at $it")
        }
    }

    @Test
    fun `chip is a dot at 344`() = onEdt {
        val r = scene(344, strip(claude))
        assertNotNull(r.driver.chip())
        assertFalse(r.driver.shown("Claude Code"))
        assertEquals("Claude Code is using this phone", r.driver.description())
    }

    @Test
    fun `chip at 344 with follow and arrange squeezes no text`() = onEdt {
        val follow = FollowStrip(
            FollowRole.Follower("A"), listOf(FollowCandidate("A", "Galaxy A15 5G")), captureOn = false,
            leaderTitle = "Galaxy A15 5G", layoutDiffers = true, onChange = {}, reduceMotion = true,
        )
        val r = scene(344, strip(claude), follow, arrangeStrip(2, ArrangeState(), {}, {}, reduceMotion = true))
        val d = r.driver
        val chip = assertNotNull(d.chip())
        assertTrue(chip.boundsInRoot.left >= 0f && chip.boundsInRoot.right <= 344f, "chip inside: ${chip.boundsInRoot}")
        val squeezed = d.nodes().filter { n ->
            if (n.size.width !in 1..39) return@filter false
            val texts = n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
            if (texts.none { it.length > 3 }) return@filter false
            val layouts = mutableListOf<TextLayoutResult>()
            n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            layouts.isEmpty() || layouts.any { it.lineCount > 1 }
        }
        assertTrue(squeezed.isEmpty(), "texts squeezed under 40 px: ${squeezed.map { it.config.getOrNull(SemanticsProperties.Text) }}")
    }

    @Test
    fun `popover take back calls back with the tool`() = onEdt {
        val r = scene(1000, strip(claude))
        r.driver.click(assertNotNull(r.driver.chip()).boundsInRoot.center)
        r.driver.frames(20)
        assertTrue(r.driver.shown("Claude Code can change this phone"))
        assertTrue(r.driver.shown("Last: set_apps Chrome"))
        r.driver.click("Take back")
        assertEquals(listOf("claude-code"), takenBack)
    }

    @Test
    fun `an agent that only read says so`() = onEdt {
        val r = scene(1000, strip(codex))
        r.driver.click(assertNotNull(r.driver.chip()).boundsInRoot.center)
        r.driver.frames(20)
        assertTrue(r.driver.shown("Codex read this phone"))
        assertFalse(r.driver.nodes().any { n -> n.config.getOrNull(SemanticsProperties.Text)?.any { it.text.startsWith("Last:") } == true })
    }

    @Test
    fun `an agent that only records says so`() = onEdt {
        val recorder = AgentPresence("claude-code", "Claude Code", "recording_start", granted = false)
        val r = scene(1000, strip(recorder, codex, recording = recording))
        r.driver.click(assertNotNull(r.driver.chip()).boundsInRoot.center)
        r.driver.frames(20)
        assertTrue(r.driver.shown("Claude Code is recording this phone"))
        assertTrue(r.driver.shown("Codex read this phone"), "the agent that doesn't record still only read")
        assertFalse(r.driver.shown("Claude Code read this phone"))
    }

    @Test
    fun `take back one of two agents keeps the chip`() = onEdt {
        val r = scene(1000, strip(claude, codex))
        assertTrue(r.driver.shown("2 agents"))
        r.driver.click(assertNotNull(r.driver.chip()).boundsInRoot.center)
        r.driver.frames(20)
        assertTrue(r.driver.shown("Claude Code can change this phone"))
        assertTrue(r.driver.shown("Codex read this phone"))
        r.set(strip(codex))
        r.driver.frames(60)
        assertNotNull(r.driver.chip())
        assertTrue(r.driver.shown("Codex"), "chip names the one left")
        assertFalse(r.driver.shown("Claude Code can change this phone"), "popover lists only the one left")
        assertTrue(r.driver.shown("Codex read this phone"))
    }

    @Test
    fun `Esc closes the popover`() = onEdt {
        val r = scene(1000, strip(claude))
        r.driver.click(assertNotNull(r.driver.chip()).boundsInRoot.center)
        r.driver.frames(20)
        assertTrue(r.driver.shown("Take back"))
        r.driver.key(Key.Escape)
        r.driver.frames(60)
        assertFalse(r.driver.shown("Take back"))
    }

    @Test
    fun `a click outside closes the popover`() = onEdt {
        val r = scene(1000, strip(claude))
        r.driver.click(assertNotNull(r.driver.chip()).boundsInRoot.center)
        r.driver.frames(20)
        assertTrue(r.driver.shown("Take back"))
        r.driver.click(androidx.compose.ui.geometry.Offset(100f, 250f))
        r.driver.frames(60)
        assertFalse(r.driver.shown("Take back"))
    }

    @Test
    fun `chip enters with motion, then settles`() = onEdt {
        val r = scene(1000, null)
        r.set(strip(claude, reduce = false))
        val d = r.driver
        d.frames(3)
        val early = assertNotNull(d.chip(), "chip started to appear").boundsInRoot.width
        d.frames(120)
        val settled = assertNotNull(d.chip()).boundsInRoot.width
        assertTrue(early > 0f && early < settled, "mid-animation $early strictly between 0 and $settled")
        d.frames(30)
        assertEquals(settled, d.chip()!!.boundsInRoot.width)
    }

    @Test
    fun `the label changing glides the chip's width, then settles`() = onEdt {
        val r = scene(1000, strip(claude, reduce = false))
        val d = r.driver
        val before = assertNotNull(d.chip()).boundsInRoot.width
        r.set(strip(claude, codex, reduce = false))
        d.frames(3)
        val mid = assertNotNull(d.chip()).boundsInRoot.width
        d.frames(120)
        val after = assertNotNull(d.chip()).boundsInRoot.width
        assertTrue(after < before, "'2 agents' is narrower than 'Claude Code': $after < $before")
        assertTrue(mid < before && mid > after, "mid-animation $mid strictly between $after and $before")
        d.frames(30)
        assertEquals(after, d.chip()!!.boundsInRoot.width)
    }

    @Test
    fun `reduced motion snaps the width`() = onEdt {
        val r = scene(1000, strip(claude))
        val d = r.driver
        r.set(strip(claude, codex))
        d.frames(3)
        val w = d.chip()!!.boundsInRoot.width
        d.frames(60)
        assertEquals(w, d.chip()!!.boundsInRoot.width)
    }

    /** The chip's pixels over a window of [frames] frames, as a set of distinct renders. */
    private fun SceneDriver.chipRenders(frames: Int, every: Int): List<List<Int>> {
        val b = assertNotNull(chip()).boundsInRoot
        return List(frames) {
            frames(every)
            val px = snapshot()
            buildList {
                for (y in b.top.toInt() until b.bottom.toInt()) for (x in b.left.toInt() until b.right.toInt()) add(px[x, y].hashCode())
            }
        }
    }

    @Test
    fun `the dot pulses, and not under reduced motion`() = onEdt {
        val moving = scene(1000, strip(claude, reduce = false)).driver.chipRenders(4, 20)
        assertTrue(moving.distinct().size > 1, "the ring changes the chip over time")
        val still = scene(1000, strip(claude, reduce = true)).driver.chipRenders(4, 20)
        assertEquals(1, still.distinct().size, "no ring under reduced motion")
    }

    @Test
    fun `the chip's room moves every cutoff up`() {
        val mins = StripMins(details = 740.dp, copy = 620.dp, fit = 480.dp, zoom = 340.dp)
        fun room(w: Int, agent: Int) = stripRoom(w.dp, mins, true, null, null, agent = agent.dp)
        assertTrue(room(620, 0).copy)
        assertFalse(room(620, 40).copy)
        assertTrue(room(660, 40).copy)
        assertTrue(room(340, 0).zoom)
        assertFalse(room(340, 38).zoom)
        assertTrue(room(378, 38).zoom)
    }

    /** How many of the chip's pixels are red (the theme's error color, light theme). */
    private fun SceneDriver.redPixels(): Int {
        val b = assertNotNull(chip()).boundsInRoot
        val px = snapshot()
        var n = 0
        for (y in b.top.toInt() until b.bottom.toInt()) for (x in b.left.toInt() until b.right.toInt()) {
            val c = px[x, y]
            if (c.red > 0.55f && c.green < 0.35f && c.blue < 0.35f) n++
        }
        return n
    }

    @Test
    fun recordingShowsRedDotAndTimer() = onEdt {
        val r = scene(1000, strip(claude, recording = recording))
        val d = r.driver
        assertTrue(d.shown("Claude Code"), "name stays")
        assertTrue(d.shown("01:05"), "timer")
        assertTrue(d.redPixels() > 10, "red dot")
        nowMillis = 66_000L
        ticks.trySend(Unit)
        d.frames(2)
        assertTrue(d.shown("01:06"), "timer ticks")
        assertFalse(d.shown("01:05"))
    }

    @Test
    fun `no recording, no red and no timer`() = onEdt {
        val d = scene(1000, strip(claude)).driver
        assertEquals(0, d.redPixels())
        assertFalse(d.shown("01:05"))
    }

    @Test
    fun `the timer widens the chip`() = onEdt {
        val plain = assertNotNull(scene(1000, strip(claude)).driver.chip()).boundsInRoot.width
        val rec = assertNotNull(scene(1000, strip(claude, recording = recording)).driver.chip()).boundsInRoot.width
        assertTrue(rec > plain + 20f, "recording chip $rec wider than $plain")
    }

    @Test
    fun `recording chip and popover fit at every width`() = onEdt {
        listOf(344, 520, 700, 1000).forEach { w ->
            val r = scene(w, strip(claude, recording = recording))
            val d = r.driver
            val chip = assertNotNull(d.chip(), "chip at $w")
            assertTrue(chip.boundsInRoot.left >= 0f && chip.boundsInRoot.right <= w, "chip inside at $w: ${chip.boundsInRoot}")
            assertEquals(w >= 520, d.shown("01:05"), "timer at $w")
            d.click(chip.boundsInRoot.center)
            d.frames(20)
            val stop = assertNotNull(d.node("Stop"), "Stop at $w")
            assertTrue(stop.boundsInRoot.left >= 0f && stop.boundsInRoot.right <= w, "Stop inside at $w: ${stop.boundsInRoot}")
            val squeezed = d.nodes().filter { n ->
                if (n.size.width !in 1..39) return@filter false
                val texts = n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
                if (texts.none { it.length > 3 }) return@filter false
                val layouts = mutableListOf<TextLayoutResult>()
                n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                layouts.isEmpty() || layouts.any { it.lineCount > 1 }
            }
            assertTrue(squeezed.isEmpty(), "texts squeezed under 40 px at $w: ${squeezed.map { it.config.getOrNull(SemanticsProperties.Text) }}")
        }
    }

    @Test
    fun narrowChipTurnsRed() = onEdt {
        val plain = scene(344, strip(claude)).driver
        assertEquals(0, plain.redPixels(), "no red without a recording")
        val r = scene(344, strip(claude, recording = recording))
        val d = r.driver
        assertEquals(AGENT_CHIP_COMPACT.value, assertNotNull(d.chip()).boundsInRoot.width, "still the dot alone")
        assertFalse(d.shown("01:05"), "no timer under 520")
        assertTrue(d.redPixels() > 10, "the dot turns red")
    }

    @Test
    fun popoverStopStopsTheRecording() = onEdt {
        val r = scene(1000, strip(claude, recording = recording))
        r.driver.click(assertNotNull(r.driver.chip()).boundsInRoot.center)
        r.driver.frames(20)
        assertTrue(r.driver.shown("Recording · 01:05"))
        r.driver.click("Stop")
        assertEquals(1, stops)
        assertTrue(takenBack.isEmpty())
    }

    @Test
    fun `popover without a recording has no Stop`() = onEdt {
        val r = scene(1000, strip(claude))
        r.driver.click(assertNotNull(r.driver.chip()).boundsInRoot.center)
        r.driver.frames(20)
        assertTrue(r.driver.shown("Take back"))
        assertFalse(r.driver.shown("Stop"))
    }

    @Test
    fun `the recording widens in with motion, then settles`() = onEdt {
        val r = scene(1000, strip(claude, reduce = false))
        val d = r.driver
        d.frames(60)
        val before = assertNotNull(d.chip()).boundsInRoot.width
        r.set(strip(claude, reduce = false, recording = recording))
        d.frames(3)
        val mid = assertNotNull(d.chip()).boundsInRoot.width
        d.frames(120)
        val after = assertNotNull(d.chip()).boundsInRoot.width
        assertTrue(mid > before && mid < after, "mid-animation $mid strictly between $before and $after")
        d.frames(30)
        assertEquals(after, d.chip()!!.boundsInRoot.width)
    }

    @Test
    fun `reduced motion snaps the recording's width`() = onEdt {
        val r = scene(1000, strip(claude))
        val d = r.driver
        val before = assertNotNull(d.chip()).boundsInRoot.width
        r.set(strip(claude, recording = recording))
        d.frames(1)
        val w = d.chip()!!.boundsInRoot.width
        assertTrue(w > before, "snapped wider at once: $w > $before")
        d.frames(60)
        assertEquals(w, d.chip()!!.boundsInRoot.width)
    }

    @Test
    fun `a recording keeps its agent on the chip`() {
        val agents = agentPresences(emptyList(), emptyList(), emptyList(), emptyList(), emptyMap(), recording = "claude-code")
        assertEquals(listOf("claude-code"), agents.map { it.tool })
    }

    @Test
    fun `timer reads minutes and seconds`() {
        assertEquals("00:00", agentRecordingLabel(-5))
        assertEquals("01:05", agentRecordingLabel(65_999))
        assertEquals("30:00", agentRecordingLabel(1_800_000))
    }
}
