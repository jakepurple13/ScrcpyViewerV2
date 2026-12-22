package com.programmersbox.scrcpyviewer.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.programmersbox.scrcpyviewer.state.KeepWindow
import com.programmersbox.scrcpyviewer.state.ReproSettings
import com.programmersbox.scrcpyviewer.state.Settings
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.update.UpdateUiState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Settings › Repro: the window length, the source switches and their costs, and the memory line. */
class ReproSettingsSceneTest {
    private class Page(val width: Int, repro: ReproSettings) {
        var repro by mutableStateOf(repro)
        lateinit var driver: SceneDriver
        val updates = mutableListOf<(ReproSettings) -> ReproSettings>()
    }

    private fun page(width: Int, repro: ReproSettings = ReproSettings(), openWindows: Int = 1, block: Page.() -> Unit) {
        val p = Page(width, repro)
        onEdt {
            val info = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = IntSize(width, 2400)
            }
            val nav = SettingsNav(selected = SettingsCategoryId.Repro)
            val actions = SettingsActions(onRepro = { change -> p.updates += change; p.repro = change(p.repro) })
            p.driver = SceneDriver(ImageComposeScene(width, 2400, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                        Surface {
                            Box(Modifier.width(width.dp).height(2400.dp)) {
                                SettingsContent(
                                    SettingsUiState(settings = Settings(repro = p.repro), openMirrorCount = openWindows),
                                    UpdateUiState(), nav, actions,
                                )
                            }
                        }
                    }
                }
            })
            p.driver.frames(120)
        }
        try {
            p.block()
        } finally {
            onEdt { p.driver.scene.close() }
        }
    }

    private fun Page.nodes(): List<SemanticsNode> {
        val all = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) {
            all += n
            n.children.forEach(::walk)
        }
        onEdt { driver.scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) } }
        return all
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.rect() = Rect(positionInRoot, size.toSize())
    private fun Page.text(label: String) = nodes().firstOrNull { n -> n.texts().any { it == label } && n.rect().width > 0f }
    private fun Page.textStarting(prefix: String) = nodes().firstOrNull { n -> n.texts().any { it.startsWith(prefix) } && n.rect().width > 0f }

    private fun Page.click(label: String) {
        val at = assertNotNull(text(label), "no $label").rect().center
        onEdt {
            driver.scene.sendPointerEvent(PointerEventType.Move, at)
            driver.scene.sendPointerEvent(PointerEventType.Press, at)
            driver.scene.sendPointerEvent(PointerEventType.Release, at)
            driver.frames(60)
        }
    }

    private val rows = listOf(
        "Keep the last", "Screen video", "Taps and keys", "Hide typed text", "Logcat", "Network requests", "Screenshot",
        "Screen layout", "Bug report", "Save a repro when an app crashes or stops responding",
    )

    @Test
    fun everyRowAtEveryWidth() {
        for (w in listOf(360, 520, 700, 1000)) page(w) {
            for (r in rows) {
                val n = assertNotNull(text(r), "$r at $w")
                assertTrue(n.rect().right <= w + 0.5f, "$r inside at $w: ${n.rect()}")
            }
            assertNotNull(text("2 min"), "the window choices at $w")
        }
    }

    @Test
    fun togglesAreUpdatesNotSnapshots() = page(1000) {
        click("Screen video")
        click("Logcat")
        // Replayed on settings that never saw the first toggle (as two clicks before a recomposition would), both land.
        val replay = updates.fold(ReproSettings()) { s, f -> f(s) }
        assertFalse(replay.video)
        assertFalse(replay.logcat)
    }

    @Test
    fun hideTypedTextFollowsSteps() = page(1000) {
        assertNotNull(text("Hide typed text"))
        click("Taps and keys")
        assertFalse(repro.steps)
        onEdt { driver.frames(120) }
        assertNull(text("Hide typed text"), "folds away with steps off")
    }

    @Test
    fun memoryLineUpdates() {
        page(1000) { assertNotNull(text("≈ 61 MB per phone")) }
        page(1000, ReproSettings(window = KeepWindow.M2), openWindows = 5) {
            assertNotNull(textStarting("≈ 610 MB with 5 windows open now"))
            assertNotNull(text("That's a lot of memory. Keep a shorter time or fewer windows."))
        }
    }

    @Test
    fun offDisablesTheSources() = page(1000, ReproSettings(window = KeepWindow.Off)) {
        assertNotNull(text("Nothing is kept. A repro has only what is read when it's saved."))
        click("Screen video")
        assertTrue(repro.video, "a source can't change while nothing is kept")
    }

    @Test
    fun searchFindsRepro() {
        val hit = searchSettings(settingsCategories, "crash").firstOrNull { it.category.id == SettingsCategoryId.Repro }
        assertTrue("repro-autosave" in assertNotNull(hit).entries.map { it.id })
        assertEquals(
            listOf("repro-window", "repro-video", "repro-steps", "repro-hide-typed", "repro-logcat", "repro-network",
                "repro-screenshot", "repro-layout", "repro-bugreport", "repro-autosave"),
            settingsCategories.single { it.id == SettingsCategoryId.Repro }.entries.map { it.id },
        )
    }
}
