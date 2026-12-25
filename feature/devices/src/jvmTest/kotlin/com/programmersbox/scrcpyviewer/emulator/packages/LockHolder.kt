package com.programmersbox.scrcpyviewer.emulator.packages

import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

/** Another copy of the app: a process that tries to take the lock of an SDK, says so, and keeps it until [close]. */
internal class LockHolder(sdkRoot: Path) : AutoCloseable {
    private val process: Process
    val gotIt: Boolean

    init {
        val lock = Files.createDirectories(sdkRoot.resolve(".scrcpy-vwr")).resolve("lock")
        val classes = listOf(LockHolder::class.java, Unit::class.java)
            .map { Path.of(it.protectionDomain.codeSource.location.toURI()).toString() }
        process = ProcessBuilder(
            Path.of(System.getProperty("java.home"), "bin", "java").toString(),
            "-cp", classes.joinToString(System.getProperty("path.separator")),
            LockHolderMain::class.java.name, lock.toString(),
        ).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        gotIt = when (val answer = process.inputStream.bufferedReader().readLine()) {
            "held" -> true
            "busy" -> false
            else -> error("The other process said $answer")
        }
    }

    override fun close() {
        process.outputStream.close()
        process.waitFor()
    }
}

internal object LockHolderMain {
    @JvmStatic
    fun main(args: Array<String>) {
        FileChannel.open(Path.of(args[0]), StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
            println(if (channel.tryLock() != null) "held" else "busy")
            // Ends when the test closes the pipe, or dies.
            System.`in`.read()
        }
    }
}
