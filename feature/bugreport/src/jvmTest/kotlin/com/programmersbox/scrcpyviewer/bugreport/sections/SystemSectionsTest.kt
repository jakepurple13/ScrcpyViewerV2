package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.textOf
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SystemSectionsTest {
    private val dir: Path = createTempDirectory("system-test")
    private val cache: Path = dir.resolve("cache")

    private fun service(name: String, body: String) = "DUMP OF SERVICE $name:\n$body\n"

    private fun wrap(vararg services: String, extra: String = ""): String =
        "== dumpstate: 2026-11-30 11:50:00\n\n" + extra +
            "------ DUMPSYS (/system/bin/dumpsys) ------\n" + services.joinToString("") +
            "------ 0.5s was the duration of 'DUMPSYS' ------\n"

    private fun zip(text: String): Path =
        writeFixtureZip(dir.resolve("r.zip"), "main_entry.txt" to "m.txt", "m.txt" to text)

    private val pkg = service("package", """
Unknown preamble line
Packages:
  Package [com.example.shop] (4f1c2a0):
    userId=10150
    versionCode=4120 minSdk=24 targetSdk=34
    versionName=4.12.0
    lastUpdateTime=2026-11-30 09:02:11
    flags=[ DEBUGGABLE HAS_CODE ALLOW_CLEAR_USER_DATA ]
  Package [android] (aa11bb2):
    versionCode=34 minSdk=34 targetSdk=34
    versionName=14
    pkgFlags=[ SYSTEM HAS_CODE ]
  Package [com.example.alpha] (11aa22b):
    versionCode=7 minSdk=21 targetSdk=33
    versionName=0.7
    flags=[ HAS_CODE ]
Shared users:
  SharedUser [x] (1):
    versionCode=99
""".trim())

    private val conn = service("connectivity", """
Active default network: 100
NetworkAgentInfo{network{100}  handle{1} ni{[type: WIFI[], state: CONNECTED/CONNECTED, extra: "HomeNet", roaming: false]}}
Private DNS mode: opportunistic
Events:
  11-30 09:15:02.123 - CONNECTED wifi validated
garbage line
""".trim())

    private val net = service("netstats", """
  ident=[{type=WIFI}] uid=10150 set=DEFAULT tag=0x0
    NetworkStatsHistory: bucketDuration=3600
    st=1000 rb=500 rp=3 tb=250 tp=2 op=0
  ident=[{type=WIFI}] uid=10200 set=DEFAULT tag=0x0
    st=1000 rb=10 rp=1 tb=5 tp=1 op=0
""".trim())

    private val disk = service("diskstats", """
Data-Free: 29812345K / 128000000K total = 23% free
App Size: 4000
App Data Size: 3000
Photos Size: 2000
Videos Size: 1000
Audio Size: 0
Downloads Size: 500
System Size: 600
Other Size: 700
Package Names: ["com.a", "com.b", "com.c"]
App Sizes: [10, 30, 20]
nonsense
""".trim())

    private val thermal = service("thermalservice", """
IsStatusOverride: false
Thermal Status: 0
Current temperatures from HAL:
	Temperature{mValue=41.2, mType=0, mName=CPU0, mStatus=0}
	Temperature{mValue=30.5, mType=3, mName=battery, mStatus=0}
Current cooling devices from HAL:
	CoolingDevice{mValue=0, mType=1, mName=fan}
HAL Thermal Thresholds:
	TemperatureThreshold{mType=0, mName=CPU0, mHotThrottlingThresholds=[NaN, 80.0, 85.0, 90.0]}
""".trim())

    private val kernel = "------ KERNEL LOG (dmesg) ------\n[    0.000] Booting\n[    1.234] something\n------ 0.1s was the duration of 'KERNEL LOG' ------\n"

    @Test
    fun appsParsedUserFirstThenSystem() = runTest {
        BugReportFile.open(zip(wrap(pkg)), cache).use { f ->
            val apps = assertNotNull(readApps(f))
            assertEquals(listOf("com.example.alpha", "com.example.shop", "android"), apps.map { it.pkg })
            val shop = apps.first { it.pkg == "com.example.shop" }
            assertEquals("4.12.0", shop.versionName)
            assertEquals(4120L, shop.versionCode)
            assertEquals(34, shop.targetSdk)
            assertEquals("2026-11-30 09:02:11", shop.lastUpdate)
            assertEquals(true, shop.debuggable)
            assertEquals(false, shop.system)
            assertEquals(true, apps.first { it.pkg == "android" }.system)
        }
    }

    @Test
    fun networkReadsCurrentDnsEventsAndDataUse() = runTest {
        BugReportFile.open(zip(wrap(conn, net)), cache).use { f ->
            val n = assertNotNull(readNetwork(f))
            assertEquals("Wi-Fi HomeNet", n.current)
            assertEquals("opportunistic", n.privateDns)
            assertEquals(listOf("11-30 09:15:02.123" to "CONNECTED wifi validated"), n.events)
            assertEquals(listOf("uid 10150" to 750L, "uid 10200" to 15L), n.dataUse)
        }
    }

    @Test
    fun storageReadsDiskstats() = runTest {
        BugReportFile.open(zip(wrap(disk)), cache).use { f ->
            val s = assertNotNull(readStorage(f))
            assertEquals(128000000L * 1024, s.totalBytes)
            assertEquals((128000000L - 29812345L) * 1024, s.usedBytes)
            assertEquals("App" to 4000L, s.categories.first())
            assertEquals(8, s.categories.size)
            assertEquals(listOf("com.b" to 30L, "com.c" to 20L, "com.a" to 10L), s.largestApps)
        }
    }

    @Test
    fun heatReadsStatusSensorsAndThreshold() = runTest {
        BugReportFile.open(zip(wrap(thermal)), cache).use { f ->
            val h = assertNotNull(readHeat(f))
            assertEquals("none", h.status)
            assertEquals(ThermalSensor("CPU0", 41.2, 80.0), h.sensors.first())
            assertNull(h.sensors.first { it.name == "battery" }.throttleAt)
            assertEquals(2, h.sensors.size)
        }
    }

    @Test
    fun kernelLogIsTheSection() = runTest {
        BugReportFile.open(zip(wrap(extra = kernel)), cache).use { f ->
            val s = assertNotNull(readKernelLog(f))
            assertTrue(f.textOf(s).contains("Booting"))
        }
    }

    private val lastKmsg = "------ LAST KMSG (/sys/fs/pstore/console-ramoops-0) ------\n[  536.85] charger: set tick time\n" +
        "[  537.01] TZDEV ERR open failed\n------ 0.002s was the duration of 'LAST KMSG' ------\n"

    @Test
    fun kernelLogsReadBothBoots() = runTest {
        BugReportFile.open(zip(wrap(extra = kernel + lastKmsg)), cache).use { f ->
            val k = assertNotNull(readKernelLogs(f))
            assertEquals(listOf("[    0.000] Booting", "[    1.234] something"), k.thisBoot)
            assertEquals(listOf("[  536.85] charger: set tick time", "[  537.01] TZDEV ERR open failed"), k.previousBoot)
        }
    }

    @Test
    fun noLastKmsgMeansNoPreviousBoot() = runTest {
        BugReportFile.open(zip(wrap(extra = kernel)), cache).use { f ->
            val k = assertNotNull(readKernelLogs(f))
            assertEquals(2, k.thisBoot?.size)
            assertNull(k.previousBoot)
        }
    }

    @Test
    fun lastKmsgAloneIsNotTakenForThisBoot() = runTest {
        BugReportFile.open(zip(wrap(extra = lastKmsg)), cache).use { f ->
            assertNull(readKernelLog(f), "KERNEL LOG never falls back to another section")
            val k = assertNotNull(readKernelLogs(f))
            assertNull(k.thisBoot)
            assertEquals(2, k.previousBoot?.size)
        }
        BugReportFile.open(zip(wrap(extra = kernel.replace("KERNEL LOG", "KERNEL LOG EXTRA"))), cache).use { f ->
            assertNull(readKernelLog(f), "a section whose title only starts with KERNEL LOG")
        }
    }

    @Test
    fun kernelLevels() {
        assertEquals(KernelLevel.Error, kernelLevel("<3>[ 1.0] bad", words = false))
        assertEquals(KernelLevel.Warn, kernelLevel("<4>[ 1.0] hmm", words = false))
        assertEquals(KernelLevel.Plain, kernelLevel("<6>[ 1.0] an error here", words = true), "a priority wins over words")
        assertEquals(KernelLevel.Plain, kernelLevel("[ 1.0] open failed", words = false), "words only for the previous boot")
        assertEquals(KernelLevel.Error, kernelLevel("[ 1.0] TZDEV ERR open", words = true))
        assertEquals(KernelLevel.Error, kernelLevel("[ 1.0] Kernel panic - not syncing", words = true))
        assertEquals(KernelLevel.Warn, kernelLevel("[ 1.0] <1>.(1)[333:x]warn:skip", words = true))
        assertEquals(KernelLevel.Plain, kernelLevel("[ 1.0] errno: 2 interrupted", words = true))
    }

    @Test
    fun missingSectionsReturnNull() = runTest {
        BugReportFile.open(zip(wrap(service("battery", "  level: 50"))), cache).use { f ->
            assertNull(readApps(f))
            assertNull(readNetwork(f))
            assertNull(readStorage(f))
            assertNull(readHeat(f))
            assertNull(readKernelLog(f))
            assertNull(readKernelLogs(f))
        }
    }

    @Test
    fun heatLevelFollowsTheThrottlePoint() {
        assertEquals(HeatLevel.Near, heatLevel(36.8, 41.0))
        assertEquals(HeatLevel.Ok, heatLevel(41.2, 55.0))
        assertEquals(HeatLevel.Over, heatLevel(56.0, 55.0))
        assertEquals(HeatLevel.Over, heatLevel(55.0, 55.0))
        assertEquals(HeatLevel.Near, heatLevel(46.0, null))
        assertEquals(HeatLevel.Ok, heatLevel(44.9, null))
        assertEquals(HeatLevel.Near, heatLevel(99.0, null))
    }

    @Test
    fun heatLevelBoundaries() {
        assertEquals(HeatLevel.Near, heatLevel(36.0, 41.0))
        assertEquals(HeatLevel.Ok, heatLevel(35.99, 41.0))
        // No real throttle point: judged like a sensor without one, as the bar and tick are.
        assertEquals(HeatLevel.Ok, heatLevel(40.0, 0.0))
        assertEquals(HeatLevel.Near, heatLevel(46.0, -1.0))
        assertEquals(HeatLevel.Ok, heatLevel(-5.0, 41.0))
        assertEquals(HeatLevel.Ok, heatLevel(-5.0, null))
    }

    @Test
    fun heatFillPutsTheThrottlePointAt85PercentOfTheTrack() {
        assertEquals(0.85f, heatFill(55.0, 55.0))
        assertEquals(0.425f, heatFill(27.5, 55.0), 0.0001f)
        assertEquals(1f, heatFill(90.0, null))
        assertEquals(0.5f, heatFill(30.0, null), 0.0001f)
        assertEquals(1f, heatFill(200.0, 55.0))
        assertEquals(0f, heatFill(-5.0, 55.0))
    }

    @Test
    fun netEventKindsFromTheirText() {
        assertEquals(NetEventKind.Up, netEventKind("CONNECTED wifi validated"))
        assertEquals(NetEventKind.Down, netEventKind("DISCONNECTED wifi"))
        assertEquals(NetEventKind.Down, netEventKind("NETWORK_LOST 102"))
        assertEquals(NetEventKind.Down, netEventKind("wifi unvalidated"))
        assertEquals(NetEventKind.Other, netEventKind("PRIVATE_DNS_FAIL"))
    }
}
