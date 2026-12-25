package com.programmersbox.scrcpyviewer.emulator

// What [EmulatorControl] takes and answers.

/**
 * An emulator, or a new one that isn't created yet. The latter has no [id] and is [AvdState.Stopped]: [install] says how
 * far it is.
 */
data class EmulatorInfo(
    val id: String?,
    val name: String,
    val kind: AvdKind,
    /** Its Android version, such as "Android 16" or "Wear OS 6". Null when that isn't known. */
    val version: String?,
    /** "36.1". */
    val api: String?,
    val state: AvdState,
    val wiping: Boolean = false,
    val deleting: Boolean = false,
    /** What it waits for before it is there, or before it starts. */
    val install: PendingState? = null,
    /** Its folder, and what tells that from a later one in the same place. Null for one that isn't created yet. */
    internal val files: Any? = null,
) {
    /** Whether [other] is the same emulator, not only one that has its id now. */
    fun isSame(other: EmulatorInfo): Boolean = id == other.id && name == other.name && files == other.files

    val serial: String?
        get() = when (state) {
            is AvdState.Booting -> state.serial
            is AvdState.Running -> state.serial
            is AvdState.Stopping -> state.serial
            AvdState.Stopped, is AvdState.Failed -> null
        }
}

/** By name. [problem] says why emulators are missing from it, or is null when it has all of them. */
data class EmulatorList(val emulators: List<EmulatorInfo>, val problem: String? = null)

/** An Android version that is installed, or can be downloaded. */
data class AndroidVersionInfo(
    /** "36.1": what [CreateRequest.api] takes. */
    val api: String,
    val title: String,
    val kinds: Set<AvdKind>,
    val playStore: Boolean,
    val installed: Boolean,
    /** 0 for an installed one. */
    val downloadBytes: Long,
    /** False when the user has to accept Google's license before it can be downloaded. */
    val licenseAccepted: Boolean,
)

/**
 * Newest first. Without Google's lists ([listLoaded] is false) only what is installed. [problem] says why nothing can be
 * downloaded into the SDK's folder, or is null.
 */
data class VersionList(val versions: List<AndroidVersionInfo>, val listLoaded: Boolean, val problem: String? = null)

/** What is null is chosen as the New emulator dialog does when it opens. */
data class CreateRequest(
    val kind: AvdKind,
    /** The id or name of one of [deviceProfiles]. */
    val device: String? = null,
    /** "36.1", or "36" for the newest of Android 16. */
    val api: String? = null,
    /** Only phones and tablets have it. */
    val playStore: Boolean? = null,
    val name: String? = null,
    val storageGb: Int? = null,
    val memoryGb: Int? = null,
)

/** What [EmulatorControl.plan] says to a [CreateRequest]. */
sealed interface CreatePlan {
    /**
     * Creating [new] downloads [downloadBytes], the Android version [downloadName], or nothing when that is null. Another
     * new emulator can be downloading the same one already: then they share it.
     */
    data class Ready(val new: NewAvd, val downloadBytes: Long, val downloadName: String?) : CreatePlan
    data class Refused(val reason: String) : CreatePlan
}

sealed interface Outcome {
    data object Done : Outcome

    /** Nothing was done, or not all of it. [reason] is a sentence. */
    data class Refused(val reason: String) : Outcome
}
