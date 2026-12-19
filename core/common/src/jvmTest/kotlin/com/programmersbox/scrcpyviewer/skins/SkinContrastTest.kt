package com.programmersbox.scrcpyviewer.skins

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

internal const val FogText =
    """{"format":1,"name":"Fog","extends":"Material","colors":{"onSurface":"#9aa4a3","onSurfaceVariant":"#aab3b2","primary":"#9fd6d6","onPrimary":"#ffffff","onSecondaryContainer":"#7fa3a2"},"shape":{"corner":6}}"""

class SkinContrastTest {
    private fun spec(file: SkinFile, dark: Boolean) =
        assertIs<SkinResolve.Ok>(SkinResolver.resolve(file, dark) { null }).spec

    @Test
    fun `ratio math`() {
        assertEquals(21.0, contrastRatio(0xFF000000, 0xFFFFFFFF), 0.01)
        assertEquals(1.0, contrastRatio(0xFF336699, 0xFF336699), 0.01)
    }

    @Test
    fun `samples pass, Fog fails all five`() {
        for (slug in SampleSlugs) {
            for (dark in listOf(false, true)) {
                assertEquals(emptyList(), contrastWarnings(spec(sample(slug), dark)), "$slug dark=$dark")
            }
        }
        val fog = contrastWarnings(spec(skin(FogText), false)).associate { it.check to it.ratio }
        assertEquals(ContrastCheck.entries.toSet(), fog.keys)
        assertEquals(2.44, fog[ContrastCheck.PaneText]!!, 0.01)
        assertEquals(1.61, fog[ContrastCheck.ButtonText]!!, 0.01)
        assertEquals(2.12, fog[ContrastCheck.SelectedRow]!!, 0.01)
        assertEquals(2.44, fog[ContrastCheck.FieldText]!!, 0.01)
        assertEquals(2.20, fog[ContrastCheck.TitleBar]!!, 0.01)
    }

    @Test
    fun `skips what it can't compute`() {
        val file = skin(
            """{"format":1,"name":"X","colors":{"primary":"#ffffff","onPrimary":"#fefefe"},
               "components":{"button":{"text":"${'$'}onPrimary/50"}}}""",
        )
        assertTrue(contrastWarnings(spec(file, false)).none { it.check == ContrastCheck.ButtonText })
    }
}
