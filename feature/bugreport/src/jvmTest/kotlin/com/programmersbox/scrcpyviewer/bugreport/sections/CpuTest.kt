package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CpuTest {
    private val dir: Path = createTempDirectory("cpu-test")

    // Each read gets its own zip: the cache is keyed by path and modified time, which two quick writes can share.
    private var reads = 0

    private fun read(
        services: String = "",
        sections: String = "",
        commandLine: String = "console=tty0",
        props: Map<String, String> = emptyMap(),
        files: List<Pair<String, String>> = emptyList(),
    ): CpuData? {
        val text = "== dumpstate: 2026-12-01 04:06:31\n" +
            "Kernel: Linux version 4.19.191\n" +
            "Command line: $commandLine\n\n" +
            "------ DUMPSYS CRITICAL (/system/bin/dumpsys) ------\n" + services +
            "------ 0.5s was the duration of 'DUMPSYS CRITICAL' ------\n" + sections
        val zip = writeFixtureZip(
            dir.resolve("r${reads++}.zip"),
            "main_entry.txt" to "m.txt", "m.txt" to text, *files.toTypedArray(),
        )
        var data: CpuData? = null
        runTest { BugReportFile.open(zip, dir.resolve("cache")).use { data = readCpu(it, props) } }
        return data
    }

    // Lines from the NUU report.
    private val nuu = "DUMP OF SERVICE CRITICAL cpuinfo:\n" +
        "Load: 11.32 / 12.14 / 12.82\n" +
        "CPU usage from 91395ms to 11257ms ago (2026-12-01 04:05:01.731 to 2026-12-01 04:06:21.868):\n" +
        "  4.8% 9273/com.gabb.child: 3.3% user + 1.5% kernel / faults: 7899 minor\n" +
        "  2% 1202/system_server: 0.9% user + 1% kernel / faults: 1209 minor\n" +
        "  0.5% 984/llkd: 0.1% user + 0.4% kernel\n" +
        "  0.6% 1399/com.android.systemui: 0.5% user + 0.1% kernel / faults: 911 minor\n" +
        "  0% 11732/com.android.webview:webview_service: 0% user + 0% kernel / faults: 2463 minor\n"

    // Lines from the Galaxy A15 report.
    private val a15 = "DUMP OF SERVICE CRITICAL cpuinfo:\n" +
        "Service host process PID: 1886\n" +
        "Load: 24.45 / 24.7 / 25.2\n" +
        "CPU usage from 162693ms to 61284ms ago (2026-11-30 17:25:44.989 to 2026-11-30 17:27:26.397):\n" +
        "  5.3% 1886/system_server: 2.7% user + 2.5% kernel / faults: 7461 minor 64 major\n" +
        "  1.3% 2758/com.android.systemui: 0.8% user + 0.5% kernel / faults: 1698 minor 51 major\n"

    private fun psi(kind: String, some: String, full: String? = null) =
        "------ PSI $kind (/proc/pressure/$kind) ------\n" +
            "some $some total=1829902485\n" + (full?.let { "full $it total=14994911\n" } ?: "") + "\n" +
            "------ 0.002s was the duration of 'PSI $kind' ------\n"

    @Test
    fun nuuLoadTopAndCores() {
        val d = assertNotNull(read(nuu, commandLine = "console=tty0 androidboot.hardware=mt6761 maxcpus=8 loop.max_part=7"))
        assertEquals(Triple(11.32, 12.14, 12.82), d.load)
        assertEquals(8, d.cores, "maxcpus= on the kernel command line")
        assertEquals("04:05:01 to 04:06:21", d.window)
        assertEquals(CpuProcess("com.gabb.child", 9273, 4.8, 3.3, 1.5), d.top[0])
        assertEquals(listOf("com.gabb.child", "system_server", "com.android.systemui", "llkd", "com.android.webview:webview_service"), d.top.map { it.name }, "highest first")
        assertNull(d.cpu)
    }

    @Test
    fun a15LoadAndTop() {
        val d = assertNotNull(read(a15))
        assertEquals(Triple(24.45, 24.7, 25.2), d.load)
        assertEquals("17:25:44 to 17:27:26", d.window)
        assertEquals(CpuProcess("system_server", 1886, 5.3, 2.7, 2.5), d.top[0])
        assertNull(d.cores, "no command line count, no cpuinfo file, no top header")
    }

    @Test
    fun pressureUsesSomeLines() {
        val d = assertNotNull(
            read(
                sections = psi("cpu", "avg10=7.28 avg60=2.65 avg300=2.63") +
                    psi("memory", "avg10=0.59 avg60=0.28 avg300=0.09", "avg10=0.45 avg60=0.14 avg300=0.03") +
                    psi("io", "avg10=1.86 avg60=0.68 avg300=0.66", "avg10=0.00 avg60=0.00 avg300=0.00"),
            ),
        )
        assertEquals(Pressure(7.28, 2.65, 2.63), d.cpu)
        assertEquals(Pressure(0.59, 0.28, 0.09), d.memory)
        assertEquals(Pressure(1.86, 0.68, 0.66), d.io)
        assertNull(d.load)
        assertEquals(emptyList(), d.top)
    }

    @Test
    fun rowWithoutFaultsParses() {
        val d = assertNotNull(read("DUMP OF SERVICE cpuinfo:\n  0.4% 1392/hif_thread: 0% user + 0.4% kernel\n"))
        assertEquals(listOf(CpuProcess("hif_thread", 1392, 0.4, 0.0, 0.4)), d.top)
        assertNull(d.window)
    }

    @Test
    fun topKeepsTenHighest() {
        val rows = (1..14).joinToString("") { "  $it% ${100 + it}/proc$it: $it% user + 0% kernel\n" }
        val d = assertNotNull(read("DUMP OF SERVICE cpuinfo:\nLoad: 1.0 / 1.0 / 1.0\n$rows"))
        assertEquals((14 downTo 5).map { "proc$it" }, d.top.map { it.name })
    }

    @Test
    fun blockWithDataIsUsed() {
        // An empty CRITICAL block first, the data in the NORMAL one.
        val d = assertNotNull(read("DUMP OF SERVICE CRITICAL cpuinfo:\nService host process PID: 1\nDUMP OF SERVICE cpuinfo:\n" + nuu.substringAfter('\n')))
        assertEquals(Triple(11.32, 12.14, 12.82), d.load)
    }

    @Test
    fun coresFromProcCpuinfo() {
        val cpuinfo = (0..7).joinToString("") { "processor\t: $it\nBogoMIPS\t: 26.00\n\n" }
        val d = assertNotNull(read(a15, files = listOf("FS/proc/cpuinfo" to cpuinfo)))
        assertEquals(8, d.cores)
    }

    @Test
    fun coresFromTopHeader() {
        val top = "------ CPU INFO (top -b -n 1 -H -s 6 -o pid,tid,user,pr,ni,%cpu,s,virt,res,pcy,cmd,name) ------\n" +
            "Threads: 4629 total,   4 running, 4624 sleeping,   0 stopped,   1 zombie\n" +
            "800%cpu  67%user   2%nice  88%sys 627%idle   0%iow  13%irq   3%sirq   0%host\n" +
            "------ 1.044s was the duration of 'CPU INFO' ------\n"
        val d = assertNotNull(read(a15, sections = top))
        assertEquals(8, d.cores)
    }

    @Test
    fun noCpuInfoAndNoPressureIsNull() {
        assertNull(read("DUMP OF SERVICE window:\n  mCurrentFocus=null\n", commandLine = "maxcpus=8"))
    }
}
