package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.actions.CustomAction
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.BadArgs
import com.programmersbox.scrcpyviewer.bugreport.BugReportJobs
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatItem
import kotlinx.coroutines.flow.Flow
import java.nio.file.Path

/** The adb shell the phone tools run through: a seam so tests answer commands without a phone. */
interface AgentAdb {
    suspend fun shell(serial: String, cmd: String): String

    fun stream(serial: String, cmd: String): Flow<String>
}

class AdbAgentAdb(private val client: AdbClient) : AgentAdb {
    override suspend fun shell(serial: String, cmd: String): String = client.shell(serial, cmd)

    override fun stream(serial: String, cmd: String): Flow<String> = client.shellStream(serial, cmd)
}

/** The lines of a phone's open mirror logcat; null when it has no mirror logcat with lines. */
fun interface LogcatBuffers {
    fun lines(serial: String): List<LogcatItem.Line>?
}

/** What the phone tools read: adb, attached devices, bug report jobs, quick actions, mirror logcat buffers. */
class PhoneDeps(
    val adb: AgentAdb,
    val devices: () -> List<Device>,
    val bugReports: BugReportJobs?,
    val bugReportDir: () -> Path,
    val cacheDir: () -> Path,
    val actions: () -> List<CustomAction>,
    val logcat: LogcatBuffers,
) {
    companion object {
        private const val UNAVAILABLE = "Phone tools aren't available"

        /** No phone tools available: adb refuses, nothing is attached. */
        val None = PhoneDeps(
            adb = object : AgentAdb {
                override suspend fun shell(serial: String, cmd: String): String = throw IllegalStateException(UNAVAILABLE)

                override fun stream(serial: String, cmd: String): Flow<String> = throw IllegalStateException(UNAVAILABLE)
            },
            devices = { emptyList() },
            bugReports = null,
            bugReportDir = { Path.of("") },
            cacheDir = { Path.of("") },
            actions = { emptyList() },
            logcat = LogcatBuffers { null },
        )
    }
}

/**
 * The phone a tool call means: [arg] when given, else the only one with a mirror window ([windows]), else the only
 * attached phone in state Device. Refuses with the attached serials listed when it can't choose, and names the state
 * of a phone that is unauthorized or offline.
 */
fun resolvePhoneSerial(arg: String?, windows: Set<String>, devices: List<Device>): String {
    val serial = arg ?: windows.singleOrNull() ?: run {
        val ready = devices.filter { it.state == DeviceState.Device }
        ready.singleOrNull()?.serial ?: throw BadArgs(
            if (ready.isEmpty()) {
                "No phone is attached and ready. Ask the user to plug one in and allow USB debugging."
            } else {
                "Pass serial: more than one phone is attached (${ready.joinToString { it.serial }}). " +
                    "Call list_devices for details."
            },
        )
    }
    val device = devices.firstOrNull { it.serial == serial }
        ?: throw BadArgs("$serial isn't attached. Call list_devices for the serials.")
    if (device.state != DeviceState.Device) {
        val state = if (device.state == DeviceState.Unauthorized) "unauthorized" else "offline"
        throw BadArgs("$serial is $state. Ask the user to unlock it and allow USB debugging.")
    }
    return serial
}
