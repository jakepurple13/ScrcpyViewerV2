package com.programmersbox.scrcpyviewer.ui.devices

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.ShellRunner
import com.programmersbox.scrcpyviewer.capture.CompanionEdition
import com.programmersbox.scrcpyviewer.capture.CompanionInstaller
import com.programmersbox.scrcpyviewer.capture.CompanionStatus
import com.programmersbox.scrcpyviewer.capture.InstallResult
import com.programmersbox.scrcpyviewer.capture.detectEdition
import com.programmersbox.scrcpyviewer.remote.SetupProgress
import com.programmersbox.scrcpyviewer.remote.setupKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The word the card uses for a device: "phone", "tablet" or "watch". */
enum class KindWord(val word: String) { Phone("phone"), Tablet("tablet"), Watch("watch") }

/** What the card knows about one device's companion: the edition it should get, its kind, and what is installed. */
data class CompanionInfo(
    val detected: CompanionEdition,
    val kind: KindWord,
    /** The installed edition; null when the companion is missing. */
    val edition: CompanionEdition?,
    val status: CompanionStatus,
)

/** The card's Remote access row. */
sealed interface RemoteRow {
    /** An emulator: no remote access. */
    data object None : RemoteRow

    /** Not linked: "Set up remote access". */
    data object Available : RemoteRow

    /** A setup running, or one that failed (with Try again). */
    data class SettingUp(val progress: SetupProgress) : RemoteRow

    /** On; [unplugged] when the selected link is the remote one. */
    data class On(val unplugged: Boolean) : RemoteRow

    /** Turned off; it turns back on over a cable or Wireless Debugging ([canTurnOn]). */
    data class Off(val canTurnOn: Boolean) : RemoteRow
}

/** What the Scrcpy Vwr Companion card shows (spec 5.2, mockup "Desktop"). */
sealed interface CompanionCardState {
    data object Loading : CompanionCardState

    /** The device didn't answer when its companion was read: the card says so and offers Check again. */
    data object Unreadable : CompanionCardState
    data class NotInstalled(val detected: CompanionEdition, val kind: KindWord) : CompanionCardState
    data class Installing(val edition: CompanionEdition, val kind: KindWord) : CompanionCardState
    data class Installed(val info: CompanionInfo, val remote: RemoteRow) : CompanionCardState
}

/**
 * The card for [device] (null hides it: nothing selected, or a device that isn't ready). [infos], [installing],
 * [progress], [linked] and [failed] (devices whose last read failed) are keyed by the device's hardware serial
 * ([setupKey]).
 */
internal fun companionCard(
    device: Device?,
    devices: List<Device>,
    infos: Map<String, CompanionInfo>,
    installing: Map<String, CompanionEdition>,
    progress: Map<String, SetupProgress>,
    linked: Map<String, Boolean>,
    failed: Set<String> = emptySet(),
): CompanionCardState? {
    if (device == null || device.state != DeviceState.Device) return null
    val key = device.setupKey()
    val info = infos[key]
    installing[key]?.let { return CompanionCardState.Installing(it, info?.kind ?: KindWord.Phone) }
    info ?: return if (key in failed) CompanionCardState.Unreadable else CompanionCardState.Loading
    if (info.status == CompanionStatus.Missing) return CompanionCardState.NotInstalled(info.detected, info.kind)
    val link = linkOf(device.serial, devices)
    val remoteOnly = device.remote != null && link?.usb == null && link?.wifi == null
    val p = progress[key]
    val remote = when {
        isEmulatorSerial(device.serial) -> RemoteRow.None
        p is SetupProgress.Running || p is SetupProgress.Failed -> RemoteRow.SettingUp(p)
        linked[key] == true -> RemoteRow.On(unplugged = remoteOnly)
        linked[key] == false -> RemoteRow.Off(canTurnOn = !remoteOnly)
        else -> RemoteRow.Available
    }
    return CompanionCardState.Installed(info, remote)
}

private val PhysicalSize = Regex("""size: (\d+)x(\d+)""")
private val Density = Regex("""density: (\d+)""")

