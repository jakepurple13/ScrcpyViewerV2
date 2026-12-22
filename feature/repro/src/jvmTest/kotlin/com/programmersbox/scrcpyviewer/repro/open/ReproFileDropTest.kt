package com.programmersbox.scrcpyviewer.repro.open

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReproFileDropTest {
    @Test
    fun takesOnlyRepros() {
        val opened = mutableListOf<Path>()
        val drop = ReproFileDrop { opened.add(it) }
        assertTrue(drop.track(listOf(Path.of("a.vwrrepro")), null))
        assertTrue(drop.hovering)
        assertFalse(drop.track(listOf(Path.of("a.txt")), null))
        assertFalse(drop.hovering)
        drop.track(listOf(Path.of("a.vwrrepro")), null)
        drop.clear()
        assertFalse(drop.hovering)
        assertTrue(drop.drop(listOf(Path.of("a.vwrrepro"), Path.of("b.VWRREPRO"), Path.of("c.zip")), null))
        assertEquals(listOf(Path.of("a.vwrrepro"), Path.of("b.VWRREPRO")), opened)
        assertFalse(drop.hovering)
        assertFalse(drop.drop(listOf(Path.of("c.zip")), null))
    }
}
