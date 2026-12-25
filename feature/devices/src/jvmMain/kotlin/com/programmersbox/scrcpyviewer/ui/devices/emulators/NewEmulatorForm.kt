package com.programmersbox.scrcpyviewer.ui.devices.emulators

import com.programmersbox.scrcpyviewer.emulator.AvdKind
import com.programmersbox.scrcpyviewer.emulator.DeviceProfile
import com.programmersbox.scrcpyviewer.emulator.SystemImage
import com.programmersbox.scrcpyviewer.emulator.deviceProfiles
import com.programmersbox.scrcpyviewer.emulator.formatSize
import com.programmersbox.scrcpyviewer.emulator.packages.Revision
import com.programmersbox.scrcpyviewer.emulator.packages.spaceNeeded
import com.programmersbox.scrcpyviewer.emulator.phoneTags
import com.programmersbox.scrcpyviewer.emulator.playStoreTags
import com.programmersbox.scrcpyviewer.emulator.tvTags
import com.programmersbox.scrcpyviewer.emulator.watchTags

/**
 * What the New emulator dialog holds. [name] follows the device and version until [nameEdited]. [image] is null when no
 * Android version fits the other choices. [playStore] keeps its value on a watch or TV, for the way back to a phone.
 * [emulator] is the installed emulator's version, and [picked] is set once the user changed anything, or accepted the
 * version's license.
 */
data class NewEmulatorForm(
    val kind: AvdKind,
    val device: DeviceProfile,
    val image: SystemImage?,
    val playStore: Boolean,
    val name: String,
    val nameEdited: Boolean,
    val storageGb: Int,
    val memoryMb: Int,
    val emulator: Revision? = null,
    val picked: Boolean = false,
)

/** From this API level the emulator raises 2 GB to 4 GB by itself. */
private const val FIRST_4_GB_API = 37

/** Watches and TVs have one set of images, so there is nothing to choose. */
internal val AvdKind.hasPlayStoreChoice: Boolean get() = this == AvdKind.Phone || this == AvdKind.Tablet

/**
 * The form as it opens: the newest version for the first device of the first kind that has one, or a phone when none has.
 * [names] are the names emulators already have.
 */
internal fun newEmulatorForm(images: List<SystemImage>, names: Set<String>, emulator: Revision? = null): NewEmulatorForm {
    val forms = AvdKind.entries.map { blankForm(it, images, emulator) }
    return (forms.firstOrNull { form -> form.choices(images).any(form::canUse) } ?: forms.first()).refit(images, names)
}

private fun blankForm(kind: AvdKind, images: List<SystemImage>, emulator: Revision?): NewEmulatorForm {
    fun usable(tags: List<String>) = images.any { it.tag in tags && needsNewerEmulator(it, emulator) == null }
    return NewEmulatorForm(
        kind = kind,
        device = firstDevice(kind),
        image = null,
        // On, unless only the versions without it can be used.
        playStore = usable(playStoreTags) || (!usable(phoneTags) && images.any { it.tag in playStoreTags }),
        name = "",
        nameEdited = false,
        storageGb = 6,
        memoryMb = 2048,
        emulator = emulator,
    )
}

/** The emulator version [image] needs when [installed] is older. Null when it can be used, or nothing is known. */
internal fun needsNewerEmulator(image: SystemImage, installed: Revision?): Revision? {
    val needed = image.download?.minEmulator ?: return null
    return needed.takeIf { installed != null && installed < needed }
}

/**
 * An installed version still needs room for the files the emulator makes when it runs, and so does one that is
 * [downloading] for another emulator.
 */
internal fun spaceProblem(image: SystemImage, freeSpace: Long?, downloading: Boolean = false): String? {
    val needed = spaceNeeded(image.download?.size?.takeUnless { downloading } ?: 0)
    if (freeSpace == null || freeSpace >= needed) return null
    val gb = 1024L * 1024 * 1024
    return "Needs about ${(needed + gb - 1) / gb} GB free. This computer has ${formatSize(roundedDown(freeSpace))}."
}

/** Why there is no room to create what [form] holds, or null. */
internal fun createProblem(form: NewEmulatorForm, freeSpace: Long?, downloading: Boolean = false): String? =
    form.image?.let { spaceProblem(it, freeSpace, downloading) }

