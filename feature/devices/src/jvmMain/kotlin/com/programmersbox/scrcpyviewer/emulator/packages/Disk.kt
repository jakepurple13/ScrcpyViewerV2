package com.programmersbox.scrcpyviewer.emulator.packages

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path

/** What an install does to the disk, one small step each, so that tests can make a step fail. */
internal open class Disk {
    open fun write(file: Path, channel: FileChannel, bytes: ByteBuffer) {
        while (bytes.hasRemaining()) channel.write(bytes)
    }

    /** Returns once what was written to [path], a file or a folder, would survive a power cut. */
    open fun force(path: Path, channel: FileChannel) = channel.force(true)

    /** Renames a file or folder. */
    open fun move(from: Path, to: Path) {
        Files.move(from, to)
    }

    /** Blocks, since putting things back must also wait in an install that was canceled. */
    open fun pause(millis: Long) = Thread.sleep(millis)
}
