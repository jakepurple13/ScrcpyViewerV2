package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.programmersbox.scrcpyviewer.actions.ToggleAction
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.ShellRunner
import java.io.IOException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/** The built-in toggles' states and the custom toggles' states by action id, from one batched read. */
data class ToggleStates(val builtIn: Map<QuickToggle, Boolean?>, val custom: Map<String, Boolean?>)

/** `adb shell` commands of the quick actions sheet for one device. */
open class DeviceQuickActions(
    private val adb: AdbClient,
    private val serial: String,
    private val readTimeoutMs: Long = ShellRunner.BUFFERED_TIMEOUT_MS,
) {
    /** Every [QuickToggle]'s state, read in one shell call; null for a setting that could not be read. */
    open suspend fun read(): Map<QuickToggle, Boolean?> = parse(adb.shell(serial, batch(emptyList())), emptyList()).builtIn

    /**
     * The built-ins plus every [custom] toggle that has a read command, in the same shell call. A custom toggle is on
     * when its [ToggleAction.onWhen] matches its output; null without a match rule or when its part is missing.
     * A user's read command may never end (`logcat`), so this call runs on the cancellable stream with the buffered
     * 30 s overall limit and throws [IOException] when it is reached: the read fails and the device command stops.
     */
    open suspend fun read(custom: List<ToggleAction>): ToggleStates {
        val readable = custom.filter { it.read != null }
        if (readable.isEmpty()) return ToggleStates(read(), emptyMap())
        val out = StringBuilder()
        try {
            withTimeout(readTimeoutMs) { adb.shellStream(serial, batch(readable)).collect { out.append(it) } }
        } catch (e: TimeoutCancellationException) {
            throw IOException("Reading the toggles timed out")
        }
        return parse(out.toString(), readable)
    }

    // Newlines, not `;`: a trailing `#comment` in a custom read command cannot swallow the commands after it.
    private fun batch(readable: List<ToggleAction>): String =
        (QuickToggle.entries.map { it.readCommand } + readable.map { it.read!! }).joinToString("\necho $SEPARATOR\n")

    private fun parse(output: String, readable: List<ToggleAction>): ToggleStates {
        val parts = output.split(SEPARATOR)
        val builtIn = QuickToggle.entries.withIndex().associate { (i, t) -> t to parts.getOrNull(i)?.let(t::parse) }
        val states = readable.withIndex().associate { (i, a) ->
            a.id to parts.getOrNull(QuickToggle.entries.size + i)?.let { out -> a.onWhen?.matches(out) }
        }
        return ToggleStates(builtIn, states)
    }

    /** Turns [toggle] on or off; throws [IOException] with the device's output when the command fails. */
    open suspend fun set(toggle: QuickToggle, on: Boolean) {
        runChecked(toggle.setCommand(on))
    }

    /** Opens Settings › Developer options on the device. */
    open suspend fun openDeveloperOptions() {
        val out = runChecked("am start -a android.settings.APPLICATION_DEVELOPMENT_SETTINGS")
        // Older `am` reports an unresolved intent on stdout with exit code 0.
        if ("Error" in out) throw IOException(out.lineSequence().first { "Error" in it }.trim())
    }

    /** Installed package names, sorted; third-party only unless [includeSystem]. */
    open suspend fun packages(includeSystem: Boolean): List<String> =
        adb.shell(serial, if (includeSystem) "pm list packages" else "pm list packages -3").lineSequence()
            .map { it.trim().removePrefix("package:") }.filter { it.isNotEmpty() }.distinct().sorted().toList()

    open suspend fun reboot() {
        val result = adb.execWithTimeout(REBOOT_TIMEOUT_MS, "-s", serial, "reboot")
            ?: throw IOException("adb reboot timed out")
        if (result.exitCode != 0) throw IOException((result.stderr + result.stdout).trim().ifEmpty { "adb reboot failed" })
    }

    /** Runs [cmd] and returns its output; the legacy shell service drops the exit code, so it is echoed after it. */
    private suspend fun runChecked(cmd: String): String {
        val out = adb.shell(serial, "$cmd; echo $EXIT_MARKER$?")
        val text = out.substringBeforeLast(EXIT_MARKER).trim()
        val code = out.substringAfterLast(EXIT_MARKER, "").trim().toIntOrNull()
        if (code != 0) throw IOException(text.lineSequence().lastOrNull { it.isNotBlank() } ?: "exit code ${code ?: "unknown"}")
        return text
    }

    companion object {
        private const val SEPARATOR = "__scrcpyviewer_sep__"
        private const val EXIT_MARKER = "__scrcpyviewer_exit="
        private const val REBOOT_TIMEOUT_MS = 15_000L
    }
}

/** Device settings the quick actions sheet switches on and off over `adb shell`. */
enum class QuickToggle(val label: String, val readCommand: String) {
    DarkMode("Dark mode", "cmd uimode night"),
    WiFi("Wi-Fi", "settings get global wifi_on"),
    AirplaneMode("Airplane mode", "settings get global airplane_mode_on"),
    ShowTaps("Show taps", "settings get system show_touches"),
    AutoRotate("Auto-rotate", "settings get system accelerometer_rotation");

    fun setCommand(on: Boolean): String = when (this) {
        DarkMode -> "cmd uimode night ${if (on) "yes" else "no"}"
        WiFi -> "svc wifi ${if (on) "enable" else "disable"}"
        AirplaneMode -> "cmd connectivity airplane-mode ${if (on) "enable" else "disable"}"
        ShowTaps -> "settings put system show_touches ${if (on) 1 else 0}"
        AutoRotate -> "settings put system accelerometer_rotation ${if (on) 1 else 0}"
    }

    /** The setting's state from the output of [readCommand]; null when the output is not understood. */
    fun parse(output: String): Boolean? {
        val text = output.trim()
        return when (this) {
            // "Night mode: yes" / "no" / "auto" / "custom": only "yes" is forced dark.
            DarkMode -> text.substringAfter("Night mode:", "").trim().takeIf { it.isNotEmpty() }?.let { it == "yes" }
            // 0 off, 1 on, 2 on while in airplane mode, 3 off in airplane mode (remembered as on).
            WiFi -> when (text) {
                "1", "2" -> true
                "0", "3" -> false
                else -> null
            }
            // An unset setting reads "null": the default, off.
            AirplaneMode, ShowTaps -> when (text) {
                "1" -> true
                "0", "null" -> false
                else -> null
            }
            // Unset reads "null", and its default differs between devices: unknown.
            AutoRotate -> when (text) {
                "1" -> true
                "0" -> false
                else -> null
            }
        }
    }
}
