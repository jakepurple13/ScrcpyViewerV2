package com.programmersbox.scrcpyviewer.ui.navigation

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ShowSettingsTest {
    @Test
    fun showSettingsAsksForTheCategoryUntilTaken() = runBlocking {
        val r = MainWindowRequests()
        val shown = async(start = CoroutineStart.UNDISPATCHED) { r.requests.first() }
        r.showSettings("Repro")
        assertEquals(TopLevelRoute.Settings, shown.await().route)
        assertEquals("Repro", r.settingsCategory.value)
        r.settingsCategoryTaken()
        assertNull(r.settingsCategory.value)
    }
}
