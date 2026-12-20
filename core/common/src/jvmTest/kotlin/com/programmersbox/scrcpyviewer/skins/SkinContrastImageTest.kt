package com.programmersbox.scrcpyviewer.skins

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import java.awt.image.BufferedImage
import java.nio.file.Files
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SkinContrastImageTest {
    private val dir = Files.createTempDirectory("skincontrast")
    private val scope = CoroutineScope(Job())

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    private val white = 0xFFFFFFFFL
    private val black = 0xFF000000L

    private fun spec(text: String, dark: Boolean = false) =
        assertIs<SkinResolve.Ok>(SkinResolver.resolve(skin(text), dark) { null }).spec

    private fun panelSkin(textColor: String, extra: String = "") =
        """{"format":2,"name":"Img","components":{"panel":{"fill":{"image":"images/p.png","slice":[5,5,5,5]$extra},"text":"$textColor"}}}"""

    private fun paneText(spec: ResolvedSkinSpec, imageColor: (SkinFill.Image) -> Long?) =
        contrastWarnings(spec, imageColor).filter { it.check == ContrastCheck.PaneText }

    @Test
    fun imagePaneUsesMiddleAverage() {
        assertEquals(emptyList(), paneText(spec(panelSkin("#000000"))) { white })
        assertEquals(1, paneText(spec(panelSkin("#ffffff"))) { white }.size)
    }

    @Test
    fun darkSpecUsesDarkImage() {
        val json = """{"format":2,"name":"D","colors":{"onSurface":"#000000"},"dark":{"colors":{"onSurface":"#ffffff"}},
            "components":{"panel":{"fill":{"image":"images/l.png","dark":"images/d.png"}}}}"""
        // The averager is handed the dark image (path swapped in) when the spec is dark.
        val averager = { f: SkinFill.Image -> if (f.path == "images/d.png") black else white }
        for (dark in listOf(false, true)) {
            val s = spec(json, dark)
            assertEquals(dark, s.dark)
            assertEquals(emptyList(), paneText(s, averager), "dark=$dark")
        }
    }

    @Test
    fun unreadableImageSkipsCheck() {
        assertEquals(emptyList(), paneText(spec(panelSkin("#ffffff"))) { null })
    }

    @Test
    fun repositoryChecksFolderSkinImage() {
        fun repo(color: Long?) = SkinRepository(dir, scope, imageColor = { _, _ -> color }) { setOf("Archivo") }
        fun write(text: String) {
            val folder = dir.resolve("oak")
            Files.createDirectories(folder.resolve("images"))
            Files.writeString(folder.resolve("skin.json"), text)
            ImageIO.write(BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB), "png", folder.resolve("images/p.png").toFile())
        }
        fun panelWarnings(r: SkinRepository) = r.entries.value.single { it.id.value == "oak/" }.warnings
            .filterIsInstance<SkinWarning.Contrast>().filter { it.warning.check == ContrastCheck.PaneText }
        write(panelSkin("#000000"))
        assertEquals(0, panelWarnings(repo(white).apply { rescan() }).size)
        write(panelSkin("#ffffff"))
        assertTrue(panelWarnings(repo(white).apply { rescan() }).isNotEmpty())
    }

    @Test
    fun sameImageDifferentSlicesAreAveragedSeparately() {
        // A slice that leaves a middle sees the white middle; slice [0,0,0,0] sees the whole image, mostly black.
        val averager = { _: java.nio.file.Path, slice: List<Int> -> if (slice == listOf(5, 5, 5, 5)) white else black }
        val folder = dir.resolve("two")
        Files.createDirectories(folder.resolve("images"))
        Files.writeString(
            folder.resolve("skin.json"),
            """{"format":2,"name":"Two","colors":{"onSurface":"#000000","primary":"#ffffff","onPrimary":"#ffffff"},"components":{
                "panel":{"fill":{"image":"images/p.png","slice":[5,5,5,5]}},
                "button":{"fill":{"image":"images/p.png","slice":[0,0,0,0]},"text":"#000000"}}}""",
        )
        ImageIO.write(BufferedImage(20, 20, BufferedImage.TYPE_INT_ARGB), "png", folder.resolve("images/p.png").toFile())
        val r = SkinRepository(dir, scope, imageColor = averager) { setOf("Archivo") }.apply { rescan() }
        val checks = r.entries.value.single { it.id.value == "two/" }.warnings
            .filterIsInstance<SkinWarning.Contrast>().map { it.warning.check }
        // Pane (white middle) with black text passes; button (black whole image) with black text fails.
        assertTrue(ContrastCheck.PaneText !in checks, "$checks")
        assertTrue(ContrastCheck.ButtonText in checks, "$checks")
    }
}
