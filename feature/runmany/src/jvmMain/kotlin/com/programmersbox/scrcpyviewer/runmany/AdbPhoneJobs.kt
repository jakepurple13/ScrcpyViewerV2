package com.programmersbox.scrcpyviewer.runmany

import com.programmersbox.scrcpyviewer.actions.macros.MacroRunner
import com.programmersbox.scrcpyviewer.actions.macros.PlayResult
import com.programmersbox.scrcpyviewer.actions.macros.stepSummary
import kotlinx.coroutines.flow.channelFlow
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.ProcessResult
import com.programmersbox.scrcpyviewer.adb.ShellEvent
import com.programmersbox.scrcpyviewer.adb.ShellRunner
import com.programmersbox.scrcpyviewer.files.adbErrorLine
import com.programmersbox.scrcpyviewer.files.devicePath
import com.programmersbox.scrcpyviewer.files.installArgs
import com.programmersbox.scrcpyviewer.files.mediaScanCommand
import com.programmersbox.scrcpyviewer.files.pushArgs
import com.programmersbox.scrcpyviewer.files.shellQuote
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/** How long the output reader may run on after adb exited: an adb server it forked can hold the pipe open. */
private const val DRAIN_MS = 1_000L

/** How much of an adb command's output end() sees: its last chars. A long `adb logcat` must not fill memory. */
private const val OUTPUT_TAIL = 64 * 1024

private val INSTALL_FAILURE = Regex("""Failure \[""")

/**
 * [PhoneJobs] through adb. Shell commands and quick actions stream over the adb shell service; adb commands, installs
 * and pushes run the adb binary as `adb -s <serial> …`, its merged output streamed as it arrives. A push of one file
 * polls the file's size on the phone every [pollMs] for progress, and asks the media scanner to index it once done.
 * Cancelling the collector destroys the adb process.
 */
