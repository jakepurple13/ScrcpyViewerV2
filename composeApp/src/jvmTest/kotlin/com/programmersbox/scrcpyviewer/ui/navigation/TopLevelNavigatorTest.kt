package com.programmersbox.scrcpyviewer.ui.navigation

import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.SceneStrategyScope
import kotlin.test.Test
import kotlin.test.assertEquals

class TopLevelNavigatorTest {
    private val D = TopLevelRoute.Devices
    private val P = TopLevelRoute.Presets
    private val A = TopLevelRoute.Actions
    private val M = TopLevelRoute.RunMany
    private val G = TopLevelRoute.Agents
    private val R = TopLevelRoute.Reports
    private val T = TopLevelRoute.Traces
    private val X = TopLevelRoute.Repros
    private val S = TopLevelRoute.Settings

    @Test
    fun `starts on Devices with every destination kept below it`() {
        val nav = TopLevelNavigator()
        assertEquals(D, nav.current)
        assertEquals(listOf(P, A, M, G, R, T, X, S, D), nav.backStack.toList())
    }

    @Test
    fun `selecting a tab moves it to the top and keeps the others`() {
        val nav = TopLevelNavigator()
        nav.select(P)
        assertEquals(P, nav.current)
        assertEquals(listOf(A, M, G, R, T, X, S, D, P), nav.backStack.toList())
        nav.select(S)
        assertEquals(listOf(A, M, G, R, T, X, D, P, S), nav.backStack.toList())
        nav.select(D)
        assertEquals(listOf(A, M, G, R, T, X, P, S, D), nav.backStack.toList())
        nav.select(R)
        assertEquals(listOf(A, M, G, T, X, P, S, D, R), nav.backStack.toList())
        nav.select(M)
        assertEquals(listOf(A, G, T, X, P, S, D, R, M), nav.backStack.toList())
    }

    @Test
    fun `reselecting the current tab changes nothing`() {
        val nav = TopLevelNavigator(P)
        val before = nav.backStack.toList()
        nav.select(P)
        nav.select(P)
        assertEquals(before, nav.backStack.toList())
    }

    @Test
    fun `every destination appears exactly once after any switches`() {
        val nav = TopLevelNavigator()
        listOf(S, P, G, M, R, T, X, P, D, S, M, D, R, T, X, G, P).forEach(nav::select)
        assertEquals(TopLevelRoute.all.toSet(), nav.backStack.toSet())
        assertEquals(9, nav.backStack.size)
    }

    @Test
    fun `tab scene shows only the top entry and offers no back`() {
        val entries = listOf(P, S, D).map { route -> NavEntry<TopLevelRoute>(route, contentKey = route) {} }
        val scene = with(TabSceneStrategy<TopLevelRoute>()) { SceneStrategyScope<TopLevelRoute>().calculateScene(entries) }
        assertEquals(listOf<TopLevelRoute>(D), scene.entries.map { it.contentKey })
        assertEquals(emptyList(), scene.previousEntries)
    }

    @Test
    fun `rail order lists every route once, Run on many after Actions, then Agents, Reports, Traces and Repros before Settings`() {
        assertEquals(listOf(D, P, A, M, G, R, T, X, S), TopLevelRoute.all)
    }
}
