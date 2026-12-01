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

class PowerTest {
    private val dir: Path = createTempDirectory("power-test")

    // Each read gets its own zip: the cache is keyed by path and modified time, which two quick writes can share.
    private var reads = 0

    /**
     * [services] in the plain DUMPSYS section; [critical], when given, in a DUMPSYS CRITICAL section after it;
     * [extra] (other `------ … ------` sections) after both.
     */
    private fun read(services: String, critical: String? = null, extra: String = ""): PowerData? {
        val text = "== dumpstate: 2026-12-01 04:06:31\n\n" +
            "------ DUMPSYS (/system/bin/dumpsys) ------\n" + services +
            "------ 0.5s was the duration of 'DUMPSYS' ------\n" +
            (critical?.let {
                "------ DUMPSYS CRITICAL (/system/bin/dumpsys) ------\n" + it +
                    "------ 0.1s was the duration of 'DUMPSYS CRITICAL' ------\n"
            } ?: "") + extra
        val zip = writeFixtureZip(dir.resolve("r${reads++}.zip"), "main_entry.txt" to "m.txt", "m.txt" to text)
        var data: PowerData? = null
        runTest { BugReportFile.open(zip, dir.resolve("cache")).use { data = readPower(it) } }
        return data
    }

    private fun service(name: String, body: String) =
        "-------------------------------------------------------------------------------\n" +
            "DUMP OF SERVICE $name:\n" + body +
            "--------- 0.003s was the duration of dumpsys $name, ending at: 2026-12-01 04:08:15\n"

    // The NUU report's battery block.
    private val nuuBattery = service(
        "battery",
        "Current Battery Service state:\n" +
            "  AC powered: false\n" +
            "  USB powered: true\n" +
            "  Wireless powered: false\n" +
            "  Max charging current: 500000\n" +
            "  Max charging voltage: 5000000\n" +
            "  Charge counter: 2180040\n" +
            "  status: 2\n" +
            "  health: 2\n" +
            "  present: true\n" +
            "  level: 74\n" +
            "  scale: 100\n" +
            "  voltage: 4413\n" +
            "  temperature: 327\n" +
            "  technology: Li-ion\n",
    )

    // The Galaxy A15 report's battery block (shortened): Samsung reports 0 for the charger's limits.
    private val a15Battery = service(
        "battery",
        "Service host process PID: 1886\n" +
            "Current Battery Service state:\n" +
            "  AC powered: false\n" +
            "  USB powered: true\n" +
            "  Wireless powered: false\n" +
            "  Dock powered: false\n" +
            "  Max charging current: 0\n" +
            " Time when the latest updated value of the Max charging current was sent via battery changed broadcast: 0\n" +
            "  Max charging voltage: 0\n" +
            "  Charge counter: 1685700\n" +
            "  status: 2\n" +
            "  health: 2\n" +
            "  present: true\n" +
            "  level: 90\n" +
            "  scale: 100\n" +
            "  voltage: 4336\n" +
            " Time when the latest updated value of the voltage was sent via battery changed broadcast: 0\n" +
            " The last voltage value sent via the battery changed broadcast: 4336\n" +
            "  temperature: 320\n" +
            "  technology: Li-ion\n" +
            "  Charging state: 0\n",
    )

    private fun power(wakefulness: String, locks: Int) = service(
        "power",
        "POWER MANAGER (dumpsys power)\n\n" +
            "Power Manager State:\n" +
            "  mDirty=0x0\n" +
            "  mWakefulness=$wakefulness\n" +
            "  mWakefulnessChanging=false\n\n" +
            "Wake Locks: size=$locks\n" +
            (if (locks > 0) "  PARTIAL_WAKE_LOCK              'AudioIn' ACQ=-5s411ms (uid=1041 ws=WorkSource{2000})\n" else "") +
            "\nSuspend Blockers: size=4\n",
    )

    private fun deviceidle(deep: String, light: String) = service(
        "deviceidle",
        "  Settings:\n    light_after_inactive_to=+3m0s0ms\n" +
            "  mState=$deep mLightState=$light\n" +
            "  Display:\n    mState=ON\n",
    )