class AdbPhoneJobs(
    private val adb: AdbClient,
    /** Plays macros: through a phone's mirror session when one is open, else adb. Null where macros can't play. */
    private val macros: MacroRunner? = null,
    private val pollMs: Long = 500,
) : PhoneJobs {
    override fun start(task: RunTask, serial: String): Flow<JobEvent> = when (task) {
        is RunTask.Shell -> shell(serial, task.command)
        is RunTask.Action -> shell(serial, task.command)
        is RunTask.Adb -> process(listOf("-s", serial) + task.args) { code, output ->
            when {
                code == 0 -> JobEvent.Exit(0)
                "Address already in use" in output -> JobEvent.Failure(
                    adbErrorLine(ProcessResult(code, output, "")),
                    if (task.args.firstOrNull() == "forward") Fix.PortTaken else null,
                )
                "error:" in output -> JobEvent.Failure(adbErrorLine(ProcessResult(code, output, "")))
                else -> JobEvent.Exit(code)
            }
        }
        is RunTask.Install -> process(installArgs(serial, task.apks, task.flags.map { it.arg }, task.split)) { code, output ->
            // Older adb versions exit 0 on a failed install; the `Failure [...]` line still says so.
            if (code == 0 && !INSTALL_FAILURE.containsMatchIn(output)) {
                JobEvent.Exit(0)
            } else {
                val reason = adbErrorLine(ProcessResult(code, output, ""))
                JobEvent.Failure(reason, if (reason.startsWith("INSTALL_FAILED_VERSION_DOWNGRADE")) Fix.Downgrade else null)
            }
        }
        is RunTask.Push -> push(serial, task)
        is RunTask.Macro -> macro(serial, task)
    }

    /** "Step 2/6: Tap “Add”" as each step starts, then Exit(0), or the failed step's reason. */
    private fun macro(serial: String, task: RunTask.Macro): Flow<JobEvent> = channelFlow {
        val runner = macros ?: run {
            send(JobEvent.Failure("Macros can't play here"))
            return@channelFlow
        }
        var current = 1
        val result = try {
            runner.play(serial, task.steps, task.timing, task.texts) { step ->
                current = step
                trySend(JobEvent.Output("Step $step/${task.steps.size}: ${stepSummary(task.steps[step - 1])}"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PlayResult.Failed(current, "Step $current: couldn't reach the phone (${e.message ?: e})")
        }
        send(
            when (result) {
                PlayResult.Done -> JobEvent.Exit(0)
                is PlayResult.Failed -> JobEvent.Failure(result.reason)
            },
        )
    }

    private fun shell(serial: String, command: String): Flow<JobEvent> = ShellRunner(adb, serial).stream(command).map {
        when (it) {
            is ShellEvent.Output -> JobEvent.Output(it.text)
            is ShellEvent.Exit -> JobEvent.Exit(it.code)
        }
    }

    private fun push(serial: String, task: RunTask.Push): Flow<JobEvent> {
        val name = task.source.fileName?.toString() ?: task.source.toString()
        val onPhone = devicePath(task.target, name)
        // Folders show no byte count: summing a growing folder on the phone costs more than it tells.
        val total = if (Files.isRegularFile(task.source)) runCatching { Files.size(task.source) }.getOrNull() else null
        val sample: (suspend () -> Progress?)? = total?.let {
            {
                adb.shell(serial, "stat -c %s ${shellQuote(onPhone)}").trim().toLongOrNull()
                    ?.let { bytes -> Progress(bytes.coerceAtMost(total), total) }
            }
        }
        return process(pushArgs(serial, task.source, task.target), sample) { code, output ->
            if (code == 0) {
                try {
                    adb.shell(serial, mediaScanCommand(onPhone))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // The file is there; a missed scan only delays it showing in the gallery.
                }
                JobEvent.Exit(0)
            } else {
                JobEvent.Failure(adbErrorLine(ProcessResult(code, output, "")))
            }
        }
    }

    /**
     * Runs adb with [args], emitting its output as [JobEvent.Output] chunks and, while it runs, [sample]'s progress
     * every [pollMs] (a failed sample is skipped). [end] turns the exit code and the whole output into the last event.
     */
    private fun process(
        args: List<String>,
        sample: (suspend () -> Progress?)? = null,
        end: suspend (code: Int, output: String) -> JobEvent,
    ): Flow<JobEvent> = channelFlow {
        var started: Process? = null
        try {
            // Assigned inside the block: a cancel while adb starts throws only once withContext returns, and the
            // finally below must still see (and destroy) the process.
            withContext(Dispatchers.IO) { started = adb.startProcess(*args.toTypedArray()) }
            val process = started!!
            val output = StringBuffer() // only its last OUTPUT_TAIL chars: end() reads the end of the output
            val ended = AtomicBoolean(false)
            // A plain thread, not a child coroutine: a read blocked on a pipe ignores cancellation, and channelFlow
            // waits for its children.
            val reader = thread(isDaemon = true, name = "run-many-adb-output") {
                try {
                    process.inputStream.reader(Charsets.UTF_8).use { r ->
                        val buf = CharArray(8192)
                        while (true) {
                            val n = r.read(buf)
                            if (n < 0) break
                            val text = String(buf, 0, n)
                            synchronized(output) {
                                output.append(text)
                                if (output.length > OUTPUT_TAIL * 2) output.delete(0, output.length - OUTPUT_TAIL)
                            }
                            if (!ended.get()) trySendBlocking(JobEvent.Output(text))
                        }
                    }
                } catch (_: IOException) {
                    // The process was destroyed (a cancel) or its pipe closed.
                }
            }
            val poller = sample?.let {
                launch {
                    while (true) {
                        delay(pollMs)
                        val progress = try {
                            it()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        } ?: continue
                        send(JobEvent.Progressed(progress))
                    }
                }
            }
            val code = runInterruptible(Dispatchers.IO) { process.waitFor() }
            poller?.cancel()
            runInterruptible(Dispatchers.IO) { reader.join(DRAIN_MS) }
            ended.set(true)
            send(end(code, synchronized(output) { output.toString() }))
        } finally {
            started?.let { if (it.isAlive) it.destroyForcibly() }
        }
    }
}
