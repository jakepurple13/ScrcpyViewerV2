package com.programmersbox.scrcpyviewer.agent

/** The level the old global [ChangeMode] meant. */
fun ChangeMode.toLevel(): ChangeLevel = if (this == ChangeMode.Allow) ChangeLevel.Allow else ChangeLevel.Ask

/**
 * The old `copy(changeMode = m)`: every change tool that is on goes to [m]'s level, and one switched on later
 * ([withSwitch]) starts there too.
 */
fun AgentSettings.mode(m: ChangeMode): AgentSettings = withAllChanges(m.toLevel()).copy(newToolLevel = m.toLevel())
