package com.programmersbox.scrcpyviewer.capture.remote

import com.programmersbox.scrcpyviewer.remote.PeerId
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RemoteStoresTest {
    private val dir: File = createTempDirectory("remote-stores").toFile()
    private val a = PeerId("a".repeat(64))
    private val b = PeerId("b".repeat(64))
    private var now = 1L

    @AfterTest fun tearDown() { dir.deleteRecursively() }

    private fun linked() = LinkedComputers(dir, clock = { now })

    @Test fun identityIsStable() {
        val first = IdentityStore(dir).loadOrCreate()
        assertContentEquals(first.bytes, IdentityStore(dir).loadOrCreate().bytes)
        assertContentEquals(first.bytes, IdentityStore(dir).loadOrCreate().bytes)
    }

    @Test fun addFindRemovePersist() {
        val store = linked()
        store.add(a, "Studio MacBook", LinkVia.Usb)
        store.add(b, "Desk PC", LinkVia.Code)
        val expected = listOf(
            LinkedComputer(a, "Studio MacBook", 1, LinkVia.Usb),
            LinkedComputer(b, "Desk PC", 1, LinkVia.Code),
        )
        assertEquals(expected, store.all.value)
        assertEquals(expected, linked().all.value)
        assertEquals(expected[1], store.find(b))
        store.remove(a)
        assertNull(linked().find(a))
        assertEquals(listOf(expected[1]), linked().all.value)
    }

    @Test fun relinkKeepsLinkedAtUpdatesName() {
        val store = linked()
        store.add(a, "Old", LinkVia.Usb)
        now = 2
        store.add(a, "New", LinkVia.Usb)
        assertEquals(listOf(LinkedComputer(a, "New", 1, LinkVia.Usb)), linked().all.value)
    }

    @Test fun writesAreAtomic() {
        linked().add(a, "Studio MacBook", LinkVia.Usb)
        File(dir, "linked.json.tmp").writeText("{\"trunc") // a write that crashed before its rename
        assertEquals(listOf(a), linked().all.value.map { it.id })
    }

    @Test fun corruptFileIsKeptAside() {
        File(dir, "linked.json").writeText("not json") // e.g. a power cut landed the rename before the data
        assertEquals(emptyList(), linked().all.value)
        assertEquals("not json", File(dir, "linked.json.bad").readText(), "kept for recovery, not overwritten")
    }

    @Test fun prefsPersist() {
        assertFalse(RemotePrefs(dir).enabled)
        RemotePrefs(dir).enabled = true
        assertTrue(RemotePrefs(dir).enabled)
    }

    @Test fun oldPrefsLoad() {
        File(dir, "remote.json").writeText("""{"enabled":true}""") // written before the relay fields
        val prefs = RemotePrefs(dir)
        assertTrue(prefs.enabled)
        assertEquals(emptyList(), prefs.relayUrls)
        assertNull(prefs.relaySetBy)
        assertFalse(prefs.adbPaired)
    }

    @Test fun adbPairedPersistsAlongsideTheRest() {
        RemotePrefs(dir).setRelay(listOf("https://r.example"), "Studio MacBook")
        RemotePrefs(dir).adbPaired = true
        val prefs = RemotePrefs(dir)
        assertTrue(prefs.adbPaired)
        assertEquals(listOf("https://r.example"), prefs.relayUrls)
    }

    @Test fun relayPersistsAlongsideEnabled() {
        RemotePrefs(dir).enabled = true
        RemotePrefs(dir).setRelay(listOf("https://r.example"), "Studio MacBook")
        RemotePrefs(dir).enabled = false
        val prefs = RemotePrefs(dir)
        assertFalse(prefs.enabled)
        assertEquals(listOf("https://r.example"), prefs.relayUrls)
        assertEquals("Studio MacBook", prefs.relaySetBy)
    }

    @Test
    fun sharedLinkedComputersIsOnePerDirectory() {
        // The service and the app's Link screen run in one process: a computer linked on screen must reach the
        // service's list at once, or its first dial is refused as not linked.
        val dir = java.nio.file.Files.createTempDirectory("shared").toFile()
        val a = sharedLinkedComputers(dir)
        val b = sharedLinkedComputers(java.io.File(dir.path + "/."))
        kotlin.test.assertSame(a, b)
        a.add(com.programmersbox.scrcpyviewer.remote.PeerId("b".repeat(64)), "Studio", LinkVia.Code)
        kotlin.test.assertEquals(1, b.all.value.size)
    }
}

