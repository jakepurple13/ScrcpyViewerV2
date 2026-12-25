package com.programmersbox.scrcpyviewer.agent.tools

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.actions.CustomAction
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.BadArgs
import com.programmersbox.scrcpyviewer.bugreport.BugReportJobs
import com.programmersbox.scrcpyviewer.database.DeviceDatabases
import com.programmersbox.scrcpyviewer.inspect.ScreenDumper
import com.programmersbox.scrcpyviewer.inspect.UiAutomatorDumper
import com.programmersbox.scrcpyviewer.database.RootProbe
import com.programmersbox.scrcpyviewer.database.SuStyle
import com.programmersbox.scrcpyviewer.emulator.EmulatorControl
import com.programmersbox.scrcpyviewer.files.adbErrorLine
import com.programmersbox.scrcpyviewer.files.pullArgs
import com.programmersbox.scrcpyviewer.files.pushArgs
import com.programmersbox.scrcpyviewer.media.RecordResult
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.RecordingInfo
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import java.nio.file.Path

/** The adb shell the phone tools run through: a seam so tests answer commands without a phone. */
interface AgentAdb {
    suspend fun shell(serial: String, cmd: String): String

    fun stream(serial: String, cmd: String): Flow<String>

    /** `exec:<cmd>`: the output byte for byte (a PNG from `screencap -p`, a file read with `cat`). */
    suspend fun execOut(serial: String, cmd: String): ByteArray

    /** `adb pull [source] [target]`: null on success, else adb's error line. */
    suspend fun pull(serial: String, source: String, target: Path): String?

    /** `adb push [local] [target]`: null on success, else adb's error line. */
    suspend fun push(serial: String, local: Path, target: String): String?
}

class AdbAgentAdb(private val client: AdbClient) : AgentAdb {
    override suspend fun shell(serial: String, cmd: String): String = client.shell(serial, cmd)

    override fun stream(serial: String, cmd: String): Flow<String> = client.shellStream(serial, cmd)

    override suspend fun execOut(serial: String, cmd: String): ByteArray = client.execOut(serial, cmd)

    override suspend fun pull(serial: String, source: String, target: Path): String? {
        val result = client.exec(*pullArgs(serial, source, target).toTypedArray())
        return if (result.exitCode == 0) null else adbErrorLine(result)
    }

    override suspend fun push(serial: String, local: Path, target: String): String? {
        val result = client.exec(*pushArgs(serial, local, target).toTypedArray())
        return if (result.exitCode == 0) null else adbErrorLine(result)
    }
}

