package com.programmersbox.scrcpyviewer.skins.editor

import com.programmersbox.scrcpyviewer.skins.MaterialBase
import com.programmersbox.scrcpyviewer.skins.Recipe
import com.programmersbox.scrcpyviewer.skins.SkinColor
import com.programmersbox.scrcpyviewer.skins.SkinFile
import com.programmersbox.scrcpyviewer.skins.SkinFill
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SkinEditsTest {
    private val base = SkinFile(name = "S")

    @Test
    fun withRecipeSetsStateVariant() {
        val f = base.withRecipe(SkinSlot.Button, SkinState.Hover, Recipe(corner = 8f))
        assertEquals(8f, f.components[SkinSlot.Button]!!.states[SkinState.Hover]!!.corner)
        assertEquals(8f, f.recipeAt(SkinSlot.Button, SkinState.Hover).corner)
        assertEquals(Recipe(states = f.components[SkinSlot.Button]!!.states), f.recipeAt(SkinSlot.Button, null))
    }

    @Test
    fun resetLastFieldRemovesEmptyState() {
        val f = base
            .withRecipe(SkinSlot.Button, null, Recipe(corner = 4f))
            .withRecipe(SkinSlot.Button, SkinState.Hover, Recipe(corner = 8f))
            .resetField(SkinSlot.Button, SkinState.Hover, RecipeField.Corner)
        assertTrue(f.components[SkinSlot.Button]!!.states.isEmpty())
        assertEquals(4f, f.components[SkinSlot.Button]!!.corner)
    }

    @Test
    fun resetLastFieldRemovesEmptySlot() {
        val f = base.withRecipe(SkinSlot.Card, null, Recipe(corner = 4f)).resetField(SkinSlot.Card, null, RecipeField.Corner)
        assertTrue(SkinSlot.Card !in f.components)
    }

    @Test
    fun withColorDarkCreatesDarkBlock() {
        val c = SkinColor.Hex(0xFF112233)
        val f = base.withColor("primary", c, dark = true)
        assertEquals(mapOf("primary" to c), f.darkColors)
        assertTrue(f.colors.isEmpty())
    }

    @Test
    fun withColorNullRemoves() {
        val c = SkinColor.Hex(0xFF112233)
        val f = base.withColor("primary", c, dark = false).withColor("primary", null, dark = false)
        assertTrue(f.colors.isEmpty())
    }

    @Test
    fun withDarkColorsAddedCopiesColors() {
        val c = SkinColor.Hex(0xFF112233)
        val f = base.withColor("primary", c, dark = false).withDarkColorsAdded()
        assertEquals(f.colors, f.darkColors)
    }

    @Test
    fun paletteFromHueHasEveryMaterialRole() {
        val p = paletteFromHue(200f, dark = false)
        assertEquals(MaterialBase.light.keys, p.keys)
        assertTrue(p.values.all { it is SkinColor.Hex })
        // Roles the color scheme doesn't have keep Material's own value.
        assertEquals(SkinColor.Hex(MaterialBase.light.getValue("bevelHi")), p["bevelHi"])
        assertEquals(SkinColor.Hex(MaterialBase.light.getValue("ok")), p["ok"])
    }

    @Test
    fun inheritedRecipeComesFromParent() {
        val parent = SkinFile(
            name = "Parent",
            components = mapOf(SkinSlot.Button to Recipe(fill = SkinFill.Solid(SkinColor.Hex(0xFF112233)))),
        )
        val child = SkinFile(
            name = "Child", extends = "Parent",
            components = mapOf(SkinSlot.Button to Recipe(fill = SkinFill.Solid(SkinColor.Hex(0xFFFF0000)))),
        )
        val r = inheritedRecipe(child, SkinSlot.Button, null, false) { if (it == "Parent") parent else null }
        assertEquals(SkinFill.Solid(SkinColor.Hex(0xFF112233)), r?.fill)
    }

    @Test
    fun inheritedRecipeNullWhenUnresolved() {
        assertNull(inheritedRecipe(SkinFile(name = "C", extends = "Nope"), SkinSlot.Button, null, false) { null })
    }

    @Test
    fun inheritedForStateUsesOwnBase() {
        val red = SkinFill.Solid(SkinColor.Hex(0xFFFF0000))
        val f = SkinFile(
            name = "C",
            components = mapOf(
                SkinSlot.Button to Recipe(fill = red, states = mapOf(SkinState.Hover to Recipe(corner = 8f))),
            ),
        )
        val r = inheritedRecipe(f, SkinSlot.Button, SkinState.Hover, false) { null }
        assertEquals(red, r?.fill)
        assertNull(r?.corner)
    }

    @Test
    fun inheritedThroughTwoParents() {
        val blue = SkinFill.Solid(SkinColor.Hex(0xFF0000FF))
        val green = SkinFill.Solid(SkinColor.Hex(0xFF00FF00))
        val grand = SkinFile(name = "Grand", components = mapOf(SkinSlot.Button to Recipe(fill = blue, corner = 3f)))
        val parent = SkinFile(name = "Parent", extends = "Grand", components = mapOf(SkinSlot.Button to Recipe(fill = green)))
        val child = SkinFile(name = "Child", extends = "Parent", components = mapOf(SkinSlot.Button to Recipe(corner = 9f)))
        val lookup = { n: String -> mapOf("Grand" to grand, "Parent" to parent)[n] }
        val r = inheritedRecipe(child, SkinSlot.Button, null, false, lookup)
        assertEquals(green, r?.fill)
        assertEquals(3f, r?.corner)
    }

    @Test
    fun paletteFromHueDarkKeepsDarkTones() {
        val dark = paletteFromHue(200f, true)
        for (role in listOf("bevelHi", "bevelLight", "bevelShadow", "bevelDark", "softLight", "softDark", "ok")) {
            assertEquals(SkinColor.Hex(MaterialBase.dark.getValue(role)), dark[role], role)
        }
        assertEquals(SkinColor.Hex(MaterialBase.light.getValue("bevelHi")), paletteFromHue(200f, false)["bevelHi"])
    }

    @Test
    fun withImageOnAStateWritesTheStateFill() {
        val image = SkinFill.Image("images/a.png")
        val f = SkinFile(name = "C", components = mapOf(SkinSlot.Button to Recipe(corner = 4f)))
            .withImage(SkinSlot.Button, SkinState.Hover, image)
        assertEquals(image, f.imageAt(SkinSlot.Button, SkinState.Hover))
        assertNull(f.imageAt(SkinSlot.Button, null))
        assertEquals(4f, f.recipeAt(SkinSlot.Button, null).corner)
    }

    @Test
    fun withImageNullRemovesOnlyTheFill() {
        val f = SkinFile(
            name = "C",
            components = mapOf(SkinSlot.Button to Recipe(fill = SkinFill.Image("images/a.png"), corner = 4f)),
        ).withImage(SkinSlot.Button, null, null)
        assertNull(f.recipeAt(SkinSlot.Button, null).fill)
        assertEquals(4f, f.recipeAt(SkinSlot.Button, null).corner)
    }
}
