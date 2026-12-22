package com.programmersbox.scrcpyviewer.ui.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** The destinations of the navigation rail. */
@Serializable
sealed interface TopLevelRoute : NavKey {
    @Serializable
    data object Devices : TopLevelRoute

    @Serializable
    data object Presets : TopLevelRoute

    @Serializable
    data object Actions : TopLevelRoute

    /** One command, install, push or quick action on several phones at once. */
    @Serializable
    data object RunMany : TopLevelRoute

    /** Every phone an agent controls, in a window or in the background; on the rail only while agent access is on. */
    @Serializable
    data object Agents : TopLevelRoute

    @Serializable
    data object Reports : TopLevelRoute

    @Serializable
    data object Traces : TopLevelRoute

    /** The saved repros (`.vwrrepro`) in Downloads › Scrcpy Vwr. */
    @Serializable
    data object Repros : TopLevelRoute

    @Serializable
    data object Settings : TopLevelRoute

    companion object {
        /** Rail order. */
        val all: List<TopLevelRoute> get() = listOf(Devices, Presets, Actions, RunMany, Agents, Reports, Traces, Repros, Settings)
    }
}
