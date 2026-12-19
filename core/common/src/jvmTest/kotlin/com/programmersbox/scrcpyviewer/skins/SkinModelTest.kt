package com.programmersbox.scrcpyviewer.skins

import kotlin.test.Test
import kotlin.test.assertEquals

class SkinModelTest {
    @Test
    fun `overlay keeps the bottom where the top is null and merges states`() {
        val bottom = Recipe(
            text = SkinColor.Token("onSurface"), corner = 4f,
            states = mapOf(SkinState.Hover to Recipe(brightness = 1.1f)),
        )
        val top = Recipe(corner = 0f, states = mapOf(SkinState.Hover to Recipe(text = SkinColor.Token("primary"))))
        val r = bottom.overlay(top)
        assertEquals(SkinColor.Token("onSurface"), r.text)
        assertEquals(0f, r.corner)
        assertEquals(Recipe(text = SkinColor.Token("primary"), brightness = 1.1f), r.states[SkinState.Hover])
    }

    @Test
    fun `forState lays the state over normal and drops states`() {
        val r = Recipe(corner = 4f, states = mapOf(SkinState.Pressed to Recipe(offset = SkinOffset(1f, 1f))))
        assertEquals(Recipe(corner = 4f, offset = SkinOffset(1f, 1f)), r.forState(SkinState.Pressed))
        assertEquals(Recipe(corner = 4f), r.forState(SkinState.Hover))
        assertEquals(Recipe(corner = 4f), r.forState(null))
    }

    @Test
    fun `slots match the spec`() {
        assertEquals(29, SkinSlot.entries.size)
        assertEquals(emptySet(), SkinSlot.Window.states)
        assertEquals(
            setOf(SkinState.Hover, SkinState.Checked, SkinState.Focus, SkinState.Disabled),
            SkinSlot.SwitchThumb.states,
        )
        assertEquals("outlinedButton", SkinSlot.OutlinedButton.json)
    }
}
