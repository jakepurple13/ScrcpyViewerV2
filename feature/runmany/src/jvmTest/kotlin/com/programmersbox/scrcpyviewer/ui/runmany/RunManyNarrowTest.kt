package com.programmersbox.scrcpyviewer.ui.runmany

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.programmersbox.scrcpyviewer.ui.navigation.RunMode
import com.programmersbox.scrcpyviewer.ui.onEdt
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The Run on many screen at 360, 520, 700 and 1000 dp, laid out offscreen (1 px = 1 dp) and read off the semantics
 * tree. Widths are the screen's content width. Motion is on and passed explicitly: CI runners report reduce motion on.
 */
@OptIn(ExperimentalComposeUiApi::class)
class RunManyNarrowTest {
    private val widths = listOf(360, 520, 700, 1000)

    private fun at(width: Int, block: RunManyScene.() -> Unit) = onEdt {
        val scene = runManyScene(width, pickedState())
        try {
            scene.driver.frames(90)
            scene.block()
        } finally {
            scene.close()
        }
    }

    /** "All phones" texts inside the command card (the phones chip), not the console's tab. */
    private fun RunManyScene.chipInCard(): Boolean {
        val card = tagged(CardTag).boundsInRoot
        return text("All phones").any { card.contains(it.boundsInRoot.center) }
    }

    @Test
    fun wideShowsPhoneListColumn() = at(1000) {
        assertTrue(text("Phones").isNotEmpty(), "the phone list's header at 1000")
        assertTrue(!chipInCard(), "no phones chip in the card at 1000")
    }

    @Test
    fun narrowUsesPhonesChip() {
        for (w in listOf(700, 520, 360)) at(w) {
            assertTrue(text("Phones").isEmpty(), "no phone list column at $w")
            assertTrue(chipInCard(), "the phones chip in the card at $w")
        }
    }

    @Test
    fun runButtonInsideWindowAtEveryWidth() {
        for (w in widths) at(w) {
            val run = text("Run on 4").map { unclipped(it) }
            assertTrue(run.isNotEmpty(), "Run on 4 shown at $w")
            assertTrue(run.all { it.left >= -0.5f && it.right <= w + 0.5f && it.top >= 0f && it.bottom <= height + 0.5f }, "Run on 4 inside the window at $w: $run")
            val squeezed = squeezedTexts()
            assertTrue(squeezed.isEmpty(), "texts squeezed under 40 px at $w: $squeezed")
        }
    }

    @Test
    fun modeLabelsDropBelow640() {
        at(520) {
            assertTrue(text("Quick action").isEmpty(), "no Quick action label at 520")
            val tab = assertNotNull(described("Quick action").firstOrNull(), "the Quick action icon is described")
            val center = tab.boundsInRoot.center
            driver.scene.sendPointerEvent(PointerEventType.Move, center, type = PointerType.Mouse)
            driver.frames(2)
            driver.scene.sendPointerEvent(PointerEventType.Move, center.copy(x = center.x + 1f), type = PointerType.Mouse)
            val until = System.currentTimeMillis() + 10_000
            while (text("Quick action").isEmpty() && System.currentTimeMillis() < until) {
                Thread.sleep(50)
                driver.frames(1)
            }
            assertTrue(text("Quick action").isNotEmpty(), "hovering the tab shows the Quick action tooltip")
        }
        at(700) { assertTrue(text("Quick action").isNotEmpty(), "the Quick action label at 700") }
    }

    @Test
    fun consoleAboveCard() {
        for (w in widths) at(w) {
            val console = tagged(ConsoleTag).boundsInRoot
            val card = tagged(CardTag).boundsInRoot
            assertTrue(console.top < card.top, "console above the card at $w: $console, $card")
            assertTrue(console.height >= ConsoleMinHeight.value - 0.5f, "console at least 150 dp at $w: $console")
        }
    }

    /** 25 phones, 24 picked, Install with a file: the chip reads "24 phones" and Run "Install on 24". */
    private fun installOn24(): RunManyUiState {
        val all = pickedState(25)
        val left = all.phones.last().key
        return all.copy(picks = all.picks - left, mode = RunMode.Install, apks = listOf(Path.of("app.apk")))
    }

    /** The clickable node around [label] (a text or a description), in root coordinates. */
    private fun RunManyScene.control(label: String): Rect {
        fun SemanticsNode.has(): Boolean = label in texts(this) ||
            config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true || children.any { it.has() }
        val card = tagged(CardTag).boundsInRoot
        val node = nodes().last { SemanticsActions.OnClick in it.config && it.has() && card.contains(it.boundsInRoot.center) }
        return unclipped(node)
    }

