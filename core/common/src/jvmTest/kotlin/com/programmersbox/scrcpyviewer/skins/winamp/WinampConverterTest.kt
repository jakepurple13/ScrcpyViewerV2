package com.programmersbox.scrcpyviewer.skins.winamp

import com.programmersbox.scrcpyviewer.skins.SkinFill
import com.programmersbox.scrcpyviewer.skins.SkinImageFiles
import com.programmersbox.scrcpyviewer.skins.SkinParse
import com.programmersbox.scrcpyviewer.skins.SkinParser
import com.programmersbox.scrcpyviewer.skins.SkinColor
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.skins.SliceRepeat
import com.programmersbox.scrcpyviewer.skins.imageFills
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

class WinampConverterTest {
    private fun files(
        known: Map<String, ByteArray>,
        player: Set<String> = emptySet(),
        fonts: Set<String> = emptySet(),
        other: Set<String> = emptySet(),
    ) = WinampFiles(known, player, fonts, other)

    private fun dir(): Path = Files.createTempDirectory("winamp-conv")

    private fun full(genexColors: Map<String, Int> = emptyMap()) = linkedMapOf(
        "main.bmp" to TestWinampSkin.main(),
        "gen.bmp" to TestWinampSkin.gen(),
        "genex.bmp" to TestWinampSkin.genex(genexColors),
        "pledit.bmp" to TestWinampSkin.pledit(),
        "pledit.txt" to TestWinampSkin.pleditTxt().toByteArray(),
    )

    private fun png(path: Path): java.awt.image.BufferedImage = ImageIO.read(path.toFile())

    private fun WinampConversion.row(title: String) = rows.firstOrNull { it.title == title }

    @Test
    fun framesFromGen() {
        val out = dir()
        val gen = TestWinampSkin.gen(mapOf("TOP_LEFT" to 0xAA0000))
        val r = WinampConverter.convert(files(full() + ("gen.bmp" to gen)), "S", emptySet(), out).getOrThrow()
        val title = png(out.resolve("images/title.png"))
        assertEquals(150, title.width)
        assertEquals(40, title.height)
        for (y in 0 until 40) for (x in 0 until 50) assertEquals(0xAA0000, title.getRGB(x, y) and 0xFFFFFF)
        val t = r.file.components.getValue(SkinSlot.TitleBar).fill as SkinFill.Image
        assertEquals(listOf(0, 50, 0, 50), t.slice)
        assertTrue(t.pixelated)
        for (slot in listOf(SkinSlot.Window, SkinSlot.Panel, SkinSlot.Dialog, SkinSlot.Menu)) {
            val f = r.file.components.getValue(slot).fill as SkinFill.Image
            assertEquals("images/frame.png", f.path)
            assertEquals(listOf(8, 8, 8, 8), f.slice)
        }
        assertEquals("From gen.bmp, sliced at Winamp's own edges", r.row("Title bar and window frames")!!.detail)
    }

    private fun rgb(img: java.awt.image.BufferedImage, x: Int, y: Int) = img.getRGB(x, y) and 0xFFFFFF

    @Test
    fun framePixelsFromGen() {
        val out = dir()
        val gen = TestWinampSkin.gen(
            mapOf("TOP_FILL" to 0x00AA00, "TOP_RIGHT" to 0x0000AA, "BOTTOM_LEFT" to 0xAA0000, "BOTTOM_RIGHT" to 0xAAAA00, "BOTTOM_FILL" to 0x00AAAA, "SIDE_LEFT" to 0xAA00AA, "SIDE_RIGHT" to 0x55AA55),
        )
        WinampConverter.convert(
            files(full() + ("gen.bmp" to gen) + ("pledit.txt" to TestWinampSkin.pleditTxt(normalBg = "123456").toByteArray())),
            "S", emptySet(), out,
        ).getOrThrow()
        val title = png(out.resolve("images/title.png"))
        assertEquals(0x00AA00, rgb(title, 75, 20))
        assertEquals(0x0000AA, rgb(title, 149, 39))
        // Outer 4 Winamp px on each side, doubled: 8 dp slices around a 16 px image's 32 px.
        val f = png(out.resolve("images/frame.png"))
        assertEquals(32, f.width)
        assertEquals(32, f.height)
        assertEquals(0xAA0000, rgb(f, 0, 0))
        assertEquals(0xAA0000, rgb(f, 0, 31))
        assertEquals(0xAAAA00, rgb(f, 31, 31))
        assertEquals(0xAAAA00, rgb(f, 31, 0))
        assertEquals(0x00AAAA, rgb(f, 16, 0))
        assertEquals(0x00AAAA, rgb(f, 16, 31))
        assertEquals(0xAA00AA, rgb(f, 0, 16))
        assertEquals(0x55AA55, rgb(f, 31, 16))
        assertEquals(0x123456, rgb(f, 16, 16))
        assertEquals(0x123456, rgb(f, 8, 8))
    }

