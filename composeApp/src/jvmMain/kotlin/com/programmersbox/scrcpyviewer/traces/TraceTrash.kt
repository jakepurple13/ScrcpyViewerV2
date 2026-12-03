package com.programmersbox.scrcpyviewer.traces

import java.awt.Desktop
import java.nio.file.Files
import java.nio.file.Path

/** Where a removed recorded trace goes. */
interface TraceTrash {
    fun trash(path: Path)

    /** The system trash, or a plain delete where the platform has none. */
    object System : TraceTrash {
        override fun trash(path: Path) {
            val moved = runCatching {
                Desktop.isDesktopSupported() &&
                    Desktop.getDesktop().isSupported(Desktop.Action.MOVE_TO_TRASH) &&
                    Desktop.getDesktop().moveToTrash(path.toFile())
            }.getOrDefault(false)
            if (!moved) Files.deleteIfExists(path)
        }
    }
}
