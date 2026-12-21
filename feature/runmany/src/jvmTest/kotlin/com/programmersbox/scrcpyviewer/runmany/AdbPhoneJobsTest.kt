package com.programmersbox.scrcpyviewer.runmany

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.adb.ShellRunner
import com.programmersbox.scrcpyviewer.files.mediaScanCommand
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeout
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.io.path.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AdbPhoneJobsTest {
    /** An adb process that prints [output] and exits with [code] after [exitAfterMs]; null never exits on its own. */
    private class ScriptedProcess(output: String, code: Int, exitAfterMs: Long?) : Process() {
        private val done = CountDownLatch(1)
        private val input = ByteArrayInputStream(output.toByteArray())

        @Volatile var destroyed = false
            private set

        @Volatile private var exit = code

        init {
            if (exitAfterMs != null) {
                Thread {
                    Thread.sleep(exitAfterMs)
                    done.countDown()
                }.apply { isDaemon = true }.start()
            }
        }

        override fun getOutputStream(): OutputStream = OutputStream.nullOutputStream()
        override fun getInputStream(): InputStream = input
        override fun getErrorStream(): InputStream = InputStream.nullInputStream()
        override fun waitFor(): Int {
            done.await()
            return exit
        }
        override fun waitFor(timeout: Long, unit: TimeUnit): Boolean = done.await(timeout, unit)
        override fun exitValue(): Int {
            if (done.count > 0) throw IllegalThreadStateException("running")
            return exit
        }
        override fun isAlive(): Boolean = done.count > 0
        override fun destroy() {
            destroyed = true
            exit = 137
            done.countDown()
        }
    }

    /** adb whose processes print [output] and exit with [code]; `shell` answers with [shellAnswer]. */
    private class ScriptedAdb(
        private val output: String = "",
        private val code: Int = 0,
        private val exitAfterMs: Long? = 0,
        private val shellAnswer: (String) -> String = { "" },
        private val streamed: List<String> = emptyList(),
        /** When set, [startProcess] waits for it after [starting] is counted down: an adb slow to start. */
        private val startGate: CountDownLatch? = null,
    ) : AdbClient(adbPath = { error("no real adb in tests") }) {
        val calls: MutableList<List<String>> = Collections.synchronizedList(mutableListOf())
        val processes: MutableList<ScriptedProcess> = Collections.synchronizedList(mutableListOf())
        val starting = CountDownLatch(1)

        override fun startProcess(vararg args: String): Process {
            calls += args.toList()
            starting.countDown()
            startGate?.await()
            return ScriptedProcess(output, code, exitAfterMs).also {
                processes += it
            }
        }

        override suspend fun shell(serial: String, cmd: String): String {
            calls += listOf("shell:$cmd")
            return shellAnswer(cmd)
        }

        override fun shellStream(serial: String, cmd: String): Flow<String> = flowOf(*streamed.toTypedArray())
    }

    private val tmp = Files.createTempDirectory("adb-phone-jobs")

    @AfterTest
    fun cleanUp() {
        tmp.toFile().deleteRecursively()
    }

    private fun events(adb: AdbClient, task: RunTask, pollMs: Long = 500): List<JobEvent> = runBlocking {
        withTimeout(10_000) { AdbPhoneJobs(adb, pollMs = pollMs).start(task, "S").toList() }
    }

    @Test
    fun shellStreamsAndExits() {
        val adb = ScriptedAdb(streamed = listOf("hi\n", "${ShellRunner.EXIT_MARKER}0\n"))
        assertEquals(listOf(JobEvent.Output("hi\n"), JobEvent.Exit(0)), events(adb, RunTask.Shell("echo hi")))
    }

    @Test
    fun adbPassesSerialFirst() {
        val adb = ScriptedAdb()
        val events = events(adb, RunTask.Adb(listOf("reverse", "tcp:1", "tcp:1"), "reverse tcp:1 tcp:1"))
        assertEquals(listOf("-s", "S", "reverse", "tcp:1", "tcp:1"), adb.calls.single())
        assertEquals(JobEvent.Exit(0), events.last())
    }

    @Test
    fun adbNonZeroWithoutErrorIsAnExitCode() {
        val adb = ScriptedAdb(output = "nothing here\n", code = 3)
        val events = events(adb, RunTask.Adb(listOf("logcat", "-c"), "logcat -c"))
        assertEquals(listOf(JobEvent.Output("nothing here\n"), JobEvent.Exit(3)), events)
    }

    @Test
    fun adbOnlyJudgesTheTailOfALongOutput() {
        // An error long before the last 64 KB is forgotten: memory stays bounded, and the exit code decides.
        val adb = ScriptedAdb(output = "adb: error: early\n" + "x".repeat(300_000) + "\n", code = 3)
        val last = events(adb, RunTask.Adb(listOf("logcat"), "logcat")).last()
        assertEquals(JobEvent.Exit(3), last)
        val late = ScriptedAdb(output = "x".repeat(300_000) + "\nadb: error: boom\n", code = 1)
        val failure = events(late, RunTask.Adb(listOf("logcat"), "logcat")).last()
        assertIs<JobEvent.Failure>(failure)
        assertEquals("boom", failure.reason)
    }

    @Test
    fun installFailureCarriesReason() {
        val adb = ScriptedAdb(
            output = "Performing Streamed Install\nadb: failed to install x.apk: Failure [INSTALL_FAILED_VERSION_DOWNGRADE: Downgrade detected]\n",
            code = 1,
        )
        val last = events(adb, RunTask.Install(listOf(Path("/f/x.apk")), setOf(InstallFlag.Replace), split = false)).last()
        assertIs<JobEvent.Failure>(last)
        assertTrue(last.reason.startsWith("INSTALL_FAILED_VERSION_DOWNGRADE"), last.reason)
        assertEquals(Fix.Downgrade, last.fix)
        assertEquals(listOf("-s", "S", "install", "-r", Path("/f/x.apk").toString()), adb.calls.single()) // "\\f\\x.apk" on Windows
    }

    @Test
    fun forwardPortTakenGetsFix() {
        val adb = ScriptedAdb(output = "adb: error: cannot bind listener: Address already in use\n", code = 1)
        val last = events(adb, RunTask.Adb(listOf("forward", "tcp:9222", "tcp:9222"), "forward tcp:9222 tcp:9222")).last()
        assertIs<JobEvent.Failure>(last)
        assertEquals(Fix.PortTaken, last.fix)
        assertEquals("cannot bind listener: Address already in use", last.reason)
    }

    @Test
    fun pushReportsProgressThenScans() {
        val file = tmp.resolve("a.png").also { Files.write(it, ByteArray(46)) }
        val sizes = ArrayDeque(listOf("20", "oops", "46"))
        val adb = ScriptedAdb(
            output = "a.png: 1 file pushed.\n",
            exitAfterMs = 300,
            shellAnswer = { cmd -> if (cmd.startsWith("stat")) synchronized(sizes) { sizes.removeFirstOrNull() ?: "46" } else "" },
        )
        val events = events(adb, RunTask.Push(file, "/sdcard/Download/"), pollMs = 20)
        val progress = events.filterIsInstance<JobEvent.Progressed>()
        assertTrue(progress.isNotEmpty(), "no progress in $events")
        assertTrue(progress.all { it.progress.total == 46L && it.progress.bytes <= 46 }, "$progress")
        assertEquals(JobEvent.Exit(0), events.last())
        assertEquals(listOf("-s", "S", "push", file.toString(), "/sdcard/Download/"), adb.calls.first())
        assertEquals(listOf("shell:${mediaScanCommand("/sdcard/Download/a.png")}"), adb.calls.last())
        assertTrue(adb.calls.any { it.first().startsWith("shell:stat -c %s '/sdcard/Download/a.png'") })
    }

    @Test
    fun pushFailureCarriesReason() {
        val file = tmp.resolve("a.txt").also { Files.writeString(it, "x") }
        val adb = ScriptedAdb(output = "adb: error: failed to copy 'a.txt' to '/nope/a.txt': Read-only file system\n", code = 1)
        val last = events(adb, RunTask.Push(file, "/nope/")).last()
        assertIs<JobEvent.Failure>(last)
        assertTrue("Read-only file system" in last.reason, last.reason)
        assertTrue(adb.calls.none { it.first().startsWith("shell:am broadcast") })
    }

    @Test
    fun cancelDestroysProcess() = runBlocking {
        val adb = ScriptedAdb(exitAfterMs = null)
        val job = launch { AdbPhoneJobs(adb).start(RunTask.Adb(listOf("logcat"), "logcat"), "S").first() }
        withTimeout(5_000) { while (adb.processes.isEmpty()) kotlinx.coroutines.delay(5) }
        job.cancel()
        withTimeout(5_000) { job.join() }
        assertTrue(adb.processes.single().destroyed)
    }

    @Test
    fun cancelWhileStartingDestroysProcess() = runBlocking {
        val gate = CountDownLatch(1)
        val adb = ScriptedAdb(exitAfterMs = null, startGate = gate)
        val job = launch { AdbPhoneJobs(adb).start(RunTask.Adb(listOf("logcat"), "logcat"), "S").first() }
        assertTrue(runInterruptible(Dispatchers.IO) { adb.starting.await(5, TimeUnit.SECONDS) })
        job.cancel()
        gate.countDown()
        withTimeout(5_000) { job.join() }
        assertTrue(adb.processes.single().destroyed)
    }

    private fun macroEvents(runner: com.programmersbox.scrcpyviewer.actions.macros.MacroRunner?, task: RunTask.Macro, serial: String = "S") = runBlocking {
        withTimeout(10_000) { AdbPhoneJobs(ScriptedAdb(), runner).start(task, serial).toList() }
    }

    private fun runner(input: (String) -> com.programmersbox.scrcpyviewer.actions.macros.StepInput) =
        com.programmersbox.scrcpyviewer.actions.macros.MacroRunner({ input(it) }, { _, _ -> "" })

    private fun keys(vararg steps: com.programmersbox.scrcpyviewer.actions.macros.MacroStep) =
        RunTask.Macro("Keys", steps.toList(), com.programmersbox.scrcpyviewer.actions.macros.PlayTiming.KeepMyTiming)

    @Test
    fun macroDoneEmitsStepsThenExitZero() {
        val events = macroEvents(
            runner { com.programmersbox.scrcpyviewer.actions.macros.FakeStepInput() },
            keys(com.programmersbox.scrcpyviewer.actions.macros.Key(4), com.programmersbox.scrcpyviewer.actions.macros.Key(3)),
        )
        assertEquals(
            listOf(JobEvent.Output("Step 1/2: Key Back"), JobEvent.Output("Step 2/2: Key Home"), JobEvent.Exit(0)),
            events,
        )
    }

    @Test
    fun macroFailureIsAFailure() {
        val events = macroEvents(
            runner { com.programmersbox.scrcpyviewer.actions.macros.FakeStepInput() },
            keys(com.programmersbox.scrcpyviewer.actions.macros.Type(null)),
        )
        assertEquals(JobEvent.Failure("Step 1: the text was left out of this macro", null), events.last())
    }

    @Test
    fun macroWithoutRunnerFails() {
        assertEquals(
            listOf(JobEvent.Failure("Macros can't play here", null)),
            macroEvents(null, keys(com.programmersbox.scrcpyviewer.actions.macros.Key(4))),
        )
    }

    @Test
    fun oneDroppedPhoneFailsAlone() {
        val r = runner { serial -> com.programmersbox.scrcpyviewer.actions.macros.FakeStepInput(closeAfter = if (serial == "B") 1 else null) }
        val task = keys(com.programmersbox.scrcpyviewer.actions.macros.Key(4), com.programmersbox.scrcpyviewer.actions.macros.Key(3))
        val b = macroEvents(r, task, "B").last()
        assertTrue(b is JobEvent.Failure && b.reason.startsWith("Step 2:"), "$b")
        assertEquals(JobEvent.Exit(0), macroEvents(r, task, "A").last())
    }
}
