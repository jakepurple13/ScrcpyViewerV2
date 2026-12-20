package com.programmersbox.scrcpyviewer.skins

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** The final review's fixes to the skin repository: the image budget, the colour cache, import limits and cleanup. */
class SkinFinalFixesTest {
    private val dir: Path = Files.createTempDirectory("skinfinal")
    private val scope = CoroutineScope(Job())

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    /** A PNG that is only a signature and an IHDR: enough for a header check, which never decodes. */
    private fun headerPng(w: Int, h: Int): ByteArray =
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 13, 0x49, 0x48, 0x44, 0x52) +
            ByteBuffer.allocate(8).putInt(w).putInt(h).array() + ByteArray(5)

    private fun image(folder: Path, name: String, w: Int, h: Int) {
        Files.createDirectories(folder.resolve("images"))
        Files.write(folder.resolve("images/$name"), headerPng(w, h))
    }

    private fun fillOf(slot: String, image: String) = """"$slot":{"fill":{"image":"images/$image"}}"""

    @Test
    fun skinOverPixelBudgetDropsTheExcessInSlotOrder() {
        val folder = dir.resolve("big")
        // Written panel first: the budget follows slot order (window, titleBar, rail, railItem, panel), not the file.
        val slots = listOf("panel" to "e.png", "railItem" to "d.png", "rail" to "c.png", "titleBar" to "b.png", "window" to "a.png")
        slots.forEach { (_, f) -> image(folder, f, 4096, 4096) }
        Files.writeString(folder.resolve("skin.json"), """{"format":2,"name":"Big","components":{${slots.joinToString(",") { fillOf(it.first, it.second) }}}}""")
        val r = SkinRepository(dir, scope) { setOf("Archivo") }.apply { rescan() }
        val e = r.entries.value.single { it.id == SkinId("big/") }
        assertEquals(
            listOf<SkinWarning>(SkinWarning.Note("Image images/e.png: skin images larger than 64 M pixels in all")),
            e.warnings,
        )
        assertEquals(4, r.lookup()("Big")!!.imageFills().size)
    }

    @Test
    fun rescanWithoutImageChangesDoesNotAverageAgain() {
        val folder = dir.resolve("oak")
        image(folder, "p.png", 8, 8)
        Files.writeString(folder.resolve("skin.json"), """{"format":2,"name":"Oak","components":{"panel":{"fill":{"image":"images/p.png"},"text":"#ffffff"}}}""")
        var calls = 0
        val r = SkinRepository(dir, scope, imageColor = { _, _ -> calls++; 0xFF000000L }) { setOf("Archivo") }
        r.rescan()
        val first = calls
        assertTrue(first > 0, "the averager ran for the first scan")
        r.rescan()
        r.rescan()
        assertEquals(first, calls, "unchanged images keep their cached average")
    }
}