/** What the phone tools read: adb, attached devices, bug report jobs, quick actions, mirror logcat buffers. */
class PhoneDeps(
    val adb: AgentAdb,
    val devices: () -> List<Device>,
    val bugReports: BugReportJobs?,
    val bugReportDir: () -> Path,
    /** The bug report summaries' cache: each entry is one report's folder, pruned to the newest two. */
    val cacheDir: () -> Path,
    val actions: () -> List<CustomAction>,
    val logcat: LogcatBuffers,
    /** The mirror windows: screenshots of the shown frame and screen recording. */
    val mirror: AgentMirror = NoMirror,
    /** `Settings.captureDir`: where recordings go. */
    val captureDir: () -> Path = { Path.of("") },
    /** `~/Downloads/Scrcpy Vwr/agent`: the only place files the agent pulls land. */
    val agentDownloads: () -> Path = { Path.of("") },
    val databases: (serial: String) -> DeviceDatabases = { throw IllegalStateException(UNAVAILABLE) },
    val rootProbe: (serial: String) -> RootProbe = { throw IllegalStateException(UNAVAILABLE) },
    /** How `su` takes a command when the user granted root in the phone's mirror window Data tab; else null. */
    val grantedRoot: (serial: String) -> SuStyle? = { null },
    /** The app's screen reader, live when the companion's service is on; null reads with `uiautomator dump`. */
    val dumper: ScreenDumper? = null,
    /**
     * `db_query`'s private copies of app databases: kept apart from [cacheDir], whose pruning would delete them, and
     * swept at app start and when the agent server stops ([sweepAgentDbCache]).
     */
    val dbCacheDir: () -> Path = { cacheDir().resolveSibling(DB_CACHE) },
    /**
     * `push_file`'s temp copies of content the agent sends, each deleted once pushed: kept apart from [cacheDir], whose
     * pruning could delete one mid-push.
     */
    val pushCacheDir: () -> Path = { cacheDir().resolveSibling(PUSH_CACHE) },
    /** The user's home folder: the only place `push_file` copies computer files from. */
    val home: () -> Path = { Path.of(System.getProperty("user.home")) },
    /** How long `db_query` lets one statement run before stopping it. */
    val dbQueryTimeoutMs: Long = 10_000,
    /** The Send tab's recent sends: what agents send lands there too, marked with the agent. */
    val sends: com.programmersbox.scrcpyviewer.send.SendStore? = null,
    /** Where `check_accessibility` leaves its issues for the phone's Inspect tab ("Checked by <agent>"). */
    val inspectFindings: com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectFindings =
        com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectFindings(),
    /** Saves repros for `save_repro`, from the phone's mirror window; null where repros can't be saved. */
    val repros: com.programmersbox.scrcpyviewer.repro.auto.ReproSaves? = null,
    /** Plays macros for `play_macro`; null where macros can't play. */
    val macros: com.programmersbox.scrcpyviewer.actions.macros.MacroRunner? = null,
    /** What the emulator tools do and list; null where there are none. */
    val emulators: EmulatorControl? = null,
) {
    companion object {
        internal const val UNAVAILABLE = "Phone tools aren't available"

        /** [dbCacheDir]'s folder name, beside the agent cache in the app's data folder. */
        const val DB_CACHE = "agent-db-cache"

        /** [pushCacheDir]'s folder name, beside the agent cache in the app's data folder. */
        const val PUSH_CACHE = "agent-push-cache"

        /** No phone tools available: adb refuses, nothing is attached. */
        val None = PhoneDeps(
            adb = object : AgentAdb {
                override suspend fun shell(serial: String, cmd: String): String = throw IllegalStateException(UNAVAILABLE)

                override fun stream(serial: String, cmd: String): Flow<String> = throw IllegalStateException(UNAVAILABLE)

                override suspend fun execOut(serial: String, cmd: String): ByteArray = throw IllegalStateException(UNAVAILABLE)

                override suspend fun pull(serial: String, source: String, target: Path): String? = throw IllegalStateException(UNAVAILABLE)

                override suspend fun push(serial: String, local: Path, target: String): String? = throw IllegalStateException(UNAVAILABLE)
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

/** No mirror windows: nothing is open, nothing records. */
internal object NoMirror : AgentMirror {
    override fun isOpen(serial: String) = false

    override fun latestFrame(serial: String): ImageBitmap? = null

    override fun recording(serial: String): RecordingInfo? = null

    override fun startRecording(serial: String, file: Path) = throw IllegalStateException(PhoneDeps.UNAVAILABLE)

    override fun stopRecording(serial: String) = Unit

    override fun results(serial: String): Flow<RecordResult> = emptyFlow()

    override fun model(serial: String): String? = null

    override fun send(serial: String, msg: ControlMessage, by: com.programmersbox.scrcpyviewer.scrcpy.InputSender): Boolean = false

    override fun frameSize(serial: String): IntSize? = null

    override fun showTap(serial: String, devicePoint: Offset) = Unit
}

/** How agent tools read the screen: the app's dumper, else `uiautomator dump` over [PhoneDeps.adb]. */
internal fun PhoneDeps.screenDumper(): ScreenDumper = dumper ?: UiAutomatorDumper { s, cmd -> adb.shell(s, cmd) }
