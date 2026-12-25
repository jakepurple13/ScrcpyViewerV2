package com.programmersbox.scrcpyviewer.emulator

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/** How deleting one Android version that no emulator seemed to use went. */
internal sealed interface VersionDelete {
    val image: SystemImage

    /** [size] is what that freed, or null when it couldn't be measured. */
    data class Deleted(override val image: SystemImage, val size: Long?) : VersionDelete

    /** An emulator uses it by now, or when not [known], may use it. */
    data class Kept(override val image: SystemImage, val known: Boolean) : VersionDelete
    data class Failed(override val image: SystemImage, val sentence: String) : VersionDelete
}

/**
 * Calls [delete] on [image] unless an AVD in one of [avdHomes] may use it, or a new emulator waits for it ([isNeeded]). Callers
 * keep AVDs from being created meanwhile. [size] is what it takes.
 */
internal fun deleteIfUnused(
    image: SystemImage,
    size: Long?,
    avdHomes: List<Path>,
    isNeeded: (SystemImage) -> Boolean,
    delete: (SystemImage) -> Unit,
): VersionDelete {
    if (Files.notExists(image.dir, LinkOption.NOFOLLOW_LINKS)) {
        return VersionDelete.Failed(image, deleteFailure(image, AvdRefused("it's already gone")))
    }
    if (isNeeded(image)) return VersionDelete.Kept(image, known = true)
    val users = imageUsers(image, avdHomes) ?: return VersionDelete.Kept(image, known = false)
    if (users.isNotEmpty()) return VersionDelete.Kept(image, known = true)
    return runCatching { delete(image) }.fold(
        onSuccess = { VersionDelete.Deleted(image, size) },
        onFailure = { VersionDelete.Failed(image, deleteFailure(image, it)) },
    )
}

/** Why [image] is still there, or a part of it. */
internal fun deleteFailure(image: SystemImage, e: Throwable): String =
    if (e is AvdRefused) "Couldn't delete ${image.title}: ${failureText(e)}"
    // No longer listed as installed, so the app can't delete the rest: the user needs to know where it is.
    else "${image.title} wasn't fully removed: ${failureText(e)} What's left is in ${image.dir}."

/** " Freed 3.1 GB.", to follow what was deleted. Empty when one of [sizes] isn't known, or all are next to nothing. */
internal fun freedText(sizes: List<Long?>): String {
    val freed = formatSize(sizes.sumOf { it ?: 0 })
    return if (null in sizes || freed == "0.0 MB") "" else " Freed $freed."
}

/** One notice for all of [results]. */
internal fun deleteNotice(results: List<VersionDelete>): String {
    val deleted = results.filterIsInstance<VersionDelete.Deleted>()
    val (used, unknown) = results.filterIsInstance<VersionDelete.Kept>().partition { it.known }
    return buildList {
        if (deleted.isNotEmpty()) add("Deleted ${named(deleted)}.${freedText(deleted.map { it.size })}")
        if (used.isNotEmpty()) {
            add("Kept ${named(used)}: " + if (used.size == 1) "an emulator uses it now." else "emulators use them now.")
        }
        if (unknown.isNotEmpty()) {
            add("Kept ${named(unknown)}: couldn't tell if an emulator uses ${if (unknown.size == 1) "it" else "them"}.")
        }
        results.filterIsInstance<VersionDelete.Failed>().mapTo(this) { it.sentence }
    }.joinToString(" ")
}

private fun named(versions: List<VersionDelete>): String = versions.singleOrNull()?.image?.title ?: "${versions.size} versions"