/** The device kind from `wm size` and `wm density` (the last, overriding, line wins): a tablet from 600 dp. */
internal fun kindFromWm(size: String, density: String, watch: Boolean = false): KindWord {
    if (watch) return KindWord.Watch
    val (w, h) = PhysicalSize.findAll(size).lastOrNull()?.destructured?.let { (a, b) -> a.toInt() to b.toInt() } ?: return KindWord.Phone
    val dpi = Density.findAll(density).lastOrNull()?.groupValues?.get(1)?.toInt()?.takeIf { it > 0 } ?: return KindWord.Phone
    return if (minOf(w, h) * 160 / dpi >= 600) KindWord.Tablet else KindWord.Phone
}

/** Loads and installs the companion for the card, keyed by hardware serial; app-wide, so it survives the screen. */
interface CompanionCards {
    val infos: StateFlow<Map<String, CompanionInfo>>
    val installing: StateFlow<Map<String, CompanionEdition>>

    /** Devices whose last read failed (the device didn't answer); cleared by the next good read. */
    val failed: StateFlow<Set<String>>

    /** Reads [device]'s companion once (again with [force]). */
    fun load(device: Device, force: Boolean = false)

    /** Installs [edition] on [device] and reloads it; the snackbar text. */
    suspend fun install(device: Device, edition: CompanionEdition): String

    /** No companion (tests). */
    object None : CompanionCards {
        override val infos: StateFlow<Map<String, CompanionInfo>> = MutableStateFlow(emptyMap())
        override val installing: StateFlow<Map<String, CompanionEdition>> = MutableStateFlow(emptyMap())
        override val failed: StateFlow<Set<String>> = MutableStateFlow(emptySet())
        override fun load(device: Device, force: Boolean) = Unit
        override suspend fun install(device: Device, edition: CompanionEdition) = ""
    }
}

class AppCompanionCards(
    private val installerFor: (Device) -> CompanionInstaller,
    private val runnerFor: (Device) -> ShellRunner,
    private val scope: CoroutineScope,
) : CompanionCards {
    private val _infos = MutableStateFlow<Map<String, CompanionInfo>>(emptyMap())
    override val infos: StateFlow<Map<String, CompanionInfo>> = _infos.asStateFlow()
    private val _installing = MutableStateFlow<Map<String, CompanionEdition>>(emptyMap())
    override val installing: StateFlow<Map<String, CompanionEdition>> = _installing.asStateFlow()
    private val loading = MutableStateFlow<Set<String>>(emptySet())
    private val _failed = MutableStateFlow<Set<String>>(emptySet())
    override val failed: StateFlow<Set<String>> = _failed.asStateFlow()

    override fun load(device: Device, force: Boolean) {
        val key = device.setupKey()
        if (!force && key in _infos.value) return
        var started = false
        loading.update { if (key in it) it else { started = true; it + key } }
        if (!started) return
        scope.launch {
            try {
                store(key, read(device))
            } finally {
                loading.update { it - key }
            }
        }
    }

    /** Keeps a good read, or marks [key] failed (keeping what an earlier read showed). */
    private fun store(key: String, info: CompanionInfo?) {
        if (info == null) {
            _failed.update { it + key }
        } else {
            _infos.update { it + (key to info) }
            _failed.update { it - key }
        }
    }

    private suspend fun read(device: Device): CompanionInfo? = withContext(Dispatchers.IO) {
        try {
            val runner = runnerFor(device)
            val installer = installerFor(device)
            val detected = detectEdition(runner)
            val status = installer.status()
            val edition = if (status == CompanionStatus.Missing) null else installer.installedEdition()
            val kind = kindFromWm(
                runCatching { runner.run("wm size").output }.getOrDefault(""),
                runCatching { runner.run("wm density").output }.getOrDefault(""),
                watch = detected == CompanionEdition.Wear,
            )
            CompanionInfo(detected, kind, edition, status)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun install(device: Device, edition: CompanionEdition): String {
        val key = device.setupKey()
        _installing.update { it + (key to edition) }
        try {
            val result = withContext(Dispatchers.IO) { installerFor(device).install(edition) }
            store(key, read(device))
            return when (result) {
                InstallResult.Ok -> "Installed the ${edition.label} companion."
                InstallResult.SignatureMismatch ->
                    "The companion on the device was signed with another key. Uninstall it on the device, then install again."
                is InstallResult.Failed -> "Couldn't install the companion: ${result.msg}"
            }
        } finally {
            _installing.update { it - key }
        }
    }
}