    // Two-space `JOB #` lines under "Registered N jobs:", as in both reports; A15 also lists namespaced jobs.
    private val jobs = service(
        "jobscheduler",
        "Settings:\n  min_ready_non_active_jobs_count=5\n" +
            "Registered 3 jobs:\n" +
            "  JOB #1000/1: 5bbeaa7 com.android.providers.settings/.WriteFallbackSettingsFilesJobService\n" +
            "    u0a1 tag=*job*/com.android.providers.settings/.WriteFallbackSettingsFilesJobService\n" +
            "    Source: uid=1000 user=0 pkg=com.android.providers.settings\n" +
            "  JOB #1000/800: 29e4ea4 android/com.android.server.pm.BackgroundDexOptService\n" +
            "    Source: uid=1000 user=0 pkg=android\n" +
            "  JOB androidx.work.systemjobscheduler:u0a216/4: 3c1e android/com.example.Worker\n" +
            "    Source: uid=10216 user=0 pkg=com.example\n" +
            "ConnectivityController:\n" +
            "Active jobs:\n" +
            "  Slot #0: inactive since -1m\n" +
            "Recently completed jobs:\n" +
            "    JOB #u0a12/5: 1234 com.example/.Job\n",
    )

    // The NUU report's KERNEL WAKE SOURCES table: tab separated, a header row naming the columns.
    private val wakeSources = "------ KERNEL WAKE SOURCES (/d/wakeup_sources) ------\n" +
        "name\t\tactive_count\tevent_count\twakeup_count\texpire_count\tactive_since\ttotal_time\tmax_time\tlast_change\tprevent_suspend_time\n" +
        "WLAN rx_thread\t87435\t\t87435\t\t7184\t\t0\t\t0\t\t8983\t\t6\t\t61682313\t\t0\n" +
        "WLAN hif_thread\t643988\t\t643988\t\t30095\t\t0\t\t0\t\t374912\t\t61\t\t61682327\t\t0\n" +
        "WLAN main_thread\t563022\t\t563022\t\t34072\t\t0\t\t0\t\t128569\t\t35\t\t61682327\t\t0\n" +
        "WLAN Timer  \t2346\t\t2346\t\t470\t\t0\t\t0\t\t1067553\t\t4096\t\t61589469\t\t0\n" +
        "WLAN timeout\t76738\t\t754017\t\t44348\t\t76737\t\t841\t\t15457972\t\t7951\t\t61681497\t\t0\n" +
        "WLAN interrupt\t510450\t\t510450\t\t24486\t\t0\t\t0\t\t172401\t\t169\t\t61682327\t\t0\n" +
        "rawbulk-gps \t0\t\t0\t\t0\t\t0\t\t0\t\t0\t\t0\t\t0\t\t0\n" +
        "USB suspend lock\t5\t\t5\t\t0\t\t0\t\t1036079\t\t31636988\t\t13068926\t\t60646259\t\t0\n" +
        "sync_time   \t18089\t\t18091\t\t216\t\t0\t\t0\t\t16876\t\t13\t\t61680348\t\t0\n" +
        "mt635x-auxadc\t10040\t\t10040\t\t10040\t\t0\t\t0\t\t100\t\t1\t\t61680348\t\t0\n" +
        "NETLINK\t7415\t\t7415\t\t7415\t\t0\t\t0\t\t200\t\t1\t\t61680348\t\t0\n" +
        "alarmtimer\t300\t\t300\t\t300\t\t0\t\t0\t\t20\t\t1\t\t61680348\t\t0\n" +
        "eint\t100\t\t100\t\t100\t\t0\t\t0\t\t20\t\t1\t\t61680348\t\t0\n" +
        "------ 0.002s was the duration of 'KERNEL WAKE SOURCES' ------\n"

    @Test
    fun nuuBatteryFacts() {
        val p = assertNotNull(read(nuuBattery))
        assertEquals(Charger.Usb, p.charger)
        assertEquals(500, p.maxCurrentMa)
        assertEquals(5000, p.maxVoltageMv)
        assertEquals(4413, p.voltageMv)
        assertEquals("Good", p.health)
        assertEquals("Li-ion", p.technology)
        assertEquals(32.7, assertNotNull(p.tempC), 0.001)
        assertEquals(74, p.level)
        assertNull(p.awake)
        assertNull(p.jobs)
        assertEquals(emptyList<WakeSource>(), p.wakeSources)
    }

