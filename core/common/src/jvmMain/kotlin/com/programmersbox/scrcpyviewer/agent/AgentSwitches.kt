package com.programmersbox.scrcpyviewer.agent

/** The title phrase of capture's changes: "Let <tool> control capture?" ([NetConfirm.AgentControl.CAPTURE_PHRASE]). */
const val AGENT_CAPTURE_PHRASE = "control capture"

/** The title phrase of network conditions: "Let <tool> throttle <device>?" (the device is its object, no "on"). */
const val AGENT_THROTTLE_PHRASE = "throttle"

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
    Conditions("Network conditions", AgentTab.Network),
    Screen("Screen", AgentTab.Phone),
    Inspect("Inspect", AgentTab.Phone),
    Apps("Apps", AgentTab.Phone),
    Files("Files", AgentTab.Phone),
    Device("Device", AgentTab.Phone),
    QuickActions("Quick actions", AgentTab.Phone),
    Send("Send", AgentTab.Phone),
    Macros("Macros", AgentTab.Phone),
    Repro("Repro", AgentTab.Phone),
    Emulators("Emulators", AgentTab.Phone),
}

/**
 * One on/off switch for something an agent may do. [id] is the key stored in settings. [promptPhrase] names a Changes
 * switch's change in the Ask me prompt's title ("Let <tool> <phrase> <device>?"), or, for a change with no phone
 * ([AgentGroup.Emulators]), in the refusal after Don't allow; null for the others.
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
    NetworkConditions("network_conditions", "Set network conditions", "Slow the captured apps' traffic down, make it lossy or cut it off", SwitchKind.Changes, AgentGroup.Conditions, true, AGENT_THROTTLE_PHRASE),
    WholePhoneOffline("whole_phone_offline", "Offline for the whole phone", "Turn off the phone's Wi-Fi and mobile data (USB only)", SwitchKind.Changes, AgentGroup.Conditions, false, AGENT_THROTTLE_PHRASE),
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
    CheckAccessibility("check_accessibility", "Check accessibility", "Find unlabeled elements, small touch targets and low-contrast text on the screen", SwitchKind.Reads, AgentGroup.Inspect, true),
    ReadPerformance("performance_stats", "Read performance", "Frame rate, janky frames, CPU and memory of the app in front", SwitchKind.Reads, AgentGroup.Inspect, true),
    AppsList("apps_list", "List apps", "See installed apps, versions and permissions", SwitchKind.Reads, AgentGroup.Apps, true),
    AppDatabases("db", "App databases", "Read databases of debuggable apps, or any app on a rooted phone", SwitchKind.PrivateData, AgentGroup.Apps, true),
    AppControl("app_control", "Open, stop and reset apps", "Open and force-stop apps, clear their data, change permissions, open links", SwitchKind.Changes, AgentGroup.Apps, true, "open and stop apps"),
    FilesPull("files_pull", "Copy files from the phone", "List folders and copy files to Downloads/Scrcpy Vwr/agent", SwitchKind.PrivateData, AgentGroup.Files, true),
    FilesPush("files_push", "Copy files to the phone", "Put files from this computer in Download or a debuggable app's folder", SwitchKind.Changes, AgentGroup.Files, true, "copy files to"),
    DeviceState("device_state", "Read device state", "Battery, network, language, display and animation settings", SwitchKind.Reads, AgentGroup.Device, true),
    DeviceSettings("device_settings", "Change device settings", "Dark mode, font size, animations, stay awake, show taps", SwitchKind.Changes, AgentGroup.Device, true, "change settings on"),
    ActionsList("actions_list", "See your quick actions", "List the quick actions you've made", SwitchKind.Reads, AgentGroup.QuickActions, true),
    PostNotifications("post_notification", "Post notifications", "Post a test notification on the phone (it shows as Shell)", SwitchKind.Changes, AgentGroup.Send, true, "post a notification on"),
    SendBroadcasts("send_broadcast", "Send broadcasts", "Send a broadcast to an app's receiver, with extras. The shell can reach system receivers too.", SwitchKind.Changes, AgentGroup.Send, true, "send a broadcast to"),
    StartActivities("start_activity", "Start activities", "Start an app's activity with an action, data, flags and extras", SwitchKind.Changes, AgentGroup.Send, true, "start an activity on"),
    RunActions("actions_run", "Run quick actions", "Run the quick actions you've made, toggles included", SwitchKind.Changes, AgentGroup.QuickActions, true, "run quick actions on"),
    MacrosList("macros_list", "See macros", "List the macros you've recorded and their steps", SwitchKind.Reads, AgentGroup.Macros, true),
    MacrosPlay("macros_play", "Play macros", "Play the macros you've recorded on a phone", SwitchKind.Changes, AgentGroup.Macros, true, "play macros on"),
    SaveRepros(
        "save_repros", "Save repros", "Save a repro of a phone's mirror window: its screen video, taps, log and requests",
        SwitchKind.Changes, AgentGroup.Repro, true, "save a repro of",
    ),
    EmulatorsList(
        "emulators_list", "See emulators", "List emulators, their state, and the Android versions on this computer or to download",
        SwitchKind.Reads, AgentGroup.Emulators, true,
    ),
    EmulatorsRun(
        "emulators_run", "Start and stop emulators", "Start an emulator without its own window, or stop one",
        SwitchKind.Changes, AgentGroup.Emulators, true, "start and stop emulators",
    ),
    EmulatorsCreate(
        "emulators_create", "Create emulators", "Create a phone, tablet, watch or TV, and download the Android version it needs",
        SwitchKind.Changes, AgentGroup.Emulators, true, "create emulators",
    ),
    EmulatorsDelete(
        "emulators_delete", "Delete emulators", "Delete an emulator with its data. Asks every time, also on Allow",
        SwitchKind.Changes, AgentGroup.Emulators, false, "delete emulators",
    ),
}

/**
 * The old global "Ask me / Allow" for every change; read only to migrate old settings files
 * ([AgentSettings.changeMode]).
 */
