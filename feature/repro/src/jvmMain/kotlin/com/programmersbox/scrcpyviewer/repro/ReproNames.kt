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