    @Test
    fun samsungZeroLimitsAreNotReported() {
        val p = assertNotNull(read(a15Battery))
        assertEquals(Charger.Usb, p.charger)
        assertNull(p.maxCurrentMa, "0 µA is no value")
        assertNull(p.maxVoltageMv, "0 µV is no value")
        assertEquals(4336, p.voltageMv, "the voltage line, not the broadcast lines")
        assertEquals(32.0, assertNotNull(p.tempC), 0.001)
        assertEquals(90, p.level)
    }

    @Test
    fun chargerKinds() {
        fun charger(ac: Boolean, usb: Boolean, wireless: Boolean, dock: Boolean?) = read(
            service(
                "battery",
                "Current Battery Service state:\n  AC powered: $ac\n  USB powered: $usb\n  Wireless powered: $wireless\n" +
                    (dock?.let { "  Dock powered: $it\n" } ?: "") + "  level: 50\n",
            ),
        )?.charger
        assertEquals(Charger.None, charger(false, false, false, false))
        assertEquals(Charger.None, charger(false, false, false, null))
        assertEquals(Charger.Ac, charger(true, false, false, null))
        assertEquals(Charger.Wireless, charger(false, false, true, false))
        assertEquals(Charger.Dock, charger(false, false, false, true))
    }

    @Test
    fun sentinelsAreNotReported() {
        val p = assertNotNull(
            read(
                service(
                    "battery",
                    "Current Battery Service state:\n  USB powered: true\n  Max charging current: 2147483647\n" +
                        "  Max charging voltage: -2147483648\n  voltage: 0\n  health: 9\n  temperature: -2147483648\n",
                ),
            ),
        )
        assertNull(p.maxCurrentMa)
        assertNull(p.maxVoltageMv)
        assertNull(p.voltageMv)
        assertNull(p.health, "unknown health code")
        assertNull(p.tempC)
    }

    @Test
    fun healthCodes() {
        val names = (1..7).map { code ->
            read(service("battery", "Current Battery Service state:\n  health: $code\n"))?.health
        }
        assertEquals(listOf("Unknown", "Good", "Overheat", "Dead", "Over voltage", "Failure", "Cold"), names)
    }

    @Test
    fun wakefulnessAndWakeLocksFromTheBlockThatHasThem() {
        // NUU dumps power at CRITICAL (1 lock held) and NORMAL (0): NORMAL is the later snapshot, so it wins.
        val p = assertNotNull(read(power("Awake", 0), critical = power("Asleep", 1)))
        assertEquals("Awake", p.awake)
        assertEquals(0, p.wakeLocksHeld)
        val q = assertNotNull(read(power("Dozing", 0)))
        assertEquals("Dozing", q.awake)
        assertEquals(0, q.wakeLocksHeld)
    }

    @Test
    fun dozeStates() {
        val active = assertNotNull(read(deviceidle("ACTIVE", "ACTIVE")))
        assertEquals("ACTIVE", active.deepIdle)
        assertEquals("ACTIVE", active.lightIdle)
        val idle = assertNotNull(read(deviceidle("IDLE", "OVERRIDE")))
        assertEquals("IDLE", idle.deepIdle, "the deviceidle line, not the display's mState=ON below")
        assertEquals("OVERRIDE", idle.lightIdle)
        val light = assertNotNull(read(deviceidle("INACTIVE", "IDLE_MAINTENANCE")))
        assertEquals("INACTIVE", light.deepIdle)
        assertEquals("IDLE_MAINTENANCE", light.lightIdle)
    }

    @Test
    fun latestSnapshotWinsForEveryService() {
        fun battery(level: Int) = service("battery", "Current Battery Service state:\n  USB powered: true\n  level: $level\n")
        fun jobList(n: Int) =
            service("jobscheduler", "Registered $n jobs:\n" + (1..n).joinToString("") { "  JOB #1000/$it: a b/.J\n" })
        val p = assertNotNull(
            read(
                battery(80) + deviceidle("ACTIVE", "ACTIVE") + jobList(2),
                critical = battery(79) + deviceidle("IDLE", "IDLE") + jobList(1),
            ),
        )
        assertEquals(80, p.level)
        assertEquals("ACTIVE", p.deepIdle)
        assertEquals("ACTIVE", p.lightIdle)
        assertEquals(2, p.jobs)
    }

