package com.programmersbox.scrcpyviewer.send

import com.programmersbox.scrcpyviewer.links.Extra
import com.programmersbox.scrcpyviewer.links.ExtraType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExtrasTest {
    @Test
    fun argsUseEachTypesFlag() {
        val extras = listOf(
            Extra(ExtraType.String, "a", "x y"), Extra(ExtraType.Int, "n", "3"), Extra(ExtraType.Long, "l", "9"),
            Extra(ExtraType.Float, "f", "1.5"), Extra(ExtraType.Bool, "b", "true"),
        )
        assertEquals("--es a 'x y' --ei n 3 --el l 9 --ef f 1.5 --ez b true", extrasArgs(extras))
    }

    @Test
    fun blankKeyIsSkipped() {
        val extras = listOf(Extra(ExtraType.String, " ", "v"))
        assertEquals("", extrasArgs(extras))
        assertEquals(0, extras.counted())
    }

    @Test
    fun invalidNumberIsAProblem() {
        assertEquals("Not a whole number", Extra(ExtraType.Int, "k", "3.5").problem())
        assertEquals("Not a whole number", Extra(ExtraType.Long, "k", "").problem())
        assertEquals("Not a number", Extra(ExtraType.Float, "k", "x").problem())
        assertEquals("true or false", Extra(ExtraType.Bool, "k", "yes").problem())
        assertNull(Extra(ExtraType.Int, "k", "-4").problem())
        assertNull(Extra(ExtraType.Bool, "k", "false").problem())
        assertNull(Extra(ExtraType.Int, " ", "x").problem(), "a row with no key is skipped, not a problem")
    }

    @Test
    fun hostileKeyAndValueAreQuoted() {
        val args = extrasArgs(listOf(Extra(ExtraType.String, "a;b", "\$(rm)")))
        assertTrue("'a;b'" in args && "'\$(rm)'" in args, args)
    }

    @Test
    fun intOutOfRangeIsAProblem() {
        assertEquals("Too big for an int", Extra(ExtraType.Int, "k", "3000000000").problem())
        assertNull(Extra(ExtraType.Long, "k", "3000000000").problem())
    }
}
