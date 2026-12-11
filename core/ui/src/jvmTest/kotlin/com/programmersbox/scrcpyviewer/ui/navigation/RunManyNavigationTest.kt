package com.programmersbox.scrcpyviewer.ui.navigation

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class RunManyNavigationTest {
    @Test
    fun openEmitsRequest() = runTest {
        val nav = RunManyNavigation()
        // Requests aren't replayed: the main window is already collecting when another screen opens Run on many.
        val first = async(start = CoroutineStart.UNDISPATCHED) { nav.requests.first() }
        nav.open(listOf("a", "b"), RunMode.Install)
        assertEquals(RunManyRequest(listOf("a", "b"), RunMode.Install), first.await())
    }

    @Test
    fun openCarriesFile() = runTest {
        val nav = RunManyNavigation()
        val file = Path.of("app.apk")
        val first = async(start = CoroutineStart.UNDISPATCHED) { nav.requests.first() }
        nav.open(listOf("a"), file = file)
        assertEquals(RunManyRequest(listOf("a"), file = file), first.await())
    }

    @Test
    fun everyCollectorGetsEachRequest() = runTest {
        // The main window (to show the screen) and the Run on many view model (to apply it) both listen.
        val nav = RunManyNavigation()
        val window = async(start = CoroutineStart.UNDISPATCHED) { nav.requests.take(2).toList() }
        val viewModel = async(start = CoroutineStart.UNDISPATCHED) { nav.requests.take(2).toList() }
        nav.open(listOf("a"), RunMode.Install)
        nav.open(listOf("b"), RunMode.Push)
        val sent = listOf(RunManyRequest(listOf("a"), RunMode.Install), RunManyRequest(listOf("b"), RunMode.Push))
        assertEquals(sent, window.await())
        assertEquals(sent, viewModel.await())
    }

    @Test
    fun selectingCountFollowsSetter() {
        val nav = RunManyNavigation()
        assertEquals(0, nav.selectingCount.value)
        nav.setSelectingCount(3)
        assertEquals(3, nav.selectingCount.value)
    }
}
