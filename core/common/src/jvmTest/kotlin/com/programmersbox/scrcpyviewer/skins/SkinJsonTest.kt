package com.programmersbox.scrcpyviewer.skins

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class SkinJsonTest {
    @Test
    fun `round trip`() {
        for (slug in SampleSlugs) {
            val f = assertIs<SkinParse.Ok>(SkinParser.parse(sampleText(slug))).file
            val again = assertIs<SkinParse.Ok>(SkinParser.parse(SkinJson.encode(f)))
            assertEquals(f, again.file, slug)
            assertEquals(emptyList(), again.notes, slug)
        }
    }

    @Test
    fun `canonical order and indent`() {
        assertEquals(
            "{\n  \"format\": 1,\n  \"name\": \"X\",\n  \"extends\": \"Material\",\n  \"shape\": {\n    \"corner\": 6\n  }\n}\n",
            SkinJson.encode(SkinFile(name = "X", extends = "Material", corner = 6f)),
        )
    }

    @Test
    fun `colors are lower-case hex, alpha only when not opaque`() {
        assertEquals("#5dff86", SkinJson.formatColor(SkinColor.Hex(0xFF5DFF86)))
        assertEquals("#5dff8680", SkinJson.formatColor(SkinColor.Hex(0x805DFF86)))
        assertEquals("\$primary/12", SkinJson.formatColor(SkinColor.Token("primary", 12)))
        assertEquals("transparent", SkinJson.formatColor(SkinColor.Transparent))
    }
}
