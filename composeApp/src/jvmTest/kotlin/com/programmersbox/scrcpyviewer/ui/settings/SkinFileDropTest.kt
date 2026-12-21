package com.programmersbox.scrcpyviewer.ui.settings

import androidx.compose.ui.geometry.Offset
import com.programmersbox.scrcpyviewer.ui.bugreport.OtherFilesDrop
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Which dropped files the Settings screen takes as a skin. */
class SkinFileDropTest {
    private val json = Paths.get("/tmp/Vaporwave.JSON").toAbsolutePath()
    private val dropped = mutableListOf<Path>()
    private var active = true
    private val drop = SkinFileDrop(active = { active }) { dropped.add(it) }

    @Test
    fun takesOneJsonOnSettings() {
        assertTrue(drop.track(listOf(json), null))
        assertTrue(drop.drop(listOf(json), null))
        assertEquals(listOf(json), dropped)
    }

    @Test
    fun ignoresWhenNotOnSettings() {
        active = false
        assertFalse(drop.track(listOf(json), null))
        assertFalse(drop.drop(listOf(json), null))
        assertTrue(dropped.isEmpty())
    }

    @Test
    fun ignoresTwoFiles() {
        val two = listOf(json, Paths.get("/tmp/b.json").toAbsolutePath())
        assertFalse(drop.track(two, null))
        assertFalse(drop.drop(two, null))
        assertTrue(dropped.isEmpty())
    }

    @Test
    fun ignoresNonJson() {
        val txt = listOf(Paths.get("/tmp/a.txt").toAbsolutePath())
        assertFalse(drop.track(txt, null))
        assertFalse(drop.drop(txt, null))
        assertTrue(dropped.isEmpty())
    }

    @Test
    fun takesWinampFiles() {
        listOf("a.wsz", "b.ZIP").forEach {
            val file = listOf(Paths.get("/tmp/$it").toAbsolutePath())
            assertTrue(drop.track(file, null), it)
            assertTrue(drop.drop(file, null), it)
        }
        assertEquals(2, dropped.size)
    }

    private class Fake(val takes: Boolean) : OtherFilesDrop {
        var tracked = 0
        var cleared = 0
        var dropped = 0
        override fun track(paths: List<Path>, position: Offset?): Boolean = takes.also { tracked++ }
        override fun clear() { cleared++ }
        override fun drop(paths: List<Path>, position: Offset?): Boolean = takes.also { dropped++ }
    }

    @Test
    fun firstTakingFallsThroughToSecond() {
        val a = Fake(false)
        val b = Fake(true)
        val both = firstTaking(a, b)
        assertTrue(both.track(listOf(json), null))
        assertTrue(both.drop(listOf(json), null))
        assertEquals(1, b.tracked)
        assertEquals(1, b.dropped)
    }

    @Test
    fun firstTakingStopsAtTheFirstThatTakes() {
        val a = Fake(true)
        val b = Fake(true)
        firstTaking(a, b).drop(listOf(json), null)
        assertEquals(1, a.dropped)
        assertEquals(0, b.dropped)
    }

    @Test
    fun firstTakingClearsAll() {
        val a = Fake(true)
        val b = Fake(false)
        firstTaking(a, b).clear()
        assertEquals(1, a.cleared)
        assertEquals(1, b.cleared)
    }
}