enum class ChangeMode { Ask, Allow }

/** What an agent may do with one change tool: nothing, ask the user first, or go ahead. */
enum class ChangeLevel { Off, Ask, Allow }

/**
 * A Changes switch's level on a new install (null for the other kinds): Allow, but Ask for apps (it can erase an app's
 * data), for broadcasts (the shell reaches system receivers), for repros (the file holds the screen video and the
 * log) and for creating emulators (it can download gigabytes); Off for Watch every app (it reaches past the apps the
 * user picked), for Offline on the whole phone (it turns off the phone's radios) and for deleting emulators.
 */
val AgentSwitch.defaultLevel: ChangeLevel?
    get() = when {
        kind != SwitchKind.Changes -> null
        this == AgentSwitch.AllApps || this == AgentSwitch.WholePhoneOffline || this == AgentSwitch.EmulatorsDelete -> ChangeLevel.Off
        // A repro holds the screen video and the log: the user sees each one first.
        this == AgentSwitch.AppControl || this == AgentSwitch.SendBroadcasts || this == AgentSwitch.SaveRepros ||
            this == AgentSwitch.EmulatorsCreate -> ChangeLevel.Ask
        else -> ChangeLevel.Allow
    }

private val AgentSwitch.isChange: Boolean get() = kind == SwitchKind.Changes

/** A change tool's level: its stored one, else its default with Allow meaning [AgentSettings.newToolLevel]. */
fun AgentSettings.level(s: AgentSwitch): ChangeLevel {
    require(s.isChange) { "${s.id} isn't a Changes switch" }
    changeLevels[s.id]?.let { return it }
    val d = requireNotNull(s.defaultLevel)
    return when {
        d == ChangeLevel.Allow -> newToolLevel
        // An install whose new tools start Off gets these Off too: Ask would give more than any new tool gets.
        (s == AgentSwitch.SendBroadcasts || s == AgentSwitch.EmulatorsCreate) && newToolLevel == ChangeLevel.Off -> ChangeLevel.Off
        else -> d
    }
}

fun AgentSettings.withLevel(s: AgentSwitch, l: ChangeLevel): AgentSettings {
    require(s.isChange) { "${s.id} isn't a Changes switch" }
    return copy(changeLevels = changeLevels + (s.id to l))
}

/**
 * Every change tool that isn't Off goes to [l] (Overview's All ask and All allow); [AgentSettings.newToolLevel]
 * stays.
 */
fun AgentSettings.withAllChanges(l: ChangeLevel): AgentSettings =
    copy(changeLevels = changeLevels + AgentSwitch.entries.filter { it.isChange && level(it) != ChangeLevel.Off }.associate { it.id to l })

/** Every change tool, Off ones included, at [l]. */
fun AgentSettings.allLevels(l: ChangeLevel): AgentSettings =
    copy(changeLevels = changeLevels + AgentSwitch.entries.filter { it.isChange }.associate { it.id to l })

/**
 * Where `start_session` runs a phone: [Ask] has the agent ask the user in its chat; [Window] and [Background] decide
 * for it, whatever it passes. [wire] is what list_devices says.
 */
enum class SessionMode(val wire: String) { Ask("ask"), Window("window"), Background("background") }

/** A read switch is on, or a change tool isn't Off. */
fun AgentSettings.isOn(s: AgentSwitch): Boolean = if (s.isChange) level(s) != ChangeLevel.Off else switches[s.id] ?: s.default

/**
 * On for a change tool that is Off gives it its default ([AgentSettings.newToolLevel] for an Allow default, Ask for an
 * Off one), never more; Ask or Allow stay as they are. Off is Off.
 */
fun AgentSettings.withSwitch(s: AgentSwitch, on: Boolean): AgentSettings = when {
    !s.isChange -> copy(switches = switches + (s.id to on))
    !on -> withLevel(s, ChangeLevel.Off)
    level(s) != ChangeLevel.Off -> this
    else -> withLevel(
        s,
        when (s.defaultLevel) {
            ChangeLevel.Allow -> newToolLevel
            else -> ChangeLevel.Ask
        },
    )
}

fun AgentSettings.withGroup(g: AgentGroup, on: Boolean): AgentSettings =
    AgentSwitch.entries.filter { it.group == g }.fold(this) { a, s -> a.withSwitch(s, on) }
