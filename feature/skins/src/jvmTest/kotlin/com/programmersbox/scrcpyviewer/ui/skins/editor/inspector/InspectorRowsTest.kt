package com.programmersbox.scrcpyviewer.ui.skins.editor.inspector

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.AppTheme
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import androidx.compose.material3.Text
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class InspectorRowsTest {
    @Test
    fun disabledRowResetDoesNothing() = onEdt {
        var resets = 0
        val d = SceneDriver(ImageComposeScene(400, 200, Density(1f)) {
            ScrcpyViewerTheme(AppTheme(mode = ThemeMode.Light)) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    InspectorRow("Corner", set = true, onReset = { resets++ }, enabled = false) { Text("x") }
                }
            }
        })
        try {
            d.frames(20)
            val out = mutableListOf<SemanticsNode>()
            fun walk(n: SemanticsNode) {
                out += n
                n.children.forEach(::walk)
            }
            d.scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
            val reset = assertNotNull(out.lastOrNull { n ->
                SemanticsActions.OnClick in n.config &&
                    n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "Reset" } ||
                    (SemanticsActions.OnClick in n.config && n.children.any { c -> c.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "Reset" } })
            }, "no Reset")
            assertTrue(SemanticsProperties.Disabled in reset.config)
            assertEquals(0, resets)
        } finally {
            d.scene.close()
        }
    }
}
