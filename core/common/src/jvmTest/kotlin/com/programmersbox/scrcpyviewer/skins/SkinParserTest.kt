package com.programmersbox.scrcpyviewer.skins

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A sample skin's text, from the built-in resources. */
internal fun sampleText(slug: String): String =
    requireNotNull(SkinParserTest::class.java.getResource("/skins/builtin/$slug.json")) { slug }.readText()

internal val SampleSlugs = listOf("equalizer", "brutal", "candy", "mainframe")

class SkinParserTest {
    private fun ok(text: String): SkinParse.Ok = assertIs<SkinParse.Ok>(SkinParser.parse(text))
    private fun failed(text: String): SkinParse.Failed = assertIs<SkinParse.Failed>(SkinParser.parse(text))

    @Test
    fun `parses the four sample skins without notes`() {
        for (slug in SampleSlugs) {
            val r = ok(sampleText(slug))
            assertEquals(emptyList(), r.notes, slug)
        }
        val eq = ok(sampleText("equalizer")).file
        assertEquals(SkinBorder(BorderKind.BevelIn), eq.components[SkinSlot.Button]!!.states[SkinState.Pressed]!!.border)
        assertEquals(SkinOffset(1f, 1f), eq.components[SkinSlot.Button]!!.states[SkinState.Pressed]!!.offset)
        assertEquals("Equalizer", eq.name)
    }

    @Test
    fun `color grammar`() {
        assertEquals(SkinColor.Hex(0xFF5DFF86), SkinParser.parseColor("#5dff86"))
        assertEquals(SkinColor.Hex(0x805DFF86), SkinParser.parseColor("#5dff8680"))
        assertEquals(SkinColor.Token("primary", 12), SkinParser.parseColor("\$primary/12"))
        assertEquals(SkinColor.Token("primary"), SkinParser.parseColor("\$primary"))
        assertEquals(SkinColor.Transparent, SkinParser.parseColor("transparent"))
        assertNull(SkinParser.parseColor("\$primary/101"))
        assertNull(SkinParser.parseColor("#12"))
        assertNull(SkinParser.parseColor("red"))
    }

    private fun buttonFill(fill: String): SkinParse.Ok =
        ok("""{"format":1,"name":"X","components":{"button":{"fill":$fill}}}""")

    @Test
    fun fills() {
        assertEquals(
            SkinFill.Gradient(listOf(SkinColor.Hex(0xFF000000), SkinColor.Token("surface")), 90f),
            buttonFill("""{"gradient":["#000000","${'$'}surface"],"angle":90}""").file.components[SkinSlot.Button]!!.fill,
        )
        assertEquals(
            SkinFill.Pattern(PatternKind.Dither, SkinColor.Token("outline"), null, 1f),
            buttonFill("""{"pattern":"dither","color":"${'$'}outline","size":1}""").file.components[SkinSlot.Button]!!.fill,
        )
        val image = buttonFill("""{"image":"x.png"}""")
        assertNull(image.file.components[SkinSlot.Button]!!.fill)
        assertTrue(image.notes.any { "image" in it }, image.notes.toString())
    }

    @Test
    fun `missing name or format fails`() {
        assertTrue("format" in failed("{}").message)
        assertTrue("name" in failed("""{"format":1}""").message)
    }

    @Test
    fun `newer format is refused`() {
        assertEquals(
            SkinParse.Failed("Made for a newer version of Scrcpy Vwr (format 3).", null),
            SkinParser.parse("""{"format":3,"name":"X"}"""),
        )
    }

    @Test
    fun `palette colors must be plain`() {
        assertTrue("colors.primary" in failed("""{"format":1,"name":"X","colors":{"primary":"${'$'}surface"}}""").message)
    }

    @Test
    fun `bad JSON reports the line`() {
        val text = "{\n  \"format\": 1,\n  \"name\": \"X\" \"author\": \"Y\",\n  \"extends\": \"Material\"\n}"
        assertEquals(3, failed(text).line)
        assertEquals(3, failed("\uFEFF" + text.replace("\n", "\r\n")).line)
    }

    @Test
    fun `truncated JSON reports the last line`() {
        val f = failed("{\n  \"format\": 1,\n  \"name\": ")
        assertEquals(3, f.line, f.message)
    }

    @Test
    fun `text that isn't an object fails on line 1`() {
        assertEquals(1, failed("hello").line)
        assertEquals(1, failed("[1, 2]").line)
    }

    @Test
    fun `value errors report the line of their key`() {
        val text = "{\n  \"format\": 1,\n  \"name\": \"X\",\n  \"colors\": {\n    \"surface\": \"#ffffff\",\n" +
            "    \"primary\": \"red\"\n  },\n  \"components\": {\n    \"card\": { \"text\": \"#ffffff\" },\n" +
            "    \"button\": {\n      \"text\": \"nope\"\n    }\n  }\n}"
        val f = failed(text)
        assertEquals(6, f.line, f.message)
        val g = failed(text.replace("\"red\"", "\"#ff0000\""))
        assertEquals(11, g.line, g.message)
        assertTrue("components.button.text" in g.message)
    }

    @Test
    fun `BOM and CRLF files parse`() {
        assertEquals("X", ok("\uFEFF{\r\n\"format\": 1,\r\n\"name\": \"X\"\r\n}").file.name)
    }

    @Test
    fun `unknown keys, slots and unsupported states are notes`() {
        val r = ok(
            """{"format":1,"name":"X","wobble":1,
               "components":{"spaceship":{},"window":{"states":{"hover":{}}}}}""",
        )
        assertEquals(3, r.notes.size, r.notes.toString())
        assertTrue(r.notes.any { "wobble" in it })
        assertTrue(r.notes.any { "components.spaceship" in it })
        assertTrue(r.notes.any { "components.window.states.hover" in it })
    }

    @Test
    fun clamps() {
        val r = ok(
            """{"format":1,"name":"X","type":{"scale":2},
               "components":{"button":{"brightness":0.1,"corner":-3}}}""",
        ).file
        assertEquals(1.15f, r.type.scale)
        assertEquals(0.6f, r.components[SkinSlot.Button]!!.brightness)
        assertEquals(0f, r.components[SkinSlot.Button]!!.corner)
    }

    @Test
    fun `too large`() {
        assertEquals(
            SkinParse.Failed("The file is larger than 1 MB.", null),
            SkinParser.parse("a".repeat(SkinParser.MAX_BYTES + 1)),
        )
    }
}
