package com.programmersbox.scrcpyviewer.agent

/** What a switch lets an agent do. */
enum class SwitchKind { Reads, PrivateData, Changes }

/** The tabs of Settings › AI that group switches. */
enum class AgentTab(val title: String) {
    Overview("Overview"),
    Phone("Phone"),
    Network("Network"),
    Connection("Connection"),
}

/** A set of switches shown together on one tab. */
enum class AgentGroup(val title: String, val tab: AgentTab) {
    Logs("Logs and bug reports", AgentTab.Phone),
    Capture("Network capture", AgentTab.Network),
    Screen("Screen", AgentTab.Phone),
}

/** One on/off switch for something an agent may do. [id] is the key stored in settings. */
enum class AgentSwitch(
    val id: String,
    val title: String,
    val description: String,
    val kind: SwitchKind,
    val group: AgentGroup,
    val default: Boolean,
) {
    CaptureRead("capture_read", "Read captures", "List, search and open requests; wait for one", SwitchKind.Reads, AgentGroup.Capture, true),
    CaptureControl("capture_control", "Start, stop and pick apps", "Agents watch their own list of apps; yours never changes", SwitchKind.Changes, AgentGroup.Capture, true),
    AllApps("all_apps", "Watch every app", "Capture may switch to the whole phone", SwitchKind.Changes, AgentGroup.Capture, false),
    ClearSave("clear_save", "Clear and save captures", "Clear a window’s list or save it as a HAR file", SwitchKind.PrivateData, AgentGroup.Capture, true),
    Export("export", "Copy as curl or mosquitto_pub", "Turn a request into a command", SwitchKind.Reads, AgentGroup.Capture, true),
    LogcatRead("logcat_read", "Read logcat", "Search the phone's log and wait for a line. Logs can hold tokens.", SwitchKind.Reads, AgentGroup.Logs, true),
    BugReports("bug_reports", "Bug reports", "Take a bug report and read its summary", SwitchKind.Reads, AgentGroup.Logs, true),
    ScreenLayout("screen_layout", "Screen layout", "Read the elements on the phone's screen. Screens can show private text.", SwitchKind.PrivateData, AgentGroup.Screen, true),
}

/** Whether changes ask the user first or go through. */
enum class ChangeMode { Ask, Allow }

fun AgentSettings.isOn(s: AgentSwitch): Boolean = switches[s.id] ?: s.default

fun AgentSettings.withSwitch(s: AgentSwitch, on: Boolean): AgentSettings = copy(switches = switches + (s.id to on))

fun AgentSettings.withGroup(g: AgentGroup, on: Boolean): AgentSettings =
    copy(switches = switches + AgentSwitch.entries.filter { it.group == g }.associate { it.id to on })
