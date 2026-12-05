package com.programmersbox.scrcpyviewer.ui.tray.popup

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.bugreport.BugReportJob
import com.programmersbox.scrcpyviewer.bugreport.bugReportSdkTooOld
import com.programmersbox.scrcpyviewer.ui.bugreport.jobProgress
import com.programmersbox.scrcpyviewer.ui.bugreport.shortJobStep
import com.programmersbox.scrcpyviewer.ui.mirror.follow.FollowState

/** What a device row in the menu bar popup shows. */
enum class PopupStatus { Mirroring, Ready, Unauthorized, Offline, Other }

/**
 * [sdk] is the phone's Android SDK, when adb has told it (a phone older than Android 7 can't take a bug report).
 * [ready]: adb lists it as `device` (a mirror can outlive that), so it can take a bug report.
 */
data class PopupDevice(
    val serial: String,
    val title: String,
    val status: PopupStatus,
    val rawState: String,
    val sdk: Int? = null,
    val ready: Boolean = status == PopupStatus.Ready || status == PopupStatus.Mirroring,
) {
    /** The same rule as the device detail and the ⋮ menu (`canTakeBugReport`). */
    val canTakeBugReport: Boolean get() = ready && !bugReportSdkTooOld(sdk)
}

/** A device's bug report in the popup. */
sealed interface PopupBugReport {
    /** One is being taken: its [step] ("Bug report · 42%") and the ring's [progress] (null: not known yet). */
    data class Running(val step: String, val progress: Float?) : PopupBugReport

    /** Why the last one started from the popup failed or was refused, until the next one starts. */
    data class Failed(val message: String) : PopupBugReport
}

/** Each device's report for the popup: a running job (from anywhere) wins over a tray report's [failures]. */
fun popupBugReports(jobs: Map<String, BugReportJob>, failures: Map<String, String>): Map<String, PopupBugReport> =
    failures.mapValues { (_, message) -> PopupBugReport.Failed(message) } +
        jobs.mapValues { (_, job) -> PopupBugReport.Running(shortJobStep(job.state, "Bug report"), jobProgress(job.state)) }

/**
 * The popup's devices: adb's list in order, then open mirrors adb no longer lists (titled by serial). An open mirror
 * is [PopupStatus.Mirroring] whatever adb says about its device, like the native tray menu.
 */
fun popupDevices(devices: List<Device>, mirroring: Set<String>, title: (Device) -> String): List<PopupDevice> {
    val listed = devices.mapTo(HashSet()) { it.serial }
    return devices.map { device ->
        val status = when {
            device.serial in mirroring -> PopupStatus.Mirroring
            device.state == DeviceState.Device -> PopupStatus.Ready
            device.state == DeviceState.Unauthorized -> PopupStatus.Unauthorized
            device.state == DeviceState.Offline -> PopupStatus.Offline
            else -> PopupStatus.Other
        }
        PopupDevice(device.serial, title(device), status, device.rawState, device.info?.sdk, ready = device.state == DeviceState.Device)
    } + mirroring.filter { it !in listed }.map { PopupDevice(it, it, PopupStatus.Mirroring, "", ready = false) }
}

/**
 * The device the popup's stage shows: [current] while it is listed, else [lastFocused] if it is a listed mirror, else
 * the first mirroring device, else the first device. Null with no devices.
 */
fun stageSerial(current: String?, lastFocused: String?, devices: List<PopupDevice>): String? {
    if (current != null && devices.any { it.serial == current }) return current
    val mirrors = devices.filter { it.status == PopupStatus.Mirroring }
    return mirrors.firstOrNull { it.serial == lastFocused }?.serial
        ?: mirrors.firstOrNull()?.serial
        ?: devices.firstOrNull()?.serial
}

/** The popup's "send input" section. */
sealed interface SendPanel {
    data object Hidden : SendPanel

    /** The stage can lead: [targets] are the other mirrors, [selected] its followers; [otherLeader] leads someone else. */
    data class Choose(val targets: List<PopupDevice>, val selected: Set<String>, val otherLeader: String?) : SendPanel

    /** The stage already follows [leader]. */
    data class Following(val leader: String) : SendPanel
}

fun sendPanel(stage: String?, devices: List<PopupDevice>, follow: FollowState): SendPanel {
    val mirrors = devices.filter { it.status == PopupStatus.Mirroring }
    if (stage == null || mirrors.size < 2 || mirrors.none { it.serial == stage }) return SendPanel.Hidden
    val leader = follow.leader
    if (leader != null && leader != stage && stage in follow.followers) {
        return SendPanel.Following(leader)
    }
    val leads = follow.leader == stage
    return SendPanel.Choose(
        targets = mirrors.filter { it.serial != stage },
        selected = if (leads) follow.followers else emptySet(),
        otherLeader = follow.leader.takeIf { !leads },
    )
}

/** The followers to give `InputFollowing.setFollowers(stage, …)` after [target] is toggled. Another leader's link is dropped. */
fun toggledFollowers(stage: String, target: String, follow: FollowState): Set<String> {
    val current = if (follow.leader == stage) follow.followers else emptySet()
    return if (target in current) current - target else current + target
}

/** [follow] without [serial] as a follower; the link ends when none are left. */
fun withoutFollower(serial: String, follow: FollowState): FollowState {
    val rest = follow.followers - serial
    return if (rest.isEmpty()) FollowState() else follow.copy(followers = rest)
}
