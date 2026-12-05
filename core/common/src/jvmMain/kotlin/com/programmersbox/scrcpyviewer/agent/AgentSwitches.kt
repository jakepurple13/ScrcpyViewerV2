package com.programmersbox.scrcpyviewer.agent

/** The title phrase of capture's changes: "Let <tool> control capture?" ([NetConfirm.AgentControl.CAPTURE_PHRASE]). */
const val AGENT_CAPTURE_PHRASE = "control capture"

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
    Apps("Apps", AgentTab.Phone),
    Files("Files", AgentTab.Phone),
    Device("Device", AgentTab.Phone),
    QuickActions("Quick actions", AgentTab.Phone),
}

/**
 * One on/off switch for something an agent may do. [id] is the key stored in settings. [promptPhrase] names a Changes
 * switch's change in the Ask me prompt's title ("Let <tool> <phrase> <device>?"); null for the others.
 */
enum class AgentSwitch(
    val id: String,
    val title: String,
    val description: String,
    val kind: SwitchKind,
    val group: AgentGroup,
    val default: Boolean,
    val promptPhrase: String? = null,
) {
    CaptureRead("capture_read", "Read captures", "List, search and open requests; wait for one", SwitchKind.Reads, AgentGroup.Capture, true),
    CaptureControl("capture_control", "Start, stop and pick apps", "Agents watch their own list of apps; yours never changes", SwitchKind.Changes, AgentGroup.Capture, true, AGENT_CAPTURE_PHRASE),
    AllApps("all_apps", "Watch every app", "Capture may switch to the whole phone", SwitchKind.Changes, AgentGroup.Capture, false, AGENT_CAPTURE_PHRASE),
    ClearSave("clear_save", "Clear and save captures", "Clear a window’s list or save it as a HAR file", SwitchKind.PrivateData, AgentGroup.Capture, true),
    Export("export", "Copy as curl or mosquitto_pub", "Turn a request into a command", SwitchKind.Reads, AgentGroup.Capture, true),
    LogcatRead("logcat_read", "Read logcat", "Search the phone's log and wait for a line. Logs can hold tokens.", SwitchKind.Reads, AgentGroup.Logs, true),
    BugReports("bug_reports", "Bug reports", "Take a bug report and read its summary", SwitchKind.Reads, AgentGroup.Logs, true),
    LogcatClear("logcat_clear", "Clear logcat", "Empty the phone's log buffer", SwitchKind.Changes, AgentGroup.Logs, true, "clear the log on"),
    ScreenLayout("ui_tree", "Screen layout", "Read the text, buttons and layout on screen", SwitchKind.Reads, AgentGroup.Screen, true),
    Screenshots("screenshot", "Screenshots", "See what's on the phone's screen", SwitchKind.PrivateData, AgentGroup.Screen, true),
    ScreenRecording("recording", "Screen recording", "Record the phone's screen, in a window or in the background, to your Recordings folder", SwitchKind.PrivateData, AgentGroup.Screen, true),
    Input("input", "Tap, swipe and type", "Tap, swipe, type text and press keys on the phone", SwitchKind.Changes, AgentGroup.Screen, true, "tap and type"),
    Sessions("sessions", "Start and end sessions", "Run a phone in the background or open its mirror window", SwitchKind.Changes, AgentGroup.Screen, true, "start a session on"),
    AppsList("apps_list", "List apps", "See installed apps, versions and permissions", SwitchKind.Reads, AgentGroup.Apps, true),
    AppDatabases("db", "App databases", "Read databases of debuggable apps, or any app on a rooted phone", SwitchKind.PrivateData, AgentGroup.Apps, true),
    AppControl("app_control", "Open, stop and reset apps", "Open and force-stop apps, clear their data, change permissions, open links", SwitchKind.Changes, AgentGroup.Apps, true, "open and stop apps"),
    FilesPull("files_pull", "Copy files from the phone", "List folders and copy files to Downloads/Scrcpy Vwr/agent", SwitchKind.PrivateData, AgentGroup.Files, true),
    FilesPush("files_push", "Copy files to the phone", "Put files from this computer in Download or a debuggable app's folder", SwitchKind.Changes, AgentGroup.Files, true, "copy files to"),
    DeviceState("device_state", "Read device state", "Battery, network, language, display and animation settings", SwitchKind.Reads, AgentGroup.Device, true),
    DeviceSettings("device_settings", "Change device settings", "Dark mode, font size, animations, stay awake, show taps", SwitchKind.Changes, AgentGroup.Device, true, "change settings on"),
    ActionsList("actions_list", "See your quick actions", "List the quick actions you've made", SwitchKind.Reads, AgentGroup.QuickActions, true),
    RunActions("actions_run", "Run quick actions", "Run the quick actions you've made, toggles included", SwitchKind.Changes, AgentGroup.QuickActions, true, "run quick actions on"),
}

/** Whether changes ask the user first or go through. */
enum class ChangeMode { Ask, Allow }

/**
 * Where `start_session` runs a phone: [Ask] has the agent ask the user in its chat; [Window] and [Background] decide
 * for it, whatever it passes. [wire] is what list_devices says.
 */
enum class SessionMode(val wire: String) { Ask("ask"), Window("window"), Background("background") }

fun AgentSettings.isOn(s: AgentSwitch): Boolean = switches[s.id] ?: s.default

fun AgentSettings.withSwitch(s: AgentSwitch, on: Boolean): AgentSettings = copy(switches = switches + (s.id to on))

fun AgentSettings.withGroup(g: AgentGroup, on: Boolean): AgentSettings =
    copy(switches = switches + AgentSwitch.entries.filter { it.group == g }.associate { it.id to on })
