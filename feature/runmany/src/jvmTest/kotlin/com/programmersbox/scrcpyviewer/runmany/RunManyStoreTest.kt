package com.programmersbox.scrcpyviewer.runmany

import com.programmersbox.scrcpyviewer.ui.navigation.RunMode
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RunManyStoreTest {
    private val file = Files.createTempDirectory("runmany").resolve("run-many.json")
    private val store = RunManyStore(file)

    @Test
    fun historyKeepsEightDistinctNewestFirst() {
        repeat(10) { store.remember(RunMode.Shell, "c$it") }
        store.remember(RunMode.Shell, "c5")
        assertEquals(listOf("c5", "c9", "c8", "c7", "c6", "c4", "c3", "c2"), store.data.value.shellHistory)
    }

    @Test
    fun adbHistorySeparate() {
        store.remember(RunMode.Adb, "root")
        assertEquals(listOf("root"), store.data.value.adbHistory)
        assertTrue(store.data.value.shellHistory.isEmpty())
    }

    @Test
    fun favoritesToggle() {
        store.toggleFavorite("a")
        store.toggleFavorite("builtin:WiFi")
        store.toggleFavorite("a")
        assertEquals(listOf("builtin:WiFi"), store.data.value.favoriteActions)
    }

    @Test
    fun dropMissingKeepsBuiltIns() {
        store.ranAction("gone")
        store.ranAction("builtin:DarkMode")
        store.dropMissing(emptySet())
        assertEquals(listOf("builtin:DarkMode"), store.data.value.recentActions)
    }

    @Test
    fun survivesReload() {
        store.setLastMode(RunMode.Push)
        assertEquals(RunMode.Push, RunManyStore(file).data.value.lastMode)
    }

    @Test
    fun corruptFileStartsEmpty() {
        Files.writeString(file, "{nope")
        assertEquals(RunManyData(), RunManyStore(file).data.value)
    }
}
