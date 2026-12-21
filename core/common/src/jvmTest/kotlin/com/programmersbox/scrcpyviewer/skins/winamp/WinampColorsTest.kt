package com.programmersbox.scrcpyviewer.skins.winamp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class WinampColorsTest {
    @Test
    fun pleditParsing() {
        val text = "\uFEFF[Text]\r\nnormal=00FF00\r\nCurrent=#FFFFFF\r\nNormalBG=#000000\r\nSelectedBG=#0000FF\r\nFont=Arial\r\njunk"
        val m = WinampColors.pledit(text)
        assertEquals(
            mapOf("normal" to 0xFF00FF00.toInt(), "current" to 0xFFFFFFFF.toInt(), "normalbg" to 0xFF000000.toInt(), "selectedbg" to 0xFF0000FF.toInt()),
            m,
        )
        assertEquals("Arial", WinampColors.pleditFont(text))
    }

    @Test
    fun pleditSkipsBadValues() {
        val m = WinampColors.pledit("normal=zzzzzz\ncurrent=FFF\nnormalbg=#123456")
        assertEquals(mapOf("normalbg" to 0xFF123456.toInt()), m)
        assertNull(WinampColors.pleditFont("normal=00FF00"))
    }

    @Test
    fun pleditRefusesASignedValue() {
        assertEquals(mapOf("current" to 0xFF123456.toInt()), WinampColors.pledit("normal=-FFFFF\nnormalbg=+12345\ncurrent=#123456"))
    }

    @Test
    fun genexPixels() {
        val colors = TestWinampSkin.GENEX_COLOR_X.keys.mapIndexed { i, k -> k to (0x010203 * (i + 1)) }.toMap()
        val p = Bmp.decode(TestWinampSkin.genex(colors)).getOrThrow()
        val got = WinampColors.genex(p)
        assertEquals(colors.mapValues { it.value or (0xFF shl 24) }, got)
    }

    @Test
    fun genexNarrowImageGivesWhatFits() {
        val p = Pixels.blank(51, 1, 0xFF112233.toInt())
        assertEquals(mapOf("itemBg" to 0xFF112233.toInt(), "itemFg" to 0xFF112233.toInt()), WinampColors.genex(p))
    }

    @Test
    fun rolesPrecedence() {
        val pl = mapOf("normal" to 0xFF111111.toInt(), "current" to 0xFFFFFFFF.toInt())
        val gx = mapOf("windowText" to 0xFF222222.toInt(), "selBg" to 0xFF333333.toInt(), "windowBg" to 0xFF444444.toInt(), "selText" to 0xFF555555.toInt(), "divider" to 0xFF666666.toInt())
        val r = WinampColors.roles(pl, gx, 0xFF777777.toInt())
        assertEquals(0xFF111111.toInt(), r["onSurface"])
        assertEquals(0xFF111111.toInt(), r["onSurfaceVariant"])
        assertEquals(0xFFFFFFFF.toInt(), r["primary"])
        assertEquals(0xFF000000.toInt(), r["onPrimary"])
        assertEquals(0xFF444444.toInt(), r["surface"])
        assertEquals(0xFF333333.toInt(), r["secondaryContainer"])
        assertEquals(0xFF555555.toInt(), r["onSecondaryContainer"])
        assertEquals(0xFF666666.toInt(), r["outline"])
        assertEquals(0xFF666666.toInt(), r["outlineVariant"])
    }

    @Test
    fun mainAverageFillsSurfaceAndTextByContrast() {
        val avg = 0xFF777777.toInt()
        val r = WinampColors.roles(emptyMap(), emptyMap(), avg)
        for (k in listOf("surface", "background", "surfaceContainer", "surfaceContainerHigh")) assertEquals(avg, r[k])
        assertEquals(0xFF000000.toInt(), r["onSurface"])
        assertEquals(0xFF000000.toInt(), r["onSurfaceVariant"])
        assertEquals(0xFFFFFFFF.toInt(), WinampColors.roles(emptyMap(), emptyMap(), 0xFF101010.toInt())["onSurface"])
        val r2 = WinampColors.roles(mapOf("normalbg" to 0xFF000001.toInt()), mapOf("windowBg" to 0xFF000002.toInt()), avg)
        assertEquals(0xFF000001.toInt(), r2["surface"])
        assertEquals(avg, WinampColors.roles(emptyMap(), emptyMap(), avg)["background"])
        assertEquals(emptyMap(), WinampColors.roles(emptyMap(), emptyMap(), null))
    }

    @Test
    fun everySurfaceRoleAndOnPartnerIsSet() {
        val r = WinampColors.roles(mapOf("normal" to 0xFF00FF00.toInt(), "normalbg" to 0xFF000000.toInt()), emptyMap(), null)
        val base = com.programmersbox.scrcpyviewer.skins.MaterialBase.light.keys
        for (k in base.filter { it.startsWith("surface") || it == "background" }) assertEquals(0xFF000000.toInt(), r[k], k)
        assertEquals(0xFF00FF00.toInt(), r["onSurface"])
        // Every on* role the base defines for a role we set is set too, so none falls back to light Material.
        for (k in listOf("primary", "primaryContainer", "secondaryContainer")) {
            assertEquals(true, k in r, k)
            val on = "on" + k.replaceFirstChar { it.uppercase() }
            assertEquals(true, on in r, on)
            assertEquals(true, on in base, on)
        }
    }

    @Test
    fun primaryWithoutSourceContrastsTheSurface() {
        val r = WinampColors.roles(emptyMap(), emptyMap(), 0xFF101010.toInt())
        assertEquals(0xFFFFFFFF.toInt(), r["primary"])
        assertEquals(0xFF000000.toInt(), r["onPrimary"])
        assertEquals(true, "secondaryContainer" in r && "onSecondaryContainer" in r)
    }

    @Test
    fun onColorsPickContrast() {
        assertEquals(0xFF000000.toInt(), WinampColors.roles(mapOf("current" to 0xFFFFFFFF.toInt()), emptyMap(), null)["onPrimary"])
        assertEquals(0xFFFFFFFF.toInt(), WinampColors.roles(mapOf("current" to 0xFF000000.toInt()), emptyMap(), null)["onPrimary"])
        val r = WinampColors.roles(mapOf("selectedbg" to 0xFF000080.toInt()), emptyMap(), null)
        assertEquals(0xFFFFFFFF.toInt(), r["onSecondaryContainer"])
    }
}