    @Test
    fun frameTopEdgeIsTheFlippedBottomEdge() {
        val out = dir()
        val upper = 0xAA0000
        val lower = 0x0000AA
        val gen = TestWinampSkin.genTwoTone(upper, lower)
        WinampConverter.convert(files(full() + ("gen.bmp" to gen)), "S", emptySet(), out).getOrThrow()
        val f = png(out.resolve("images/frame.png"))
        // Bottom edge: two Winamp rows of upper, then two of lower, each doubled.
        for (x in listOf(0, 16, 31)) {
            for (y in 24..27) assertEquals(upper, rgb(f, x, y), "bottom $x,$y")
            for (y in 28..31) assertEquals(lower, rgb(f, x, y), "bottom $x,$y")
            // Top edge: the same rows, upside down.
            for (y in 0..3) assertEquals(lower, rgb(f, x, y), "top $x,$y")
            for (y in 4..7) assertEquals(upper, rgb(f, x, y), "top $x,$y")
        }
    }

    @Test
    fun scrollbarFromPleditWithoutGenex() {
        val ple = TestWinampSkin.pleditWithHandles(0x112233, 0x445566)
        val r = WinampConverter.convert(files(full() - "genex.bmp" + ("pledit.bmp" to ple)), "S", emptySet(), dir()).getOrThrow()
        val s = r.file.components.getValue(SkinSlot.Scrollbar)
        assertEquals(SkinFill.Solid(SkinColor.Hex(0xFF112233)), s.fill)
        assertEquals(SkinFill.Solid(SkinColor.Hex(0xFF445566)), s.states.getValue(SkinState.Hover).fill)
        assertEquals("Thumb colors from pledit.bmp", r.row("Scrollbar")!!.detail)
        assertEquals(WinampRow.Kind.Converted, r.row("Scrollbar")!!.kind)
    }

    @Test
    fun noScrollbarWithoutEitherSource() {
        val r = WinampConverter.convert(files(full() - "genex.bmp" - "pledit.bmp"), "S", emptySet(), dir()).getOrThrow()
        assertTrue(SkinSlot.Scrollbar !in r.file.components)
    }

    @Test
    fun framePixelsFromPledit() {
        val out = dir()
        val ple = TestWinampSkin.pledit(mapOf("P_BOTTOM_LEFT" to 0xAA0000, "P_BOTTOM_RIGHT" to 0xAAAA00, "P_SIDE_LEFT" to 0xAA00AA, "P_SIDE_RIGHT" to 0x55AA55))
        WinampConverter.convert(
            files(full() - "gen.bmp" + ("pledit.bmp" to ple)), "S", emptySet(), out,
        ).getOrThrow()
        val f = png(out.resolve("images/frame.png"))
        assertEquals(32, f.width)
        assertEquals(32, f.height)
        assertEquals(0xAA0000, rgb(f, 0, 0))
        assertEquals(0xAA0000, rgb(f, 0, 31))
        assertEquals(0xAAAA00, rgb(f, 31, 31))
        assertEquals(0xAA00AA, rgb(f, 0, 16))
        assertEquals(0x55AA55, rgb(f, 31, 16))
        assertEquals(0x000000, rgb(f, 16, 16))
    }

    @Test
    fun mainBmpAloneIsRefused() {
        val r = WinampConverter.convert(files(mapOf("main.bmp" to TestWinampSkin.main())), "S", emptySet(), dir())
        assertEquals("The skin has none of gen.bmp, pledit.bmp, pledit.txt or genex.bmp.", r.exceptionOrNull()?.message)
    }

    @Test
    fun mainAndPleditBmpGetTextByContrast() {
        val r = WinampConverter.convert(
            files(mapOf("main.bmp" to TestWinampSkin.main(0x808080), "pledit.bmp" to TestWinampSkin.pledit())), "S", emptySet(), dir(),
        ).getOrThrow()
        assertEquals(SkinColor.Hex(0xFF808080), r.file.colors["surface"])
        assertEquals(SkinColor.Hex(0xFF000000), r.file.colors["onSurface"])
    }

