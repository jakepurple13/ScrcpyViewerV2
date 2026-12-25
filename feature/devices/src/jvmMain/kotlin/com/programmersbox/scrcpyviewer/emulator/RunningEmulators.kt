package com.programmersbox.scrcpyviewer.emulator

import com.programmersbox.scrcpyviewer.emulator.packages.EMULATOR
import java.nio.file.Path
import kotlin.io.path.name

/**
 * Whether any program inside [sdkRoot]'s emulator folder is running, so that replacing the folder would break it. It also
 * sees an emulator that adb doesn't list, such as one that is still starting.
 */
internal fun emulatorsRunningFrom(sdkRoot: Path, processes: () -> List<Path> = ::processPaths): Boolean {
    val folder = runCatching { sdkRoot.resolve(EMULATOR).toRealPath() }.getOrNull() ?: return false
    return processes().any { program ->
        // macOS gives the path as it was typed. Of which SDK "./emulator" is can't be known, so it counts.
        if (!program.isAbsolute) return@any program.name.startsWith("emulator") || program.name.startsWith("qemu-system")
        // On Windows, Path compares names without their case.
        runCatching { program.toRealPath().startsWith(folder) }.getOrDefault(false)
    }
}

/** The programs that are running. Those of other users have no path, and are left out. */
internal fun processPaths(): List<Path> = ProcessHandle.allProcesses().use { it.toList() }.mapNotNull { process ->
    process.info().command().orElse(null)?.let { runCatching { Path.of(it) }.getOrNull() }
}
