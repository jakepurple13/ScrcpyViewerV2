package com.programmersbox.scrcpyviewer.bugreport.trace

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Runs a real trace_processor_shell. Local only, skipped unless `-PtraceProcessor=PATH` names a downloaded binary
 * (system property `scrcpyviewer.traceProcessor`). `-PtraceProcessorTrace=PATH` adds a real .pftrace to load.
 */
class TraceProcessorSessionIntegrationTest {
    private val binary: Path? = System.getProperty("scrcpyviewer.traceProcessor")?.let(Path::of)?.takeIf(Files::exists)
    private val realTrace: Path? = System.getProperty("scrcpyviewer.traceProcessorTrace")?.let(Path::of)?.takeIf(Files::exists)
    private val dir = Files.createTempDirectory("tp-integration")

    @AfterTest
    fun tearDown() {
        dir.toFile().deleteRecursively()
    }

    @Test
    fun queriesAJsonTrace() {
        assumeTrue("no -PtraceProcessor", binary != null)
        val trace = dir.resolve("tiny.json").apply {
            writeText(
                """{"traceEvents":[
                  {"name":"doFrame","ph":"X","ts":0,"dur":16000,"pid":1,"tid":1},
                  {"name":"binder","ph":"X","ts":2000,"dur":500,"pid":1,"tid":1}
                ]}""",
            )
        }
        runBlocking {
            TraceProcessorSession.start(binary!!, trace).use { session ->
                println("trace processor ${session.version}")
                assertContains(session.version.orEmpty(), "v59.1")
                val rows = session.query("SELECT name, dur, dur / 1000.0 AS ms FROM slice ORDER BY ts")
                assertEquals(listOf("name", "dur", "ms"), rows.columns)
                assertEquals(listOf<Any?>("doFrame", 16_000_000L, 16_000.0), rows.rows[0])
                assertEquals("binder", rows.rows[1][0])
                assertFailsWith<QueryException> { session.query("SELECT * FROM no_such_table") }
            }
        }
    }

    @Test
    fun loadsTheRealTrace() {
        assumeTrue("no -PtraceProcessor and -PtraceProcessorTrace", binary != null && realTrace != null)
        runBlocking {
            val session = TraceProcessorSession.start(binary!!, realTrace!!)
            val pid = session.pid
            session.use {
                val slices = it.query("SELECT count(*) AS n FROM slice").rows.single().single()
                // The hand-check trace (Galaxy A15 bug report) has no atrace slices, only scheduling and counters.
                val sched = it.query("SELECT count(*) AS n FROM sched").rows.single().single()
                println("slices: $slices, sched: $sched")
                assertTrue(assertIs<Long>(slices) >= 0)
                assertTrue(assertIs<Long>(sched) > 0)
            }
            assertFalse(ProcessHandle.of(pid).map { it.isAlive }.orElse(false), "trace_processor_shell outlived close()")
        }
    }

    @Test
    fun aTakenPortMovesToANewOneInsteadOfQueryingTheOtherTrace() {
        assumeTrue("no -PtraceProcessor", binary != null)
        fun jsonTrace(name: String) = dir.resolve("$name.json").apply {
            writeText("""{"traceEvents":[{"name":"$name","ph":"X","ts":0,"dur":10,"pid":1,"tid":1}]}""")
        }
        val first = jsonTrace("first")
        val second = jsonTrace("second")
        runBlocking {
            TraceProcessorSession.start(binary!!, first).use { a ->
                val ports = ArrayDeque(listOf(a.port, freeLoopbackPort()))
                TraceProcessorSession.start(
                    command = { port -> serverCommand(binary, second, port) },
                    traceName = second.toString(),
                    onProgress = {},
                    pickPort = { ports.removeFirst() },
                ).use { b ->
                    assertTrue(ports.isEmpty(), "didn't retry on a new port")
                    assertEquals("second", b.query("SELECT name FROM slice").rows.single().single())
                    assertEquals("first", a.query("SELECT name FROM slice").rows.single().single())
                }
            }
        }
    }

    @Test
    fun unparseableTraceFailsToStart() {
        assumeTrue("no -PtraceProcessor", binary != null)
        val trace = dir.resolve("garbage.pftrace").apply { writeText("this is not a trace\n".repeat(100)) }
        val e = assertFailsWith<TraceProcessorStartException> { runBlocking { TraceProcessorSession.start(binary!!, trace).close() } }
        println("start failure: ${e.message}")
    }
}
