package com.programmersbox.scrcpyviewer.capture.layout

import com.programmersbox.scrcpyviewer.capture.protocol.LayoutMessage
import com.programmersbox.scrcpyviewer.capture.protocol.MAX_LAYOUT_LINE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LayoutRequestsTest {
    private val sent = mutableListOf<LayoutMessage>()

    @Test
    fun aDumpAnswersWithItsId() {
        LayoutRequests(dump = { "<hierarchy/>" }, send = { sent += it }).handle(LayoutMessage.Dump(42))
        assertEquals(listOf<LayoutMessage>(LayoutMessage.DumpResult(42, "<hierarchy/>")), sent)
    }

    @Test
    fun aDumpThatThrowsAnswersDumpFailed() {
        LayoutRequests(dump = { error("null root node") }, send = { sent += it }).handle(LayoutMessage.Dump(1))
        assertEquals(listOf<LayoutMessage>(LayoutMessage.DumpFailed(1, "null root node")), sent)
    }

    @Test
    fun aDumpThatThrowsWithoutAMessageStillSaysWhy() {
        LayoutRequests(dump = { throw RuntimeException() }, send = { sent += it }).handle(LayoutMessage.Dump(2))
        assertEquals(listOf<LayoutMessage>(LayoutMessage.DumpFailed(2, "couldn't read the screen")), sent)
    }

    @Test
    fun anOversizedDumpAnswersDumpFailed() {
        LayoutRequests(dump = { "x".repeat(MAX_LAYOUT_LINE) }, send = { sent += it }).handle(LayoutMessage.Dump(3))
        assertEquals(listOf<LayoutMessage>(LayoutMessage.DumpFailed(3, "too large")), sent)
    }

    @Test
    fun helloIsNotAnswered() {
        LayoutRequests(dump = { "" }, send = { sent += it }).handle(LayoutMessage.Hello("1.35.0"))
        assertTrue(sent.isEmpty())
    }

    @Test
    fun anUntrustedPeerIsNotServed() {
        assertFalse(servePeer(10_123))
        assertTrue(servePeer(2_000))
        assertTrue(servePeer(0))
    }
}
