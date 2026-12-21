package com.programmersbox.scrcpyviewer.skins.winamp

import com.programmersbox.scrcpyviewer.skins.BorderKind
import com.programmersbox.scrcpyviewer.skins.Recipe
import com.programmersbox.scrcpyviewer.skins.SkinBorder
import com.programmersbox.scrcpyviewer.skins.SkinColor
import com.programmersbox.scrcpyviewer.skins.SkinFile
import com.programmersbox.scrcpyviewer.skins.SkinFill
import com.programmersbox.scrcpyviewer.skins.SkinJson
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import com.programmersbox.scrcpyviewer.skins.SkinType
import com.programmersbox.scrcpyviewer.skins.SliceRepeat
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/** One line of the import summary. */
data class WinampRow(val kind: Kind, val title: String, val detail: String) {
    enum class Kind { Converted, Skipped, Warning }

    companion object {
        private val CONTRAST = Regex(": contrast [0-9.]+:1, needs ")

        /** A warning row for one line of a skin check: "Contrast" for a contrast line, "Note" for any other. */
        internal fun fromCheckLine(line: String) = WinampRow(Kind.Warning, if (CONTRAST.containsMatchIn(line)) "Contrast" else "Note", line)
    }
}

/** What [WinampConverter.convert] made: the skin, its summary rows, and PNG bytes of a preview when there is one. */
data class WinampConversion(val file: SkinFile, val rows: List<WinampRow>, val preview: ByteArray?)

/** Turns Winamp art into an ordinary image skin: `skin.json` and the PNGs in `images/`, every image scaled 2×. */
object WinampConverter {
    private const val SMALL = "smaller than Winamp's layout"
    private const val NO_ART = "The skin has none of gen.bmp, pledit.bmp, pledit.txt or genex.bmp."
    private const val NOT_CLASSIC = "This isn't a classic Winamp skin."

    /** Winamp px kept from each edge of a frame piece. */
    private const val EDGE = 4

    private class Frames(val title: Pixels, val frame: Pixels, val titleSlice: List<Int>, val frameSlice: List<Int>, val source: String)

    fun convert(
        files: WinampFiles,
        name: String,
        installedFonts: Set<String>,
        out: Path,
        progress: (Float) -> Unit = {},
    ): Result<WinampConversion> {
        var last = 0f
        fun step(v: Float) {
            last = maxOf(last, v.coerceIn(0f, 1f))
            progress(last)
        }
        return try {
            Result.success(run(files, name, installedFonts, out, ::step).also { step(1f) })
        } catch (e: IOException) {
            Result.failure(IOException("Could not write the skin: ${e.message}", e))
        } catch (e: ConvertError) {
            Result.failure(e)
        } catch (e: RuntimeException) {
            Result.failure(ConvertError("Could not convert the skin: ${e.message}"))
        }
    }

    private class ConvertError(message: String) : Exception(message)

