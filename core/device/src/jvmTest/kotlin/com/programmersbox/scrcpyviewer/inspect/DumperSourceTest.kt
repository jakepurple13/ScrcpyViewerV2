package com.programmersbox.scrcpyviewer.inspect

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DumperSourceTest {
    private val xml = "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation=\"0\">" +
        "<node index=\"0\" text=\"Hi\" resource-id=\"\" class=\"android.widget.TextView\" package=\"p\" content-desc=\"\" " +
        "checkable=\"false\" checked=\"false\" clickable=\"false\" enabled=\"true\" focusable=\"false\" focused=\"false\" " +
        "scrollable=\"false\" long-clickable=\"false\" password=\"false\" selected=\"false\" bounds=\"[0,0][10,10]\" /></hierarchy>"

    @Test
    fun readsThroughTheDumper() = runBlocking {
        val asked = mutableListOf<String>()
        val tree = DumperSource({ asked += it; xml }).read("S1")
        assertEquals(listOf("S1"), asked)
        assertEquals("Hi", tree.roots.single().text)
    }

    @Test
    fun timeoutKeepsTodaysText() {
        val e = assertFailsWith<TreeReadException> {
            runBlocking { DumperSource({ awaitCancellation() }, timeoutMs = 50).read("S") }
        }
        assertEquals("The phone didn't finish reading the screen in 10 s", e.reason)
    }

    @Test
    fun phoneWordsBecomeTheReason() {
        val line = "ERROR: null root node returned by UiTestAutomationBridge."
        val e = assertFailsWith<TreeReadException> { runBlocking { DumperSource({ line }).read("S") } }
        assertEquals(line, e.reason)
    }
}