/** [bytes] as [formatSize] shows them without rounding up, so that too little never reads as enough. */
private fun roundedDown(bytes: Long): Long {
    val mb = 1024L * 1024
    val unit = if (bytes >= 1024 * mb) 1024 * mb else mb
    // In tenths of the unit, and just past the tenth, so that a fraction isn't cut off twice.
    return (bytes * 10 / unit * unit + 9) / 10
}

private fun NewEmulatorForm.canUse(image: SystemImage): Boolean = needsNewerEmulator(image, emulator) == null

/**
 * The form after the versions, names or emulator changed under the open dialog. An untouched one opens anew, so it moves
 * to the newest version; one the user changed keeps its version. A name the user typed or just cleared stays.
 */
internal fun NewEmulatorForm.refreshed(
    images: List<SystemImage>,
    names: Set<String>,
    emulator: Revision? = this.emulator,
): NewEmulatorForm {
    val next = if (picked) copy(emulator = emulator).refit(images, names) else newEmulatorForm(images, names, emulator)
    return if (name.isBlank()) next.copy(name = name) else next
}

/** The images to choose from, one for each version row, newest first. */
internal fun NewEmulatorForm.choices(images: List<SystemImage>): List<SystemImage> {
    // The first tag wins when a version has more than one.
    val tags = when (kind) {
        AvdKind.Phone, AvdKind.Tablet -> if (playStore) playStoreTags else phoneTags
        AvdKind.Watch -> watchTags
        AvdKind.Tv -> tvTags
    }
    return images.filter { it.tag in tags }
        .groupBy { it.api }.values
        .map { sameVersion -> sameVersion.minBy { tags.indexOf(it.tag) } }
        .sortedByDescending { it.api }
}

/** Another [kind] starts on its first device. */
internal fun NewEmulatorForm.withKind(kind: AvdKind, images: List<SystemImage>, names: Set<String>): NewEmulatorForm =
    if (kind == this.kind) this else copy(kind = kind, device = firstDevice(kind), picked = true).refit(images, names)

internal fun NewEmulatorForm.withDevice(device: DeviceProfile, names: Set<String>): NewEmulatorForm =
    copy(device = device, picked = true).renamed(names)

/** Does nothing for a version the emulator is too old for. */
internal fun NewEmulatorForm.withImage(image: SystemImage?, names: Set<String>): NewEmulatorForm =
    if (image != null && !canUse(image)) this else copy(picked = true).showing(image, names)

internal fun NewEmulatorForm.withPlayStore(on: Boolean, images: List<SystemImage>, names: Set<String>): NewEmulatorForm =
    copy(playStore = on, picked = true).refit(images, names)

/** A cleared name stays empty while the field is edited, and follows the choices again from the next one. */
internal fun NewEmulatorForm.withName(name: String): NewEmulatorForm = copy(name = name, nameEdited = name.isNotBlank(), picked = true)

/** In MB, smallest first. */
internal fun NewEmulatorForm.memoryChoices(): List<Int> =
    if ((image?.api?.major ?: 0) >= FIRST_4_GB_API) listOf(4096, 8192) else listOf(2048, 4096, 8192)

/** What is wrong with the name, or null. */
internal fun NewEmulatorForm.nameError(names: Set<String>): String? = when {
    name.isBlank() -> "Give it a name."
    isTaken(name, names) -> "You already have an emulator with this name."
    else -> null
}

private fun firstDevice(kind: AvdKind): DeviceProfile = deviceProfiles.first { it.kind == kind }

/** Keeps the version when the new choices still have it, else takes the newest. */
private fun NewEmulatorForm.refit(images: List<SystemImage>, names: Set<String>): NewEmulatorForm {
    val choices = choices(images).filter(::canUse)
    return showing(choices.firstOrNull { it.api == image?.api } ?: choices.firstOrNull(), names)
}

private fun NewEmulatorForm.showing(image: SystemImage?, names: Set<String>): NewEmulatorForm {
    val next = copy(image = image)
    return next.copy(memoryMb = maxOf(memoryMb, next.memoryChoices().first())).renamed(names)
}

private fun NewEmulatorForm.renamed(names: Set<String>): NewEmulatorForm {
    if (nameEdited) return this
    val base = listOfNotNull(device.name, image?.title).joinToString(" ")
    val free = (sequenceOf(base) + generateSequence(2) { it + 1 }.map { "$base ($it)" }).first { !isTaken(it, names) }
    return copy(name = free)
}

private fun isTaken(name: String, names: Set<String>): Boolean =
    names.any { it.trim().equals(name.trim(), ignoreCase = true) }
