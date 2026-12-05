package com.programmersbox.scrcpyviewer.ui.mirror.apps

import com.programmersbox.scrcpyviewer.capture.InstalledPackage
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class InstalledAppsTest {
    @Test
    fun aReadThatThrowsKeepsTheLastListAndReachesNoHandler() = runTest {
        val uncaught = CopyOnWriteArrayList<Throwable>()
        val scope = CoroutineScope(
            SupervisorJob() + StandardTestDispatcher(testScheduler) + CoroutineExceptionHandler { _, e -> uncaught += e },
        )
        var fail = false
        val good = listOf(InstalledPackage("com.a", listOf(10_001), system = false))
        val apps = InstalledApps({ if (fail) throw IllegalStateException("parser broke") else good }, scope, EmptyCoroutineContext)
        apps.load()
        advanceUntilIdle()
        assertEquals(good, apps.list)
        fail = true
        apps.load()
        advanceUntilIdle()
        assertEquals(good, apps.list)
        assertFalse(apps.loading)
        assertTrue(uncaught.isEmpty(), uncaught.toString())
    }
}