    @Test
    fun dozeEnabledFlags() {
        fun idle(light: Boolean, deep: Boolean) = service(
            "deviceidle",
            "  mLightEnabled=$light  mDeepEnabled=$deep\n  mForceIdle=false\n  mState=ACTIVE mLightState=ACTIVE\n",
        )
        // The NUU report's line.
        val nuu = assertNotNull(read(idle(light = false, deep = false)))
        assertEquals(false, nuu.lightEnabled)
        assertEquals(false, nuu.deepEnabled)
        assertEquals("ACTIVE", nuu.deepIdle)
        val mixed = assertNotNull(read(idle(light = true, deep = false)))
        assertEquals(true, mixed.lightEnabled)
        assertEquals(false, mixed.deepEnabled)
        val none = assertNotNull(read(deviceidle("ACTIVE", "ACTIVE")))
        assertEquals(null, none.lightEnabled)
        assertEquals(null, none.deepEnabled)
    }

    @Test
    fun jobCountAtTheRegisteredLevel() {
        val p = assertNotNull(read(jobs))
        assertEquals(3, p.jobs, "registered jobs, namespaced ones too; not recently completed ones")
    }

    @Test
    fun jobCountWithUnindentedJobs() {
        val p = assertNotNull(
            read(
                service(
                    "jobscheduler",
                    "Registered 2 jobs:\n" +
                        "JOB #u0a1/1: 1 com.a/.Job\n" +
                        "  Source: uid=10001 user=0 pkg=com.a\n" +
                        "JOB #u0a2/2: 2 com.b/.Job\n" +
                        "  Source: uid=10002 user=0 pkg=com.b\n" +
                        "\n" +
                        "ConnectivityController:\n" +
                        "  JOB #u0a3/3: 3 com.c/.Job\n",
                ),
            ),
        )
        assertEquals(2, p.jobs)
    }

    @Test
    fun jobCountWithoutAHeaderCountsShallowJobs() {
        val p = assertNotNull(
            read(service("jobscheduler", "  JOB #1/1: 1 a/.J\n    Source: x\n  JOB #1/2: 2 a/.K\n    JOB #9/9: nested\n")),
        )
        assertEquals(2, p.jobs)
    }

    @Test
    fun registeredZeroJobs() {
        assertEquals(0, read(service("jobscheduler", "Registered 0 jobs:\nConnectivityController:\n"))?.jobs)
    }

    @Test
    fun wakeSourceTable() {
        val p = assertNotNull(read("", extra = wakeSources))
        assertEquals(8, p.wakeSources.size, "top 8")
        assertEquals(
            listOf(
                "WLAN timeout", "WLAN main_thread", "WLAN hif_thread", "WLAN interrupt",
                "mt635x-auxadc", "NETLINK", "WLAN rx_thread", "WLAN Timer",
            ),
            p.wakeSources.map { it.name },
            "most wakeups first, names trimmed",
        )
        assertEquals(WakeSource("WLAN timeout", 44348, 15457972), p.wakeSources.first())
    }

    @Test
    fun wakeSourcesWithoutTotalTime() {
        val table = "------ KERNEL WAKE SOURCES (/d/wakeup_sources) ------\n" +
            "name\t\twakeup_count\tactive_count\n" +
            "eint\t12\t\t3\n" +
            "idle\t0\t\t9\n" +
            "------ 0.002s was the duration of 'KERNEL WAKE SOURCES' ------\n"
        val p = assertNotNull(read("", extra = table))
        assertEquals(listOf(WakeSource("eint", 12, null)), p.wakeSources, "no total_time column; 0 wakeups left out")
    }

    @Test
    fun missingWakeTableStillGivesTheRest() {
        val p = assertNotNull(read(a15Battery + power("Awake", 0) + deviceidle("ACTIVE", "ACTIVE") + jobs))
        assertEquals(emptyList<WakeSource>(), p.wakeSources)
        assertEquals(Charger.Usb, p.charger)
        assertEquals("Awake", p.awake)
        assertEquals(0, p.wakeLocksHeld)
        assertEquals("ACTIVE", p.deepIdle)
        assertEquals(3, p.jobs)
    }

    @Test
    fun nothingToRead() {
        assertNull(read(service("wifi", "Wi-Fi is enabled\n")))
    }
}
