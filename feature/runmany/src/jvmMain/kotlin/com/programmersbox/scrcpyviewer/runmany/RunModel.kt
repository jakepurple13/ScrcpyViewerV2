package com.programmersbox.scrcpyviewer.runmany

import kotlinx.coroutines.flow.Flow
import java.nio.file.Path

/** An `adb install` flag the Install mode offers. */
enum class InstallFlag(val arg: String) { Replace("-r"), Grant("-g"), Downgrade("-d") }

/** Whether a run starts on every phone together or on one phone after another. */
enum class RunOrder { AllAtOnce, OneByOne }

/** What one run does on each phone. */
sealed interface RunTask {
    /** `adb shell [command]`. */
    data class Shell(val command: String) : RunTask

    /** `adb -s <serial> [args]`; [text] is what the user typed. */
    data class Adb(val args: List<String>, val text: String) : RunTask

    /** Installs [apks], as one split install when [split]. */
    data class Install(val apks: List<Path>, val flags: Set<InstallFlag>, val split: Boolean) : RunTask

    /** Copies [source] (a file or folder) to [target] on the phone. */
    data class Push(val source: Path, val target: String) : RunTask

    /** A quick action; [command] already has its variables filled in. */
    data class Action(val name: String, val command: String) : RunTask

    /** A macro: its [steps] played on each phone, with [texts] (1-based step number to text) for text left out. */
    data class Macro(
        val name: String,
        val steps: List<com.programmersbox.scrcpyviewer.actions.macros.MacroStep>,
        val timing: com.programmersbox.scrcpyviewer.actions.macros.PlayTiming,
        val texts: Map<Int, String> = emptyMap(),
    ) : RunTask
}

/** A one-click fix a failed phone offers. */
enum class Fix { Downgrade, PortTaken }

/** Bytes sent so far, of [total] when known. */
data class Progress(val bytes: Long, val total: Long?)

/** Where one phone is in a run. */
sealed interface PhoneStatus {
    data object Waiting : PhoneStatus
    data class Running(val progress: Progress? = null) : PhoneStatus
    data object Ok : PhoneStatus
    data class ExitNonZero(val code: Int) : PhoneStatus
    data class Failed(val reason: String, val fix: Fix? = null) : PhoneStatus
    data object Stopped : PhoneStatus
}

/**
 * One phone's part of a run. [key] identifies the phone across serial changes; [lines] is its output, with [dropped]
 * true when older lines were let go. [millis] is how long it has run.
 */
data class PhoneRun(
    val key: String,
    val serial: String,
    val name: String,
    val status: PhoneStatus,
    val lines: List<String>,
    val dropped: Boolean,
    val millis: Long,
)

/** One run of [task] on [phones]. */
data class RunState(val id: Long, val task: RunTask, val label: String, val order: RunOrder, val phones: List<PhoneRun>) {
    /** True when no phone is waiting or running. */
    val finished: Boolean
        get() = phones.none { it.status is PhoneStatus.Waiting || it.status is PhoneStatus.Running }
}

/** What a running job on one phone reports. */
sealed interface JobEvent {
    data class Output(val text: String) : JobEvent
    data class Progressed(val progress: Progress) : JobEvent

    /** The job ended with [code]; null when it ended without one (stopped, killed or the phone went away). */
    data class Exit(val code: Int?) : JobEvent
    data class Failure(val reason: String, val fix: Fix? = null) : JobEvent
}

/** Starts [RunTask]s on one phone. */
fun interface PhoneJobs {
    fun start(task: RunTask, serial: String): Flow<JobEvent>
}