    @Test
    fun fieldTextIsItemFg() {
        val r = WinampConverter.convert(
            files(full(mapOf("itemBg" to 0x778899, "itemFg" to 0xEEEEEE))), "S", emptySet(), dir(),
        ).getOrThrow()
        val field = r.file.components.getValue(SkinSlot.Field)
        assertEquals(SkinColor.Hex(0xFFEEEEEE), field.text)
        // A genex.bmp 49 px wide has itemBg (x 48) but not itemFg (x 50).
        val narrow = TestWinampSkin.bmp(49, 32, listOf(TestWinampSkin.Rect(48, 0, 1, 1) to 0x000000))
        val noFg = WinampConverter.convert(files(full() + ("genex.bmp" to narrow)), "S", emptySet(), dir()).getOrThrow()
        assertEquals(SkinColor.Hex(0xFFFFFFFF), noFg.file.components.getValue(SkinSlot.Field).text)
    }

    @Test
    fun convertedRowsAndParts() {
        val out = dir()
        val r = WinampConverter.convert(
            files(full(mapOf("scrollFg" to 0x112233, "itemBg" to 0x778899))), "S", emptySet(), out,
        ).getOrThrow()
        assertEquals("Normal and pressed images from genex.bmp", r.row("Buttons")!!.detail)
        assertEquals("Thumb colors from genex.bmp", r.row("Scrollbar")!!.detail)
        assertEquals("4 colors from pledit.txt", r.row("Text colors")!!.detail)
        assertEquals("Background and selection colors", r.row("Fields and lists")!!.detail)
        assertEquals(SkinFill.Solid(SkinColor.Hex(0xFF778899)), r.file.components.getValue(SkinSlot.Field).fill)
        for (slot in listOf(SkinSlot.TitleBar, SkinSlot.Window, SkinSlot.Panel, SkinSlot.Dialog, SkinSlot.Menu, SkinSlot.Button, SkinSlot.OutlinedButton, SkinSlot.TonalButton)) {
            val rec = r.file.components.getValue(slot)
            assertEquals(com.programmersbox.scrcpyviewer.skins.BorderKind.None, rec.border!!.kind, slot.json)
        }
        val fills = r.file.imageFills()
        assertTrue(fills.isNotEmpty())
        assertTrue(fills.all { it.pixelated })
    }

    @Test
    fun previewIsCroppedToMain() {
        val big = TestWinampSkin.bmp(400, 300)
        val r = WinampConverter.convert(files(full() + ("main.bmp" to big)), "S", emptySet(), dir()).getOrThrow()
        val img = ImageIO.read(java.io.ByteArrayInputStream(r.preview!!))
        assertEquals(275, img.width)
        assertEquals(116, img.height)
    }

    @Test
    fun framesFallBackToPledit() {
        val out = dir()
        val r = WinampConverter.convert(files(full() - "gen.bmp"), "S", emptySet(), out).getOrThrow()
        assertEquals("From pledit.bmp", r.row("Title bar and window frames")!!.detail)
        val f = r.file.components.getValue(SkinSlot.Window).fill as SkinFill.Image
        assertEquals(listOf(8, 8, 8, 8), f.slice)
    }

    @Test
    fun buttonsWithStates() {
        val out = dir()
        val r = WinampConverter.convert(files(full(mapOf("buttonText" to 0x123456))), "S", emptySet(), out).getOrThrow()
        val b = png(out.resolve("images/button.png"))
        assertEquals(94, b.width)
        assertEquals(30, b.height)
        val button = r.file.components.getValue(SkinSlot.Button)
        assertEquals(1.08f, button.states.getValue(SkinState.Hover).brightness)
        assertEquals("images/button-pressed.png", (button.states.getValue(SkinState.Pressed).fill as SkinFill.Image).path)
        assertEquals(SliceRepeat.Stretch, (button.fill as SkinFill.Image).repeat)
        assertEquals(SkinColor.Hex(0xFF123456), button.text)
        assertEquals(button, r.file.components.getValue(SkinSlot.OutlinedButton))
        assertEquals(button, r.file.components.getValue(SkinSlot.TonalButton))
    }

