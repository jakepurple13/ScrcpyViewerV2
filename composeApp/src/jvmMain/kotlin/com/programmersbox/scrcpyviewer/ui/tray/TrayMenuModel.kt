package com.programmersbox.scrcpyviewer.ui.tray

import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.ArrangeLayout
import dev.nucleusframework.tray.menu.TrayMenuBuilder

/** What a tray menu or tray popup item does. */
sealed interface TrayAction {
    data object Mirror : TrayAction
    data object Focus : TrayAction
    data object OpenMain : TrayAction
    data object Settings : TrayAction
    data object Quit : TrayAction

    /** Switches the style from Custom to Material (a skin with unreadable text can't trap the user). */
    data object UseMaterialLook : TrayAction

    /** Opens the menu bar popup (the tray handles it; Linux menu only). */
    data object ShowPopup : TrayAction

    /** Arranges the mirror windows in [layout]; Focus puts the most recently focused mirror window in the large area. */
    data class Arrange(val layout: ArrangeLayout) : TrayAction

    /** Turns Keep tiled [on] or off. */
    data class KeepTiled(val on: Boolean) : TrayAction

    /** Takes a bug report on [serial] (the popup's bug button); works with the main window closed. */
    data class TakeBugReport(val serial: String) : TrayAction
}

/** One row of the tray menu. Plain data, so equal inputs give equal menus. */
sealed interface TrayRow {
    data object Divider : TrayRow
    data class Command(val label: String, val action: TrayAction, val enabled: Boolean = true) : TrayRow
}

/**
 * The tray icon's right-click menu. Fixed, so the native menu is only rebuilt when the icon or tooltip changes; devices
 * live in the popup. Under the Custom style ([customLook]) "Use Material look" is the way out of an unreadable skin. On Linux "Show devices…" comes first, since some desktops never deliver the icon's left-click.
 */
fun fixedTrayMenu(linux: Boolean = Os.isLinux, customLook: Boolean = false): List<TrayRow> = buildList {
    if (linux) add(TrayRow.Command("Show devices…", TrayAction.ShowPopup))
    add(TrayRow.Command("Open Scrcpy Vwr", TrayAction.OpenMain))
    add(TrayRow.Command("Settings…", TrayAction.Settings))
    if (customLook) add(TrayRow.Command("Use Material look", TrayAction.UseMaterialLook))
    add(TrayRow.Divider)
    add(TrayRow.Command("Quit Scrcpy Vwr", TrayAction.Quit))
}

/** Writes [rows] into the native menu. Disabled rows stay visible. No item icons. */
fun TrayMenuBuilder.render(rows: List<TrayRow>, onAction: (TrayAction) -> Unit) {
    rows.forEach { row ->
        when (row) {
            TrayRow.Divider -> Divider()
            is TrayRow.Command ->
                if (!row.enabled) Item(label = row.label, isEnabled = false)
                else Item(label = row.label) { onAction(row.action) }
        }
    }
}
