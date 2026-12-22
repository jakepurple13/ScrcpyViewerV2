package com.programmersbox.scrcpyviewer.repro

import java.nio.file.Path
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.io.path.exists

private val STAMP = DateTimeFormatter.ofPattern("MMdd-HHmm")

/** `repro-<model>-<MMdd-HHmm>.vwrrepro` in [dir]; a second save the same minute gets `-2`, then `-3`. */
fun reproFile(dir: Path, model: String, at: LocalDateTime): Path {
    val base = "repro-${model.replace(Regex("[^A-Za-z0-9_-]"), "_")}-${at.format(STAMP)}"
    var n = 1
    while (true) {
        val file = dir.resolve(if (n == 1) "$base.vwrrepro" else "$base-$n.vwrrepro")
        if (!file.exists()) return file
        n++
    }
}

/** Names taken by saves still being written: their files don't exist until the end of the save. */
private val claimed = mutableSetOf<Path>()

/**
 * [reproFile], also skipping names another save in this app has claimed and not yet released, so two saves in the
 * same minute (two windows on the same model) never write to one file. Release with [releaseReproFile].
 */
fun claimReproFile(dir: Path, model: String, at: LocalDateTime): Path = synchronized(claimed) {
    val base = "repro-${model.replace(Regex("[^A-Za-z0-9_-]"), "_")}-${at.format(STAMP)}"
    var n = 1
    while (true) {
        val file = dir.resolve(if (n == 1) "$base.vwrrepro" else "$base-$n.vwrrepro").toAbsolutePath()
        if (!file.exists() && file !in claimed) {
            claimed.add(file)
            return file
        }
        n++
    }
    @Suppress("UNREACHABLE_CODE")
    throw IllegalStateException()
}

/** Gives [file]'s name back once its save has finished or failed. */
fun releaseReproFile(file: Path) {
    synchronized(claimed) { claimed.remove(file.toAbsolutePath()) }
}