    @Test
    fun scrollbarColors() {
        val r = WinampConverter.convert(
            files(full(mapOf("scrollFg" to 0x112233, "scrollFgInverse" to 0x445566))), "S", emptySet(), dir(),
        ).getOrThrow()
        val s = r.file.components.getValue(SkinSlot.Scrollbar)
        assertEquals(SkinFill.Solid(SkinColor.Hex(0xFF112233)), s.fill)
        assertEquals(SkinFill.Solid(SkinColor.Hex(0xFF445566)), s.states.getValue(SkinState.Hover).fill)
        assertNotNull(r.row("Scrollbar"))
    }

    @Test
    fun skippedRows() {
        val r = WinampConverter.convert(
            files(full(), player = setOf("cbuttons.bmp"), fonts = setOf("text.bmp"), other = setOf("region.txt")),
            "S", emptySet(), dir(),
        ).getOrThrow()
        assertEquals("Skipped: Scrcpy Vwr has no matching part", r.row("Play, pause, stop, eject, volume, balance, EQ")!!.detail)
        assertEquals("Skipped: text always uses a font, so it stays readable", r.row("Bitmap fonts")!!.detail)
        assertEquals("Skipped: Scrcpy Vwr has no matching part", r.row("Visualizer colors and window shape")!!.detail)
        for (t in listOf("Play, pause, stop, eject, volume, balance, EQ", "Bitmap fonts", "Visualizer colors and window shape")) {
            assertEquals(WinampRow.Kind.Skipped, r.row(t)!!.kind, t)
        }
    }

    @Test
    fun noGenexRow() {
        val r = WinampConverter.convert(files(full() - "genex.bmp"), "S", emptySet(), dir()).getOrThrow()
        assertEquals("No genex.bmp: buttons keep their drawn look in the skin's colors", r.row("Buttons")!!.detail)
    }

    @Test
    fun smallGenIsSkipped() {
        val r = WinampConverter.convert(
            files(full() + ("gen.bmp" to TestWinampSkin.bmp(50, 50))), "S", emptySet(), dir(),
        ).getOrThrow()
        assertEquals("smaller than Winamp's layout", r.row("gen.bmp")!!.detail)
        assertEquals("From pledit.bmp", r.row("Title bar and window frames")!!.detail)
    }

    @Test
    fun badBmpIsSkipped() {
        val r = WinampConverter.convert(
            files(full() + ("genex.bmp" to ByteArray(40) { 7 })), "S", emptySet(), dir(),
        ).getOrThrow()
        assertTrue(r.row("genex.bmp")!!.detail.isNotEmpty())
        assertEquals(WinampRow.Kind.Skipped, r.row("genex.bmp")!!.kind)
        assertNotNull(r.row("Title bar and window frames"))
    }

    @Test
    fun fontInstalledOrNot() {
        val on = WinampConverter.convert(files(full()), "S", setOf("arial"), dir()).getOrThrow()
        assertEquals("Arial", on.file.type.font)
        val off = WinampConverter.convert(files(full()), "S", emptySet(), dir()).getOrThrow()
        assertEquals(null, off.file.type.font)
        assertEquals("Not installed, so the default font is used", off.row("Font Arial")!!.detail)
    }

    @Test
    fun nothingUsableFails() {
        val r = WinampConverter.convert(files(emptyMap(), player = setOf("cbuttons.bmp")), "S", emptySet(), dir())
        assertEquals("This isn't a classic Winamp skin.", r.exceptionOrNull()?.message)
    }

    @Test
    fun writesParsableSkin() {
        val out = dir()
        val r = WinampConverter.convert(files(full()), "S", emptySet(), out).getOrThrow()
        val parsed = SkinParser.parse(Files.readString(out.resolve("skin.json")))
        val ok = parsed as? SkinParse.Ok ?: fail("not parsable: $parsed")
        val fills = ok.file.imageFills()
        assertTrue(fills.isNotEmpty())
        for (f in fills) assertEquals(null, SkinImageFiles.check(out.resolve(f.path)), f.path)
        assertNotNull(r.preview)
        assertEquals("Imported from Winamp", ok.file.author)
    }

    @Test
    fun progressReachesOne() {
        val seen = mutableListOf<Float>()
        WinampConverter.convert(files(full()), "S", emptySet(), dir()) { seen += it }.getOrThrow()
        assertEquals(seen.sorted(), seen)
        assertEquals(1f, seen.last())
    }
}
