package com.programmersbox.scrcpyviewer.runmany

import com.programmersbox.scrcpyviewer.actions.macros.stepSummary
import com.programmersbox.scrcpyviewer.actions.ActionSource
import com.programmersbox.scrcpyviewer.actions.CommandTemplate
import com.programmersbox.scrcpyviewer.actions.CustomAction
import com.programmersbox.scrcpyviewer.actions.RunOnceAction
import com.programmersbox.scrcpyviewer.actions.StepsAction
import com.programmersbox.scrcpyviewer.actions.ToggleAction
import com.programmersbox.scrcpyviewer.ui.devices.LinkedDevice
import com.programmersbox.scrcpyviewer.ui.mirror.QuickToggle

/** One tile of the Quick action grid: a user's quick action or one of the mirror's built-in toggles. */
sealed interface ActionTile {
    /** The id favorites and recents store; built-ins use `builtin:<toggle>`. */
    val id: String
    val name: String
    val isToggle: Boolean
    val builtIn: Boolean

    data class Custom(val action: CustomAction) : ActionTile {
        override val id: String get() = action.id
        override val name: String get() = action.name
        override val isToggle: Boolean get() = action is ToggleAction
        override val builtIn: Boolean get() = false
    }

    data class BuiltIn(val toggle: QuickToggle) : ActionTile {
        override val id: String get() = "builtin:${toggle.name}"
        override val name: String get() = toggle.label
        override val isToggle: Boolean get() = true
        override val builtIn: Boolean get() = true
    }
}

/** The filter chips above the grid. */
enum class TileFilter(val label: String) {
    All("All"),
    Favorites("Favorites"),
    Recent("Recent"),
    Toggles("Toggles"),
    RunOnce("Run once"),
    Macros("Macros"),
    BuiltIn("Built-in"),
}

/** True for a macro's tile. */
val ActionTile.isMacro: Boolean get() = this is ActionTile.Custom && action is StepsAction

/** The user's [actions] (macros included) in store order, then every built-in toggle. */
fun actionTiles(actions: List<CustomAction>): List<ActionTile> =
    actions.map { ActionTile.Custom(it) } + QuickToggle.entries.map { ActionTile.BuiltIn(it) }

/**
 * The tiles [filter] keeps whose name or command text holds [query] (case-insensitive). Recent lists tiles in
 * [recents] order; every other filter keeps [tiles] order.
 */
fun filterTiles(
    tiles: List<ActionTile>,
    query: String,
    filter: TileFilter,
    favorites: List<String>,
    recents: List<String>,
): List<ActionTile> {
    val kept = when (filter) {
        TileFilter.All -> tiles
        TileFilter.Favorites -> tiles.filter { it.id in favorites }
        TileFilter.Recent -> {
            val byId = tiles.associateBy { it.id }
            recents.mapNotNull { byId[it] }
        }
        TileFilter.Toggles -> tiles.filter { it.isToggle }
        TileFilter.RunOnce -> tiles.filter { !it.isToggle && !it.isMacro }
        TileFilter.Macros -> tiles.filter { it.isMacro }
        TileFilter.BuiltIn -> tiles.filter { it.builtIn }
    }
    val q = query.trim()
    if (q.isEmpty()) return kept
    return kept.filter { tile -> (listOf(tile.name) + tile.commands()).any { it.contains(q, ignoreCase = true) } }
}

/** The text a find matches: a toggle's on and off commands, a run-once action's command, a macro's steps. */
private fun ActionTile.commands(): List<String> = when (this) {
    is ActionTile.BuiltIn -> listOf(toggle.setCommand(true), toggle.setCommand(false))
    is ActionTile.Custom -> when (val a = action) {
        is ToggleAction -> listOf(a.on, a.off)
        is RunOnceAction -> listOf(a.command)
        is StepsAction -> a.steps.map(::stepSummary)
    }
}

/**
 * The run of this tile: a toggle's `on` or `off` command by [on] (ignored for run-once actions), with [values] filled
 * in by [CommandTemplate.substituteForShell], or a macro's steps with [texts] for its text left out. Null when the
 * command can't take the values safely.
 */
fun ActionTile.task(on: Boolean, values: Map<String, String>, texts: Map<Int, String> = emptyMap()): RunTask? {
    val command = when (this) {
        is ActionTile.BuiltIn -> toggle.setCommand(on)
        is ActionTile.Custom -> when (val a = action) {
            is ToggleAction -> if (on) a.on else a.off
            is RunOnceAction -> a.command
            is StepsAction -> return RunTask.Macro(a.name, a.steps, a.timing, texts)
        }
    }
    return CommandTemplate.substituteForShell(command, values)?.let { RunTask.Action(name, it) }
}

/** True when running this tile drops adb over Wi-Fi: Wi-Fi turned off, or Airplane mode turned on. */
fun ActionTile.cutsWifi(on: Boolean): Boolean = this is ActionTile.BuiltIn &&
    (toggle == QuickToggle.WiFi && !on || toggle == QuickToggle.AirplaneMode && on)

/** True when this tile always asks before it runs: a run-once action marked confirm, or an action an agent made. */
fun ActionTile.alwaysConfirm(): Boolean = this is ActionTile.Custom &&
    ((action as? RunOnceAction)?.confirm == true || action.source == ActionSource.Ai)

/** The [phones] connected over Wi-Fi only (no USB link): the ones a Wi-Fi cut disconnects. */
fun wifiOnly(phones: List<LinkedDevice>): List<LinkedDevice> = phones.filter { it.wifi != null && it.usb == null }