    private fun run(files: WinampFiles, name: String, installedFonts: Set<String>, out: Path, step: (Float) -> Unit): WinampConversion {
        val rows = mutableListOf<WinampRow>()
        fun row(kind: WinampRow.Kind, title: String, detail: String) { rows += WinampRow(kind, title, detail) }
        step(0f)

        // Decode every known bitmap; the ones that fail get a Skipped row.
        val decoded = mutableMapOf<String, Pixels>()
        for (file in listOf("gen.bmp", "genex.bmp", "pledit.bmp", "main.bmp")) {
            val bytes = files.known[file] ?: continue
            Bmp.decode(bytes).fold(
                { decoded[file] = it },
                { row(WinampRow.Kind.Skipped, file, it.message ?: "could not be read") },
            )
        }
        step(0.2f)

        val pleditText = files.known["pledit.txt"]?.toString(Charsets.UTF_8)
        val pledit = pleditText?.let { WinampColors.pledit(it) }.orEmpty()
        val genexPixels = decoded["genex.bmp"]
        val genex = genexPixels?.let { WinampColors.genex(it) }.orEmpty()
        val roles = WinampColors.roles(pledit, genex, decoded["main.bmp"]?.average())
        val surface = roles["surface"] ?: 0xFF000000.toInt()

        fun usable(file: String, layout: WinampLayout.Frame): Pixels? {
            val p = decoded[file] ?: return null
            val l = layout
            val shapeOk = l.bottomFill.h >= l.bottomLeft.h && l.bottomRight.h >= l.bottomLeft.h &&
                l.bottomLeft.w >= l.sideLeft.w && l.bottomRight.w >= l.sideRight.w &&
                l.bottomFill.w >= WinampLayout.FILL && l.sideRight.h >= l.sideLeft.h
            if (!shapeOk || layout.all.any { it.right > p.width || it.bottom > p.height }) {
                row(WinampRow.Kind.Skipped, file, SMALL)
                return null
            }
            return p
        }

        var frames: Frames? = null
        usable("gen.bmp", WinampLayout.GEN)?.let { frames = frames(it, WinampLayout.GEN, surface, "gen.bmp") }
        if (frames == null) usable("pledit.bmp", WinampLayout.PLEDIT)?.let { frames = frames(it, WinampLayout.PLEDIT, surface, "pledit.bmp") }
        step(0.4f)

        if (frames == null && pledit.isEmpty() && genex.isEmpty()) {
            throw ConvertError(if (files.known.keys == setOf("main.bmp")) NO_ART else NOT_CLASSIC)
        }

        // Buttons.
        var buttons: Pair<Pixels, Pixels>? = null
        if (genexPixels != null) {
            val b = WinampLayout.BUTTON
            val p = WinampLayout.BUTTON_PRESSED
            if (maxOf(b.right, p.right) > genexPixels.width || maxOf(b.bottom, p.bottom) > genexPixels.height) {
                row(WinampRow.Kind.Skipped, "genex.bmp", SMALL)
            } else {
                buttons = genexPixels.crop(b.x, b.y, b.w, b.h).scale2x() to genexPixels.crop(p.x, p.y, p.w, p.h).scale2x()
            }
        }
        step(0.5f)

        // Write the images.
        val images = out.resolve("images")
        Files.createDirectories(images)
        frames?.let {
            Files.write(images.resolve("title.png"), Png.encode(it.title))
            Files.write(images.resolve("frame.png"), Png.encode(it.frame))
        }
        step(0.7f)
        buttons?.let {
            Files.write(images.resolve("button.png"), Png.encode(it.first))
            Files.write(images.resolve("button-pressed.png"), Png.encode(it.second))
        }
        step(0.8f)

        // Recipes.
        val none = SkinBorder(BorderKind.None)
        fun image(path: String, slice: List<Int>, repeat: SliceRepeat) = SkinFill.Image(path, slice, repeat, pixelated = true)
        fun hex(argb: Int) = SkinColor.Hex(argb.toLong() and 0xFFFFFFFFL)
        val components = linkedMapOf<SkinSlot, Recipe>()
        frames?.let { f ->
            components[SkinSlot.TitleBar] = Recipe(fill = image("images/title.png", f.titleSlice, SliceRepeat.Tile), border = none)
            val frameRecipe = Recipe(fill = image("images/frame.png", f.frameSlice, SliceRepeat.Tile), border = none)
            for (slot in listOf(SkinSlot.Window, SkinSlot.Panel, SkinSlot.Dialog, SkinSlot.Menu)) components[slot] = frameRecipe
            row(
                WinampRow.Kind.Converted, "Title bar and window frames",
                if (f.source == "gen.bmp") "From gen.bmp, sliced at Winamp's own edges" else "From pledit.bmp",
            )
        }
        if (buttons != null) {
            val recipe = Recipe(
                fill = image("images/button.png", listOf(8, 8, 8, 8), SliceRepeat.Stretch),
                border = none,
                text = genex["buttonText"]?.let { hex(it) },
                states = mapOf(
                    SkinState.Hover to Recipe(brightness = 1.08f),
                    SkinState.Pressed to Recipe(fill = image("images/button-pressed.png", listOf(8, 8, 8, 8), SliceRepeat.Stretch)),
                ),
            )
            for (slot in listOf(SkinSlot.Button, SkinSlot.OutlinedButton, SkinSlot.TonalButton)) components[slot] = recipe
            row(WinampRow.Kind.Converted, "Buttons", "Normal and pressed images from genex.bmp")
        }
        val thumb = genex["scrollFg"]
        if (thumb != null) {
            components[SkinSlot.Scrollbar] = Recipe(
                fill = SkinFill.Solid(hex(thumb)),
                states = genex["scrollFgInverse"]?.let { mapOf(SkinState.Hover to Recipe(fill = SkinFill.Solid(hex(it)))) }.orEmpty(),
            )
            row(WinampRow.Kind.Converted, "Scrollbar", "Thumb colors from genex.bmp")
        } else if (genexPixels == null) {
            // No genex.bmp: pledit.bmp holds the playlist's own scroll handle, normal and selected.
            val ple = decoded["pledit.bmp"]
            val normal = ple?.let { handle(it, WinampLayout.PLEDIT_HANDLE) }
            if (normal != null) {
                val selected = handle(ple, WinampLayout.PLEDIT_HANDLE_SELECTED)
                components[SkinSlot.Scrollbar] = Recipe(
                    fill = SkinFill.Solid(hex(normal)),
                    states = selected?.let { mapOf(SkinState.Hover to Recipe(fill = SkinFill.Solid(hex(it)))) }.orEmpty(),
                )
                row(WinampRow.Kind.Converted, "Scrollbar", "Thumb colors from pledit.bmp")
            }
        }
        genex["itemBg"]?.let { bg ->
            components[SkinSlot.Field] = Recipe(fill = SkinFill.Solid(hex(bg)), text = hex(genex["itemFg"] ?: WinampColors.onColor(bg)))
        }

        val colorCount = if (pledit.isNotEmpty()) pledit.size else genex.size
        if (colorCount > 0) {
            row(WinampRow.Kind.Converted, "Text colors", "$colorCount colors from " + if (pledit.isNotEmpty()) "pledit.txt" else "genex.bmp")
        }
        if (SkinSlot.Field in components || "secondaryContainer" in roles) {
            row(WinampRow.Kind.Converted, "Fields and lists", "Background and selection colors")
        }
        if (files.player.isNotEmpty()) {
            row(WinampRow.Kind.Skipped, "Play, pause, stop, eject, volume, balance, EQ", "Skipped: Scrcpy Vwr has no matching part")
        }
        if (files.fonts.isNotEmpty()) {
            row(WinampRow.Kind.Skipped, "Bitmap fonts", "Skipped: text always uses a font, so it stays readable")
        }
        if (files.other.isNotEmpty()) {
            row(WinampRow.Kind.Skipped, "Visualizer colors and window shape", "Skipped: Scrcpy Vwr has no matching part")
        }
        if ("genex.bmp" !in files.known) {
            row(WinampRow.Kind.Skipped, "Buttons", "No genex.bmp: buttons keep their drawn look in the skin's colors")
        }

        var font: String? = null
        val wanted = pleditText?.let { WinampColors.pleditFont(it) }
        if (wanted != null) {
            if (installedFonts.any { it.equals(wanted, ignoreCase = true) }) font = wanted
            else row(WinampRow.Kind.Skipped, "Font $wanted", "Not installed, so the default font is used")
        }

        val file = SkinFile(
            format = 2,
            name = name,
            author = "Imported from Winamp",
            colors = roles.mapValues { hex(it.value) },
            type = SkinType(font = font),
            components = components,
        )
        Files.write(out.resolve("skin.json"), SkinJson.encode(file).toByteArray(Charsets.UTF_8))
        step(0.95f)

        val preview = decoded["main.bmp"]?.let { Png.encode(it.crop(0, 0, minOf(it.width, 275), minOf(it.height, 116))) } ?: frames?.title?.let { Png.encode(it) }
        return WinampConversion(file, rows, preview)
    }

