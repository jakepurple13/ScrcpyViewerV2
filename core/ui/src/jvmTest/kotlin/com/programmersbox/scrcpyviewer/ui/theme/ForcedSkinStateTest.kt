package com.programmersbox.scrcpyviewer.ui.theme

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.theme.skin.customTheme
import com.programmersbox.scrcpyviewer.ui.theme.skin.looksOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ForcedSkinStateTest {
    private val magenta = Color(0xFFFF00FF)
    private val skin = looksOf(
        """{"format":1,"name":"F","components":{"button":{"fill":"#0000ff","states":{"hover":{"fill":"#ff00ff"}}},""" +
            """"outlinedButton":{"fill":"#0000ff"},"switchTrack":{"fill":"#0000ff"}}}""",
    )

    private fun shot(forced: Pair<SkinSlot, SkinState>?, provide: Boolean = true, content: @Composable () -> Unit): PixelMap {
        val d = SceneDriver(
            ImageComposeScene(300, 100, Density(1f)) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    ScrcpyViewerTheme(customTheme(skin)) {
                        if (provide) CompositionLocalProvider(LocalForcedSkinState provides forced) { content() } else content()
                    }
                }
            },
        )
        return try {
            d.frames(10)
            d.snapshot()
        } finally {
            d.scene.close()
        }
    }

    private fun PixelMap.magenta(): Int {
        var n = 0
        for (y in 0 until height) for (x in 0 until width) if (this[x, y] == magenta) n++
        return n
    }

    private val buttons: @Composable () -> Unit = {
        Row {
            Button({}) { Text("A") }
            OutlinedButton({}) { Text("B") }
        }
    }

    @Test
    fun forcedStateAppliesToMatchingSlotOnly() {
        val forced = shot(SkinSlot.Button to SkinState.Hover) { Row { Button({}) { Text("A") } } }
        assertTrue(forced.magenta() > 100, "no hover fill on the forced button")
        val other = shot(SkinSlot.Button to SkinState.Hover) { Row { OutlinedButton({}) { Text("B") } } }
        assertEquals(0, other.magenta())
    }

    @Test
    fun forcedStateOnlyInsideProvider() {
        val outside = shot(null, provide = false) { Row { Button({}) { Text("A") } } }
        assertEquals(0, outside.magenta())
    }

    @Test
    fun nullForcedStateChangesNothing() {
        val with = shot(null, provide = true, content = buttons)
        val without = shot(null, provide = false, content = buttons)
        for (y in 0 until with.height) for (x in 0 until with.width) assertEquals(without[x, y], with[x, y], "pixel $x,$y")
    }

    @Test
    fun forcedDisabledReplacesSet() {
        val set = forcedStates(SkinSlot.Button, setOf(SkinState.Hover, SkinState.Focus), SkinSlot.Button to SkinState.Disabled)
        assertEquals(setOf(SkinState.Disabled), set)
        val forcedButton = shot(SkinSlot.Button to SkinState.Disabled) { Row { Button({}) { Text("A") } } }
        val realButton = shot(null) { Row { Button({}, enabled = false) { Text("A") } } }
        for (y in 0 until realButton.height) for (x in 0 until realButton.width) assertEquals(realButton[x, y], forcedButton[x, y], "pixel $x,$y")
    }

    @Test
    fun forcedDisabledSwitchDims() {
        val forced = shot(SkinSlot.SwitchTrack to SkinState.Disabled) { Row { Switch(true, {}) } }
        val real = shot(null) { Row { Switch(true, {}, enabled = false) } }
        val normal = shot(null) { Row { Switch(true, {}) } }
        // The track's pixels (the thumb sits to the right when checked): dimmed exactly as a real disabled switch.
        assertEquals(real[8, 16], forced[8, 16])
        assertNotEquals(normal[8, 16], forced[8, 16], "a forced disabled switch should dim")
    }
}
