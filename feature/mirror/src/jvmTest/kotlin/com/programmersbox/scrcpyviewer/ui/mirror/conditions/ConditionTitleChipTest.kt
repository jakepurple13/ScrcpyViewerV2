package com.programmersbox.scrcpyviewer.ui.mirror.conditions

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.mirror.ConditionChipState
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorUiState
import com.programmersbox.scrcpyviewer.scrcpy.SessionStatus
import com.programmersbox.scrcpyviewer.ui.mirror.TopStrip
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.settings.node
import com.programmersbox.scrcpyviewer.ui.settings.nodes
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.window.AppTitleBarScope
import com.programmersbox.scrcpyviewer.ui.window.WindowChrome
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The network condition's chip in the mirror window's title bar: amber, red for Offline, gone at Normal. */
@OptIn(ExperimentalComposeUiApi::class)
class ConditionTitleChipTest {
    private val scenes = ArrayList<ImageComposeScene>()

    @AfterTest
    fun tearDown() = scenes.forEach { it.close() }

    private object Bar : AppTitleBarScope {
        override val chrome get() = WindowChrome.Custom
        override fun Modifier.interactive(key: String): Modifier = this
    }

    private val ui = MirrorUiState(
        model = "Pixel 8 Pro", details = "Android 15 · USB", status = SessionStatus.Running, frameSize = IntSize(1344, 2992),
        fps = 59.8, fittedScale = 0.37f, command = "scrcpy -s 39121FDJH004AB",
    )

    private fun scene(width: Int, chip: ConditionChipState?): Pair<SceneDriver, (ConditionChipState?) -> Unit> {
        var current by mutableStateOf(chip)
        val s = ImageComposeScene(width, 200, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) { Box(Modifier.fillMaxSize()) { Bar.TopStrip(ui, condition = current) {} } }
        }
        scenes += s
        val d = SceneDriver(s)
        d.frames(40)
        return d to { c -> current = c }
    }

    private fun SceneDriver.described(text: String) =
        nodes().any { n -> n.config.getOrNull(SemanticsProperties.ContentDescription)?.any { text in it } == true && n.boundsInRoot.width >= 1f }

    @Test
    fun showsTheConditionAndHidesAtNormal() = onEdt {
        val (d, set) = scene(1000, ConditionChipState("Slow 3G", offline = false, reduceMotion = true))
        assertNotNull(d.node("Slow 3G"))
        set(ConditionChipState("Offline", offline = true, reduceMotion = true))
        d.frames(40)
        assertNotNull(d.node("Offline"))
        set(null)
        d.frames(40)
        assertNull(d.node("Offline")?.takeIf { it.boundsInRoot.width >= 1f })
    }

    @Test
    fun narrowShowsOnlyTheIcon() = onEdt {
        val (d, _) = scene(344, ConditionChipState("Slow 3G", offline = false, reduceMotion = true))
        assertTrue(d.described("Network conditions: Slow 3G"), "the icon names the condition")
        assertNull(d.node("Slow 3G")?.takeIf { it.boundsInRoot.width >= 1f })
    }
}