    @Test
    fun footerNeverOverlaps() {
        // Card widths 430 and 460 (narrow: 12 dp margins) and 780 (wide: 20 dp margins and the 264 dp phone column).
        for ((screen, card) in listOf(454 to 430, 484 to 460, 1084 to 780)) onEdt {
            val scene = runManyScene(screen, installOn24())
            try {
                scene.driver.frames(90)
                with(scene) {
                    assertEquals(card.toFloat(), tagged(CardTag).boundsInRoot.width, 1f, "card width at $screen")
                    val parts = buildList {
                        if (screen < 760) add("24 phones" to control("24 phones"))
                        add("All at once" to control("All at once"))
                        add("One by one" to control("One by one"))
                        add("Install on 24" to control("Install on 24"))
                    }
                    val cardBounds = tagged(CardTag).boundsInRoot
                    for ((name, r) in parts) {
                        assertTrue(r.left >= cardBounds.left - 0.5f && r.right <= cardBounds.right + 0.5f, "$name inside the card at card $card: $r in $cardBounds")
                    }
                    for (i in parts.indices) for (j in i + 1 until parts.size) {
                        val a = parts[i].second
                        val b = parts[j].second
                        val overlap = a.intersect(b)
                        assertTrue(overlap.width <= 1f || overlap.height <= 1f, "${parts[i].first} $a overlaps ${parts[j].first} $b at card $card")
                    }
                    assertTrue(squeezedTexts().isEmpty(), "squeezed at card $card: ${squeezedTexts()}")
                }
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun narrowMenuShowsAndClearsTheConnectionFilter() = onEdt {
        val start = pickedState(25).copy(linkFilter = setOf(Connection.Usb))
        val scene = runManyScene(520, start) { e ->
            if (e is RunManyEvent.ToggleLink) {
                val f = state.value.linkFilter
                state.value = state.value.copy(linkFilter = if (e.connection in f) f - e.connection else f + e.connection)
            }
        }
        try {
            with(scene) {
                driver.frames(60)
                click("Pick phones")
                driver.frames(60)
                assertTrue(text("All shown").isNotEmpty(), "the menu says the filter is on")
                assertTrue(text("moto g play").isEmpty(), "the Wi-Fi phone is filtered out")
                click("USB 23")
                driver.frames(60)
                assertTrue(text("All connected").isNotEmpty(), "the filter is cleared from the menu")
                assertTrue(text("moto g play").isNotEmpty(), "the Wi-Fi phone is back")
            }
        } finally {
            scene.close()
        }
    }

    @Test
    fun macrosChipAndPromptAtEveryWidth() {
        val actions = List(8) { com.programmersbox.scrcpyviewer.actions.RunOnceAction("q$it", "Action $it", command = "echo $it") } +
            listOf(
                com.programmersbox.scrcpyviewer.actions.StepsAction("m1", "Log in", steps = listOf(com.programmersbox.scrcpyviewer.actions.macros.Type(null))),
                com.programmersbox.scrcpyviewer.actions.StepsAction("m2", "Add to cart", steps = listOf(com.programmersbox.scrcpyviewer.actions.macros.Key(4))),
            )
        val base = pickedState().copy(mode = com.programmersbox.scrcpyviewer.ui.navigation.RunMode.Action, tiles = com.programmersbox.scrcpyviewer.runmany.actionTiles(actions))
        for (w in widths) {
            onEdt {
                val scene = runManyScene(w, base)
                try {
                    scene.driver.frames(90)
                    // The filter chips scroll sideways when they don't fit: the Macros chip is there to scroll to.
                    val chip = scene.nodes().filter { "Macros" in scene.texts(it) }.map { scene.unclipped(it) }
                    assertTrue(chip.isNotEmpty(), "Macros chip at $w: ${scene.nodes().flatMap { scene.texts(it) }.filter { it.length < 15 }}")
                    if (w >= 700) assertTrue(chip.all { it.left >= -0.5f && it.right <= w + 0.5f }, "Macros chip inside at $w: $chip")
                    scene.state.value = scene.state.value.copy(macroTexts = MacroTextPrompt("m1", "Log in", listOf(1)))
                    scene.driver.frames(60)
                    val run = scene.text("Run").map { scene.unclipped(it) }
                    assertTrue(run.isNotEmpty() && run.all { it.left >= -0.5f && it.right <= w + 0.5f && it.bottom <= scene.height + 0.5f }, "prompt Run inside at $w: $run")
                    assertTrue(scene.text("Step 1").isNotEmpty(), "Step 1 field at $w")
                    val squeezed = scene.squeezedTexts()
                    assertTrue(squeezed.isEmpty(), "texts squeezed at $w: $squeezed")
                } finally {
                    scene.close()
                }
            }
        }
    }
}