    /** The average color of [r] in [p], or null when it doesn't fit inside. */
    private fun handle(p: Pixels, r: WinampLayout.Rect): Int? =
        if (r.right > p.width || r.bottom > p.height) null else p.crop(r.x, r.y, r.w, r.h).average()

    /** The title and frame images (already 2×) with their doubled slices, composed from [p]'s pieces. */
    private fun frames(p: Pixels, l: WinampLayout.Frame, surface: Int, source: String): Frames {
        fun piece(r: WinampLayout.Rect) = p.crop(r.x, r.y, r.w, r.h)
        val tl = piece(l.topLeft)
        val tf = piece(l.topFill)
        val tr = piece(l.topRight)
        val title = Pixels.blank(tl.width + tf.width + tr.width, tl.height, 0)
        title.paste(tl, 0, 0)
        title.paste(tf, tl.width, 0)
        title.paste(tr, tl.width + tf.width, 0)

        // The frame keeps only the outer EDGE px of each piece: corners from the bottom pieces (flipped for the top),
        // the bottom edge from the bottom fill (flipped for the top), the sides from the side pieces. The middle is the surface.
        val bh = l.bottomLeft.h
        val edge = EDGE
        val bl = piece(l.bottomLeft).crop(0, bh - edge, edge, edge)
        val br = piece(l.bottomRight).let { it.crop(it.width - edge, bh - edge, edge, edge) }
        val be = piece(l.bottomFill).crop(0, bh - edge, 2 * edge, edge)
        val left = piece(l.sideLeft).crop(0, 0, edge, 2 * edge)
        val right = piece(l.sideRight).let { it.crop(it.width - edge, 0, edge, 2 * edge) }
        val size = 4 * edge
        val frame = Pixels.blank(size, size, surface)
        frame.paste(bl.flipVertical(), 0, 0)
        frame.paste(be.flipVertical(), edge, 0)
        frame.paste(br.flipVertical(), size - edge, 0)
        frame.paste(left, 0, edge)
        frame.paste(right, size - edge, edge)
        frame.paste(bl, 0, size - edge)
        frame.paste(be, edge, size - edge)
        frame.paste(br, size - edge, size - edge)

        return Frames(
            title.scale2x(), frame.scale2x(),
            listOf(0, 50, 0, 50),
            List(4) { edge * 2 },
            source,
        )
    }
}
