package com.programmersbox.scrcpyviewer.capture

import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ExchangeRecorderTest {
    private val reports = CopyOnWriteArrayList<Exchange>()
    private val rec = ExchangeRecorder(1, 10_001, "GET", "wss://example.com/ws", "example.com", Kind.WebSocket) { reports += it }

    private fun text(n: Int, c: Char = 'x') = WsMessage(outgoing = false, opcode = 1, text = c.toString().repeat(n), size = n.toLong(), at = 0)

    @Test
    fun earlierSnapshotsKeepTheirMessages() {
        rec.addMessage(text(1, 'a'))
        val first = reports.last()
        rec.addMessage(text(1, 'b'))
        rec.addMessage(text(1, 'c'))
        assertEquals(listOf("a"), first.wsMessages.map { it.text })
        assertEquals(listOf("a", "b", "c"), reports.last().wsMessages.map { it.text })
    }

    @Test
    fun textBytesAreCountedAsHeld() {
        rec.addMessage(text(100))
        rec.addMessage(WsMessage(outgoing = true, opcode = 2, text = null, size = 5_000L, at = 0))
        rec.addMessage(text(50))
        // Strings hold two bytes a character; binary payloads aren't kept.
        assertEquals(300L, reports.last().wsTextBytes)
    }

    @Test
    fun oneWebsocketHoldsAtMostItsTextBudget() {
        val big = (MaxWsTextBytes / 2 / 4).toInt() // a quarter of the budget per message
        repeat(6) { rec.addMessage(text(big)) }
        val last = reports.last()
        assertEquals(4, last.wsMessages.size)
        assertTrue(last.wsTextBytes <= MaxWsTextBytes, "${last.wsTextBytes}")
    }
}
