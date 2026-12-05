package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TraceTest {
    private val dir: Path = createTempDirectory("trace-test")
    private var reads = 0

    private val dirName = "FS/data/misc/perfetto-traces/"
    private val serialize =
        "------ SERIALIZE PERFETTO TRACE (perfetto --save-all-for-bugreport) ------\n" +
            "------ 0.1s was the duration of 'SERIALIZE PERFETTO TRACE' ------\n"

    private fun read(main: String = "== dumpstate: 2026-12-01 04:06:31\n\n", vararg extra: Pair<String, String>): TraceData {
        val zip = writeFixtureZip(
            dir.resolve("t${reads++}.zip"),
            "main_entry.txt" to "m.txt", "m.txt" to main, *extra,
        )
        var data: TraceData? = null
        runTest { BugReportFile.open(zip, dir.resolve("cache")).use { data = readTraces(it) } }
        return data!!
    }

    @Test
    fun `lists traces with the bugreport one first and plain names`() {
        val data = read(
            extra = arrayOf(
                "${dirName}old.perfetto-trace" to "o",
                "${dirName}bugreport/systrace.pftrace" to "abc",
                "${dirName}notes.txt" to "n",
                "other/x.pftrace" to "x",
            ),
        )
        assertEquals(listOf("systrace.pftrace", "old.perfetto-trace"), data.traces.map { it.name })
        assertEquals("${dirName}bugreport/systrace.pftrace", data.traces[0].entry)
        assertEquals(3L, data.traces[0].bytes)
        assertNull(data.reason)
    }

    @Test
    fun `failed perfetto command in the log is SaveFailed`() {
        val data = read(
            extra = arrayOf(
                "dumpstate_log.txt" to "*** command 'perfetto --save-for-bugreport' failed: exit code 1\n",
            ),
        )
        assertEquals(emptyList(), data.traces)
        assertEquals(NoTraceReason.SaveFailed, data.reason)
    }

    @Test
    fun `a failed save wins over the serialize section`() {
        val data = read(
            main = "== dumpstate: 2026-12-01 04:06:31\n\n$serialize",
            extra = arrayOf(
                "dumpstate_log.txt" to "*** command 'perfetto --save-for-bugreport' failed: exit code 1\n",
            ),
        )
        assertEquals(NoTraceReason.SaveFailed, data.reason)
    }

    @Test
    fun `serialize section without a trace is NothingRecorded`() {
        val data = read(main = "== dumpstate: 2026-12-01 04:06:31\n\n$serialize")
        assertEquals(NoTraceReason.NothingRecorded, data.reason)
    }

    @Test
    fun `neither is NotCollected`() {
        assertEquals(NoTraceReason.NotCollected, read().reason)
    }
}
