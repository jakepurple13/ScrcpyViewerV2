package com.programmersbox.scrcpyviewer.skins

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SkinImageFillTest {
    private fun file(fill: String, format: Int = 2, slot: String = "panel"): String =
        """{"format":$format,"name":"X","components":{"$slot":{"fill":$fill}}}"""

    private fun ok(text: String) = assertIs<SkinParse.Ok>(SkinParser.parse(text))
    private fun failed(text: String) = assertIs<SkinParse.Failed>(SkinParser.parse(text))

    @Test
    fun parsesFullImageFill() {
        val fill = ok(
            file("""{"image":"images/oak.png","slice":[9,8,7,6],"repeat":"stretch","pixelated":true,"dark":"images/oak-dark.png"}"""),
        ).file.components[SkinSlot.Panel]!!.fill
        assertEquals(
            SkinFill.Image("images/oak.png", listOf(9, 8, 7, 6), SliceRepeat.Stretch, true, "images/oak-dark.png"),
            fill,
        )
    }

    @Test
    fun imageFillDefaults() {
        val fill = ok(file("""{"image":"images/a.png"}""")).file.components[SkinSlot.Panel]!!.fill as SkinFill.Image
        assertEquals(listOf(0, 0, 0, 0), fill.slice)
        assertEquals(SliceRepeat.Tile, fill.repeat)
        assertFalse(fill.pixelated)
        assertNull(fill.dark)
    }

    @Test
    fun imageInStateParses() {
        val text = """{"format":2,"name":"X","components":{"button":{"states":{"pressed":{"fill":{"image":"images/p.png"}}}}}}"""
        val pressed = ok(text).file.components[SkinSlot.Button]!!.states[SkinState.Pressed]!!
        assertEquals(SkinFill.Image("images/p.png"), pressed.fill)
    }

    @Test
    fun refusesPathsOutsideImages() {
        for (path in listOf("oak.png", "images/../x.png", "/abs/images/a.png", "images/a.gif", "images//a.png", "C:/images/a.png")) {
            val r = failed(file("""{"image":"$path"}"""))
            assertTrue("must be a .png or .jpg under images/" in r.message, "$path: ${r.message}")
        }
        assertTrue(SkinParser.isImagePath("images/sub/a.JPG"))
        assertTrue(SkinParser.isImagePath("images/a.PNG"))
        for (path in listOf("Images/a.png", "IMAGES/a.png", "images/Sub/../a.png")) assertFalse(SkinParser.isImagePath(path), path)
        assertFalse(SkinParser.isImagePath("images/./a.png"))
    }

    @Test
    fun negativeSliceRefused() {
        assertTrue("slice" in failed(file("""{"image":"images/a.png","slice":[-1,0,0,0]}""")).message)
    }

    @Test
    fun formatOneImageIsNote() {
        val r = ok(file("""{"image":"images/a.png"}""", format = 1))
        assertNull(r.file.components[SkinSlot.Panel]!!.fill)
        assertTrue(r.notes.any { "image fill isn't supported" in it }, r.notes.toString())
    }

    @Test
    fun format3Refused() {
        assertEquals(
            SkinParse.Failed("Made for a newer version of Scrcpy Vwr (format 3).", null),
            SkinParser.parse("""{"format":3,"name":"X"}"""),
        )
    }

    @Test
    fun writerRoundTripsImageAndPicksFormat() {
        val image = SkinFill.Image("images/oak.png", listOf(9, 8, 7, 6), SliceRepeat.Stretch, true, "images/oak-dark.png")
        val withImage = SkinFile(
            format = 2, name = "X",
            components = mapOf(SkinSlot.Panel to Recipe(fill = image), SkinSlot.Card to Recipe(fill = SkinFill.Image("images/c.png"))),
        )
        val text = SkinJson.encode(withImage)
        assertTrue("\"format\": 2" in text)
        val keys = listOf("image", "slice", "repeat", "pixelated", "dark").map { text.indexOf("\"$it\"") }
        assertEquals(keys.sorted(), keys)
        assertTrue(keys.all { it >= 0 })
        assertEquals(withImage, ok(text).file)
        val c = text.substringAfter("\"card\"")
        assertFalse("slice" in c || "repeat" in c || "pixelated" in c || "dark" in c, c)

        val plain = SkinFile(format = 2, name = "X", components = mapOf(SkinSlot.Panel to Recipe(fill = SkinFill.Solid(SkinColor.Hex(0xFF000000)))))
        assertTrue("\"format\": 1" in SkinJson.encode(plain))
    }

    @Test
    fun baseAndStampNeverWritten() {
        val f = SkinFile(
            name = "X",
            components = mapOf(SkinSlot.Panel to Recipe(fill = SkinFill.Image("images/a.png", base = "/tmp/skin", stamp = 5L))),
        )
        val text = SkinJson.encode(f)
        assertFalse("base" in text || "stamp" in text || "/tmp/skin" in text, text)
    }

    @Test
    fun helpersFindAndMapFillsIncludingStates() {
        val f = SkinFile(
            name = "X",
            components = mapOf(
                SkinSlot.Panel to Recipe(fill = SkinFill.Image("images/a.png")),
                SkinSlot.Button to Recipe(states = mapOf(SkinState.Pressed to Recipe(fill = SkinFill.Image("images/p.png")))),
            ),
        )
        assertTrue(f.usesImages())
        assertEquals(listOf("images/a.png", "images/p.png"), f.imageFills().map { it.path })
        val mapped = f.mapImageFills { if (it.path == "images/a.png") it.copy(base = "/b") else null }
        assertEquals("/b", (mapped.components[SkinSlot.Panel]!!.fill as SkinFill.Image).base)
        assertNull(mapped.components[SkinSlot.Button]!!.states[SkinState.Pressed]!!.fill)
        assertEquals(listOf("images/a.png"), mapped.imageFills().map { it.path })
    }
}
