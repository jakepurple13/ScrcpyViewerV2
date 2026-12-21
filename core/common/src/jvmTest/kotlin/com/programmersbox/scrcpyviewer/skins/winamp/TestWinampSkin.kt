package com.programmersbox.scrcpyviewer.skins.winamp

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Builds Winamp skin files for tests: BMPs with chosen colors painted at Task 3's rectangles, and zips of them.
 * Colors are 0xRRGGBB. Anything not painted is [BACKGROUND].
 */
object TestWinampSkin {
    const val BACKGROUND = 0x101010

    /** (x, y, w, h) */
    data class Rect(val x: Int, val y: Int, val w: Int, val h: Int)

    val GEN = mapOf(
        "TOP_LEFT" to Rect(0, 0, 25, 20), "TOP_FILL" to Rect(104, 0, 25, 20), "TOP_RIGHT" to Rect(130, 0, 25, 20),
        "SIDE_LEFT" to Rect(127, 42, 11, 29), "SIDE_RIGHT" to Rect(139, 42, 8, 29),
        "BOTTOM_LEFT" to Rect(0, 42, 125, 14), "BOTTOM_RIGHT" to Rect(0, 57, 125, 14), "BOTTOM_FILL" to Rect(127, 72, 25, 14),
    )
    val GENEX = mapOf("BUTTON" to Rect(0, 0, 47, 15), "BUTTON_PRESSED" to Rect(0, 16, 47, 15))
    val PLEDIT = mapOf(
        "P_TOP_LEFT" to Rect(0, 0, 25, 20), "P_TOP_FILL" to Rect(127, 0, 25, 20), "P_TOP_RIGHT" to Rect(153, 0, 25, 20),
        "P_SIDE_LEFT" to Rect(0, 42, 12, 29), "P_SIDE_RIGHT" to Rect(31, 42, 20, 29),
        "P_BOTTOM_LEFT" to Rect(0, 72, 125, 38), "P_BOTTOM_RIGHT" to Rect(126, 72, 150, 38), "P_BOTTOM_FILL" to Rect(179, 0, 25, 38),
    )

    /** The `genex.bmp` x of each color pixel (row 0), by key. */
    val GENEX_COLOR_X = mapOf(
        "itemBg" to 48, "itemFg" to 50, "windowBg" to 52, "buttonText" to 54, "windowText" to 56, "divider" to 58,
        "scrollFg" to 74, "scrollBg" to 76, "scrollFgInverse" to 78, "selText" to 84, "selBg" to 86,
    )

    /** A 24-bit BMP of [w] x [h], with each [Rect] in [paint] filled with its color. */
    fun bmp(w: Int, h: Int, paint: List<Pair<Rect, Int>> = emptyList(), background: Int = BACKGROUND): ByteArray {
        val rows = List(h) { IntArray(w) { background } }
        for ((r, c) in paint) for (y in r.y until minOf(h, r.y + r.h)) for (x in r.x until minOf(w, r.x + r.w)) rows[y][x] = c
        return TestBmp.file(w, h, 24, TestBmp.packed(TestBmp.rgb24(rows), topDown = false))
    }

    /** A `gen.bmp`; [colors] maps piece names of [GEN] to colors, unnamed pieces get distinct defaults. */
    fun gen(colors: Map<String, Int> = emptyMap()): ByteArray =
        bmp(160, 96, GEN.entries.mapIndexed { i, (k, r) -> r to (colors[k] ?: (0x200000 + i * 0x101010)) })

    /**
     * A `gen.bmp` whose bottom pieces are two-toned: their last four rows are [upper] for two rows, then [lower] for
     * two. The frame keeps those four rows, so it shows whether the top edge is the bottom one flipped.
     */
    fun genTwoTone(upper: Int, lower: Int): ByteArray {
        val pieces = listOf("BOTTOM_LEFT", "BOTTOM_RIGHT", "BOTTOM_FILL").map { GEN.getValue(it) }
        val tones = pieces.flatMap { r ->
            listOf(Rect(r.x, r.y + r.h - 4, r.w, 2) to upper, Rect(r.x, r.y + r.h - 2, r.w, 2) to lower)
        }
        return bmp(160, 96, GEN.entries.mapIndexed { i, (_, r) -> r to (0x200000 + i * 0x101010) } + tones)
    }

    /** A `pledit.bmp` with the scroll handles painted: [normal] at (52, 53, 8, 18), [selected] at (61, 53, 8, 18). */
    fun pleditWithHandles(normal: Int, selected: Int): ByteArray =
        bmp(280, 112, listOf(Rect(52, 53, 8, 18) to normal, Rect(61, 53, 8, 18) to selected))

    /** A `genex.bmp` 96 wide: buttons painted, and the table's color pixels from [colors] (keys of [GENEX_COLOR_X]). */
    fun genex(colors: Map<String, Int> = emptyMap(), button: Int = 0x808080, pressed: Int = 0x404040): ByteArray =
        bmp(
            96, 32,
            listOf(GENEX["BUTTON"]!! to button, GENEX["BUTTON_PRESSED"]!! to pressed) +
                colors.map { (k, c) -> Rect(GENEX_COLOR_X.getValue(k), 0, 1, 1) to c },
        )

    fun pledit(colors: Map<String, Int> = emptyMap()): ByteArray =
        bmp(280, 112, PLEDIT.entries.mapIndexed { i, (k, r) -> r to (colors[k] ?: (0x002000 + i * 0x101010)) })

    fun main(color: Int = 0x336699): ByteArray = bmp(275, 116, listOf(Rect(0, 0, 275, 116) to color))

    /** `pledit.txt` text. */
    fun pleditTxt(normal: String = "00FF00", current: String = "FFFFFF", normalBg: String = "000000", selectedBg: String = "0000FF", font: String = "Arial"): String =
        "[Text]\r\nNormal=#$normal\r\nCurrent=#$current\r\nNormalBG=#$normalBg\r\nSelectedBG=#$selectedBg\r\nFont=$font\r\n"

    /** A zip of [files] (entry name to bytes, names used as given, so pass mixed case or folders), in order. */
    fun zip(files: Map<String, ByteArray>, charset: java.nio.charset.Charset = Charsets.UTF_8): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out, charset).use { z ->
            for ((name, data) in files) {
                z.putNextEntry(ZipEntry(name))
                z.write(data)
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** A whole skin zip: the five known files with mixed-case names, inside [folder] when given. */
    fun skinZip(folder: String? = null, genexColors: Map<String, Int> = emptyMap()): ByteArray {
        val p = folder?.let { "$it/" } ?: ""
        return zip(
            linkedMapOf(
                "${p}Main.BMP" to main(),
                "${p}GEN.bmp" to gen(),
                "${p}GenEx.bmp" to genex(genexColors),
                "${p}PLEdit.BMP" to pledit(),
                "${p}PlEdit.txt" to pleditTxt().toByteArray(),
            ),
        )
    }
}
