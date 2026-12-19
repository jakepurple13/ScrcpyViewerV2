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
    fun `forStates layers selected under hover under pressed`() {
        val a = SkinFill.Solid(SkinColor.Hex(0xFFAAAAAA))
        val b = SkinFill.Solid(SkinColor.Hex(0xFFBBBBBB))
        val r = Recipe(
            corner = 2f,
            states = mapOf(
                SkinState.Selected to Recipe(fill = a),
                SkinState.Hover to Recipe(fill = b),
                SkinState.Pressed to Recipe(offset = SkinOffset(1f, 1f)),
                SkinState.Disabled to Recipe(brightness = 0.8f),
            ),
        )
        assertEquals(
            Recipe(fill = b, corner = 2f, offset = SkinOffset(1f, 1f)),
            r.forStates(setOf(SkinState.Selected, SkinState.Hover, SkinState.Pressed)),
        )
        assertEquals(Recipe(fill = a, corner = 2f), r.forStates(setOf(SkinState.Selected)))
        assertEquals(r.forState(SkinState.Disabled), r.forStates(setOf(SkinState.Disabled, SkinState.Pressed)))
        assertEquals(Recipe(corner = 2f), r.forStates(emptySet()))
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
