package com.programmersbox.scrcpyviewer.macros

import com.programmersbox.scrcpyviewer.actions.macros.PlayResult
import com.programmersbox.scrcpyviewer.actions.macros.StepTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StepLinesTest {
    @Test
    fun matchLines() {
        assertEquals("“Add to cart” · #add_btn", matchLine(StepTarget("com.x:id/add_btn", null, "Add to cart", null)))
        assertEquals("#add_btn", matchLine(StepTarget("com.x:id/add_btn", null, null, "android.widget.Button")))
        assertEquals("“Search”", matchLine(StepTarget(null, "Search", null, null)))
        assertNull(matchLine(StepTarget(null, null, null, "android.view.View")))
        assertNull(matchLine(null))
    }

    @Test
    fun failure() {
        assertEquals("Step 4: couldn't find “Add”", failureLine(PlayResult.Failed(4, "Step 4: couldn't find “Add”")))
        assertEquals("Step 2: oops", failureLine(PlayResult.Failed(2, "oops")))
    }
}
