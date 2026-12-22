package com.programmersbox.scrcpyviewer.send

import java.nio.file.Files
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SendStoreTest {
    private val dir = Files.createTempDirectory("send")
    private val file = dir.resolve("send.json")

    private fun note(i: Int, at: Long = i.toLong(), agent: String? = null) =
        SendEntry(SendKind.Notification, StoredRequest.of(NotificationRequest("t$i", "x")), at, agent)

    @Test
    fun keepsTwentyPerSegmentNewestFirst() {
        val s = SendStore(file)
        repeat(25) { s.record("d1", note(it)) }
        val broadcast = SendEntry(SendKind.Broadcast, StoredRequest(), 99)
        s.record("d1", broadcast)
        val rows = s.recent("d1", SendKind.Notification)
        assertEquals(RECENT_PER_SEGMENT, rows.size)
        assertEquals("t24", rows.first().request.title)
        assertEquals("t5", rows.last().request.title)
        assertEquals(listOf(broadcast), s.recent("d1", SendKind.Broadcast))
    }

    @Test
    fun sendingTheSameAgainMovesItUp() {
        val s = SendStore(file)
        s.record("d1", note(1))
        s.record("d1", note(2))
        s.record("d1", note(1, at = 10))
        assertEquals(listOf("t1", "t2"), s.recent("d1", SendKind.Notification).map { it.request.title })
    }

    @Test
    fun perSerial() {
        val s = SendStore(file)
        s.record("d1", note(1))
        s.record("d2", note(2))
        assertEquals(listOf("t1"), s.recent("d1", SendKind.Notification).map { it.request.title })
        s.clear("d1")
        assertTrue(s.recent("d1", SendKind.Notification).isEmpty())
        assertEquals(1, s.recent("d2", SendKind.Notification).size)
    }

    @Test
    fun survivesRestart() {
        SendStore(file).record("d1", note(1, agent = "claude-code"))
        val back = SendStore(file).recent("d1", SendKind.Notification).single()
        assertEquals("claude-code", back.agent)
        assertEquals(NotificationRequest("t1", "x"), back.request.toRequest(SendKind.Notification))
    }

    @Test
    fun corruptFileStartsFresh() {
        file.writeText("{not json")
        val s = SendStore(file)
        assertTrue(s.recent("d1", SendKind.Notification).isEmpty())
        assertTrue(dir.listDirectoryEntries().any { it.fileName.toString() != "send.json" }, "the unreadable file is kept as a backup")
        s.record("d1", note(1))
        assertTrue(file.exists())
    }
}
