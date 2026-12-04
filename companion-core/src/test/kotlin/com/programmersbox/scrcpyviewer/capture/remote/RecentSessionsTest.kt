package com.programmersbox.scrcpyviewer.capture.remote

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class RecentSessionsTest {
    private val dir: File = createTempDirectory("recent-sessions").toFile()

    @AfterTest fun tearDown() { dir.deleteRecursively() }

    @Test fun keepsTheLastTwenty() {
        val store = RecentSessions(dir)
        repeat(25) { store.add(PastSession("PC $it", it.toLong(), it + 1L)) }
        assertEquals(20, store.all.value.size)
        assertEquals(24L, store.all.value.first().start)
        assertEquals(5L, store.all.value.last().start)
        assertEquals(store.all.value, RecentSessions(dir).all.value)
    }

    @Test fun newestFirst() {
        val store = RecentSessions(dir)
        store.add(PastSession("Old", 1, 2))
        store.add(PastSession("New", 3, 4))
        assertEquals(listOf("New", "Old"), store.all.value.map { it.computer })
    }

    @Test fun unreadableFileIsKeptAside() {
        File(dir, "sessions.json").writeText("not json")
        assertEquals(emptyList(), RecentSessions(dir).all.value)
        assertEquals("not json", File(dir, "sessions.json.bad").readText())
    }
}
