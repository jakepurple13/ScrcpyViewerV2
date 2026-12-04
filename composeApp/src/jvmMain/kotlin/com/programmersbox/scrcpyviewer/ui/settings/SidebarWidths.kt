package com.programmersbox.scrcpyviewer.ui.settings

import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp

/**
 * The category sidebar's width in a [windowWidth] window: 200 dp from 840 dp; across 480–840 dp it narrows with the
 * window from 200 to 136 dp; below 480 dp it is the 64 dp column of icons.
 */
fun settingsSidebarWidth(windowWidth: Dp): Dp = when {
    windowWidth >= SidebarFullWindow -> SidebarFullWidth
    settingsSidebarIcons(windowWidth) -> SidebarIconsWidth
    else -> lerp(SidebarNarrowestListWidth, SidebarFullWidth, (windowWidth - SidebarListMinWindow) / (SidebarFullWindow - SidebarListMinWindow))
}

/** Whether the sidebar is a column of category icons in a [windowWidth] window (else the named list). */
fun settingsSidebarIcons(windowWidth: Dp): Boolean = windowWidth < SidebarListMinWindow

/** The list form's narrowest width (from a 480 dp window). */
internal val SidebarNarrowestListWidth = 136.dp

/** The icons column's width. */
internal val SidebarIconsWidth = 64.dp

private val SidebarFullWindow = 840.dp

val SidebarListMinWindow = 480.dp

private val SidebarFullWidth = 200.dp
