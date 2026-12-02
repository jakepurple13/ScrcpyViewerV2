package com.programmersbox.scrcpyviewer.bugreport

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.ProcessResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.consumeAsFlow
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import kotlin.io.path.writeText

/** `bugreportz -p` lines come from [stream]; `adb pull` waits for [pullGate] and writes the zip into its `.part` file. */
internal class FakeBugreportAdb : AdbClient(adbPath = { error("no real adb in tests") }) {
    private val streams = java.util.concurrent.ConcurrentHashMap<String, Channel<String>>()
    val streamCommands: MutableList<String> = Collections.synchronizedList(mutableListOf())
    val streamCancelled = CompletableDeferred<Unit>()
    val pulls: MutableList<List<String>> = Collections.synchronizedList(mutableListOf())
    val shells: MutableList<Pair<String, String>> = Collections.synchronizedList(mutableListOf())
    val pullGate = CompletableDeferred<Unit>()
    val process = CompletableDeferred<FakeProcess>()
    var pullExit = 0
    var pullOutput = ""

    fun stream(serial: String): Channel<String> = streams.computeIfAbsent(serial) { Channel(Channel.UNLIMITED) }

    /** A fresh stream for the next job on [serial]. */
    fun resetStream(serial: String) {
        streams.remove(serial)
    }

    override fun shellStream(serial: String, cmd: String): Flow<String> {
        streamCommands += cmd
        val channel = stream(serial)
        return kotlinx.coroutines.flow.flow {
            try {
                channel.consumeAsFlow().collect { emit(it) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                streamCancelled.complete(Unit)
                throw e
            }
        }
    }

    /** When set, `rm` on the phone waits for it; a finished pull shows Opening meanwhile. */
    var holdRm: CompletableDeferred<Unit>? = null

    /** What `adb get-state` answers: `device` while connected. */
    var getState = ProcessResult(0, "device\n", "")
    val execs: MutableList<List<String>> = Collections.synchronizedList(mutableListOf())

    override suspend fun shell(serial: String, cmd: String): String {
        shells += serial to cmd
        if (cmd.startsWith("rm ")) holdRm?.await()
        return ""
    }

    override suspend fun exec(vararg args: String): ProcessResult {
        execs += args.toList()
        return if ("get-state" in args) getState else ProcessResult(0, "", "")
    }

    /** When set, `startProcess` signals [startEntered] and then blocks its thread until this latch opens. */
    var holdStart: java.util.concurrent.CountDownLatch? = null
    val startEntered = CompletableDeferred<Unit>()

    override fun startProcess(output: Path, vararg args: String): Process {
        holdStart?.let {
            startEntered.complete(Unit)
            it.await()
        }
        pulls += args.toList()
        val dest = Path.of(args.last())
        Files.createDirectories(dest.parent)
        dest.writeText(if (pullExit == 0) "zip bytes" else "")
        output.writeText(pullOutput)
        return FakeProcess(pullGate, pullExit).also { process.complete(it) }
    }
}

internal class FakeProcess(private val gate: CompletableDeferred<Unit>, private val exit: Int) : Process() {
    @Volatile
    var destroyed = false

    override fun getOutputStream(): OutputStream = OutputStream.nullOutputStream()
    override fun getInputStream(): InputStream = InputStream.nullInputStream()
    override fun getErrorStream(): InputStream = InputStream.nullInputStream()
    override fun waitFor(): Int {
        while (isAlive) Thread.sleep(10)
        return exitValue()
    }

    override fun exitValue(): Int = if (isAlive) throw IllegalThreadStateException() else if (destroyed) 137 else exit
    override fun isAlive(): Boolean = !destroyed && !gate.isCompleted
    override fun destroy() {
        destroyed = true
    }

    override fun destroyForcibly(): Process = apply { destroy() }
}
