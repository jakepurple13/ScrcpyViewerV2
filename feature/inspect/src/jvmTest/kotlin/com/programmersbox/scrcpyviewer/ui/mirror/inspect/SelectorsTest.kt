package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import com.programmersbox.scrcpyviewer.inspect.Bounds
import com.programmersbox.scrcpyviewer.inspect.ScreenNode
import kotlin.test.Test
import kotlin.test.assertEquals

class SelectorsTest {
    private fun node(id: String? = null, text: String? = null, desc: String? = null) =
        ScreenNode("A", id, text, desc, Bounds(0, 0, 1, 1), "p", true, false, false, false, false, true, false, emptyList())

    @Test
    fun resId() = assertEquals(listOf("By.res(\"com.trailhead:id/add\")"), selectors(node("com.trailhead:id/add", "Add")))

    @Test
    fun testTag() = assertEquals(listOf("By.res(\"cart_badge\")", "hasTestTag(\"cart_badge\")"), selectors(node("cart_badge", "3")))

    @Test
    fun textOnly() = assertEquals(listOf("By.text(\"Add\")"), selectors(node(text = "Add")))

    @Test
    fun descOnly() = assertEquals(listOf("By.desc(\"Cart\")"), selectors(node(desc = "Cart")))

    @Test
    fun nothing() = assertEquals(emptyList(), selectors(node()))

    @Test
    fun escapesQuotes() = assertEquals(listOf("By.text(\"say \\\"hi\\\" \\\\ ok\")"), selectors(node(text = "say \"hi\" \\ ok")))
}
