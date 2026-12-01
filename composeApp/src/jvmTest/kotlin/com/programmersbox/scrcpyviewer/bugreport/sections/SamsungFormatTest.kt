package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.ReportLog
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Section readers on the shapes a real Samsung Android 16 report prints (checked against one; every value here is a
 * placeholder). That report's `DUMPSYS NORMAL` hit its time limit before `package` and `thermalservice`, so Apps and
 * the uid names fall back to `CHECKIN PACKAGE`, and Data use reads `CHECKIN NETSTATS`.
 */
class SamsungFormatTest {
    private val dir: Path = createTempDirectory("samsung-format-test")
    private val cache: Path = dir.resolve("cache")
    private val dashes = "-".repeat(79)

    private fun service(name: String, body: String, priority: String = "") =
        "$dashes\nDUMP OF SERVICE $priority$name:\nService host process PID: 1886\n$body\n"

    private fun report(normal: List<String>, high: List<String> = emptyList(), before: String = "", after: String = "") =
        "== dumpstate: 2026-11-30 14:02:49\n\n" + before +
            "------ DUMPSYS HIGH (/system/bin/dumpsys) ------\n" + high.joinToString("") +
            "------ 24.8s was the duration of 'DUMPSYS HIGH' ------\n" +
            "------ DUMPSYS NORMAL (/system/bin/dumpsys) ------\n" + normal.joinToString("") +
            "------ 100.9s was the duration of 'DUMPSYS NORMAL' ------\n" + after

    private fun zip(text: String): Path =
        writeFixtureZip(dir.resolve("r.zip"), "main_entry.txt" to "m.txt", "m.txt" to text)

    private fun millis(month: Int, day: Int, h: Int, m: Int, s: Int = 0, ms: Int = 0): Long =
        LocalDateTime.of(2026, month, day, h, m, s, ms * 1_000_000).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private val checkinPackage = """
------ CHECKIN PACKAGE (/system/bin/dumpsys -T 30000 package --checkin) ------
vers,1
vrfy,com.example.store,10238
lib,libexample.so (so) libexample.so
pkg,com.example.store,10238,85441140,1796000000000,com.example.store10238?,0
pkg-splt,0,0
pkg-usr,0,IbsusLiavpiqha,0,com.example.store,1796000000000,
pkg,android,1000,36,1789000000000,?-1?,0
pkg,com.example.systemui,10062,36,1789000001000,?-1?,0
pkg,com.example.shop,10150,4120,1795000000000,com.example.store10238com.example.store,2
pkg,com.example.debugapp,10301,7,1795000001000,?-1?,1
dis,com.example.store,10238,85013320,-1,?-1?,0
dis-usr,0,IbsusLiavpiqha,0,?,-1,
  [ Summary ]
    # of packages: 5 / # of packages in DATA: 3 (3)
    path: /data/app/~~AbC-d==/com.example.store-XyZ-w==/base.apk
    path: /data/app/~~EfG==/com.example.shop-Qq_1==/base.apk
    path: /data/app/~~EfG==/com.example.shop-Qq_1==/split_config.en.apk
    path: /data/app/~~HiJ==/com.example.debugapp-Rr2==/base.apk
------ 0.375s was the duration of 'CHECKIN PACKAGE' ------

""".trimStart()

    private val batterystats = service(
        "batterystats",
        """
Battery History [Format: 2] (35% used, 1453KB used of 4096KB, 1427 strings using 97KB):
  11-29 22:00:00.000 RESET:TIME: 2026-11-29-22-00-00-000
  11-29 22:00:00.000 100 c4710041 status=charging health=good plug=usb temp=272 volt=4194 current=-264
                 Details: cpu=289690u+573990s
  11-29 22:30:00.000 100 c4710041 procstate: u0a209: cached
  11-30 06:00:00.500 100 c4710041 status=discharging plug=none
  11-30 07:15:00.000 097 84a80040 -running
  11-30 09:00:00.000 091 84a80040 +running
Per-PID Stats:
  PID 1886 wake time: +1s0ms

Statistics since last charge:
  Estimated power use (mAh):
    Capacity: 5000, Rated: 4900, Typical: 5000, Computed drain: 1317, actual drain: 1317
    Global
    screen: 24.9 apps: 24.9
      (on battery, screen on)
      cpu: 3.42 apps: 3.41 duration: 8m 58s 84ms
  UID 1000: 50.0 bg: 50.0
      cpu=50.0 cpu:bg=50.0
  UID u0a150: 30.0 fg: 20.0 (1h 31m 48s 836ms) bg: 10.0 (29s 867ms)
  UID u0a999: 15.0 bg: 15.0
  UID 0: 5.0 bg: 5.0

  All partial wake locks:
  Wake lock u0a150 *job*/com.example.shop/.SyncJob: 1m 5s 12ms (3 times) max=40000 actual=65012 realtime

Latest newbatterystats:
  11-18 11:01:30.916 RESET:TIME: 2026-11-18-11-01-30-916
  11-18 11:01:31.000 050 c4710041 status=charging plug=usb
""".trim(),
    )

    @Test
    fun batteryReadsTimestampedHistoryAndUppercaseUids() = runTest {
        BugReportFile.open(zip(report(listOf(batterystats), after = checkinPackage)), cache).use { f ->
            val b = assertNotNull(readBattery(f, readUidNames(f)))
            // One point per change of level or charging, plus the last line; nothing from "Latest newbatterystats".
            assertEquals(
                listOf(
                    BatteryLevelPoint(millis(11, 29, 22, 0), 100, true),
                    BatteryLevelPoint(millis(11, 30, 6, 0, 0, 500), 100, false),
                    BatteryLevelPoint(millis(11, 30, 7, 15), 97, false),
                    BatteryLevelPoint(millis(11, 30, 9, 0), 91, false),
                ),
                b.history,
            )
            assertEquals(millis(11, 30, 6, 0, 0, 500), b.unpluggedAtMillis)
            assertEquals(listOf("Android system", "com.example.shop", "u0a999", "root"), b.use.map { it.name })
            assertEquals(50.0, b.use[0].percent, 0.001)
        }
    }

    @Test
    fun keptAwakeNamesWakeLockApps() = runTest {
        BugReportFile.open(zip(report(listOf(batterystats), after = checkinPackage)), cache).use { f ->
            val k = assertNotNull(readKeptAwake(f, readUidNames(f)))
            assertEquals("com.example.shop", k.wakeLocks.single().app)
        }
    }

    @Test
    fun appsFallBackToCheckinPackage() = runTest {
        BugReportFile.open(zip(report(emptyList(), after = checkinPackage)), cache).use { f ->
            val apps = assertNotNull(readApps(f))
            assertEquals(
                listOf("com.example.debugapp", "com.example.shop", "android", "com.example.store", "com.example.systemui"),
                apps.map { it.pkg },
            )
            val shop = apps.first { it.pkg == "com.example.shop" }
            assertEquals(4120L, shop.versionCode)
            assertEquals(false, shop.system)
            assertEquals(null, shop.debuggable, "checkin has no flags")
            val updated = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(1795000000000), ZoneId.systemDefault())
            assertEquals(updated.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")), shop.lastUpdate)
            // An updated system app sits in /data/app too; its "dis" line marks it as the system's.
            assertEquals(true, apps.first { it.pkg == "com.example.store" }.system)
            assertEquals(true, apps.first { it.pkg == "com.example.systemui" }.system)
        }
    }

    @Test
    fun uidNamesFromModernDumpsysPackage() = runTest {
        val pkg = service(
            "package",
            """
Packages:
  Package [com.example.shop] (f9bf30e):
    appId=10150
    versionCode=4120 minSdk=26 targetSdk=36
    flags=[ HAS_CODE ALLOW_CLEAR_USER_DATA ]
  Package [com.example.old] (aa11bb2):
    userId=10151
""".trim(),
        )
        BugReportFile.open(zip(report(listOf(pkg))), cache).use { f ->
            val names = readUidNames(f)
            assertEquals("com.example.shop", names.name("u0a150"))
            assertEquals("com.example.shop", names.name("10150"))
            assertEquals("com.example.old (user 10)", names.name("u10a151"))
            assertEquals("com.example.old (user 10)", names.name("1010151"))
            assertEquals("Android system", names.name("1000"))
            assertEquals("root", names.name("0"))
            assertEquals("u0a77", names.name("u0a77"))
            assertEquals("u0i5", names.name("u0i5"))
        }
    }

    @Test
    fun memoryCountsSamsungActivityManagerKills() = runTest {
        val log = """
------ SYSTEM LOG (logcat -v threadtime -v printable -v uid -d *:v) ------
--------- beginning of system
11-30 11:20:00.000  1000  1886  2313 I ActivityManager: Killing 12345:com.example.shop/u0a150 (adj 905): Chimera #12
11-30 11:21:00.000  1000  1886  2313 I ActivityManager: Killing 2345:com.example.news:background/u0a160 (adj 985): empty #31
11-30 11:22:00.000  1000  1886  2313 I ActivityManager: Killing 3456:com.example.store/u0a238 (adj 0): stop com.example.store due to installPackageLI
------ 0.050s was the duration of 'SYSTEM LOG' ------

""".trimStart()
        val mem = service("meminfo", "Total RAM: 3,644,192K (status normal)\nFree RAM: 1,126,042K", priority = "HIGH ")
        BugReportFile.open(zip(report(emptyList(), high = listOf(mem), before = log)), cache).use { f ->
            ReportLog.build(f).use { l ->
                val m = assertNotNull(readMemory(f, l))
                assertEquals(3_644_192L, m.totalKb)
                assertEquals(
                    listOf(
                        MemoryKill(millis(11, 30, 11, 20), "com.example.shop", null),
                        MemoryKill(millis(11, 30, 11, 21), "com.example.news:background", null),
                    ),
                    m.kills,
                )
            }
        }
    }

    private val connectivity = service(
        "connectivity",
        """
Active default network: 150
Current Networks:
  NetworkAgentInfo{network{150}  handle{1234567890}  ni{WIFI CONNECTED extra: } created=2026-11-30T11:45:23Z lp{{InterfaceName: wlan0}} nc{[ Transports: WIFI Capabilities: INTERNET LinkUpBandwidth>=1000Kbps TransportInfo: <SSID: "Placeholder Net", BSSID: 02:00:00:00:00:00, Security type: 2, RSSI: -50>]}}
    Requests: REQUEST:15 LISTEN:138 BACKGROUND_REQUEST:0 total:153
Events (most recent first):
  2026-11-30T14:03:59.240445 - Stop all keepalives on 172 because -20
  2026-11-30T11:45:28.347535 - Stop all keepalives on 169 because -20

mNetworkRequestInfoLogs (most recent first):
  2026-11-30T14:03:42.366596 - RELEASE uid/pid:10233/31023 activeRequest: 1
""".trim(),
    )

    private val dnsresolver = service("dnsresolver", "  NetId: 150\n  Private DNS mode: OPPORTUNISTIC")

    private val checkinNetstats = """
------ CHECKIN NETSTATS (/system/bin/dumpsys -T 30000 netstats --full --uid) ------
Top openSession callers:
  {uid=10233,package=com.example.store}=31184
Xt stats:
  Complete history:
  ident=[{type=1, ratType=COMBINED, metered=false, transports={1}}] uid=-1 set=ALL tag=0x0
    NetworkStatsHistory: bucketDuration=3600
      st=1793196000 rb=620 rp=3 tb=772 tp=6 op=0
UID stats:
  Complete history:
  ident=[{type=1, ratType=COMBINED, metered=false, transports={1}}] uid=10150 set=DEFAULT tag=0x0
    NetworkStatsHistory: bucketDuration=7200
      st=1793196000 rb=500 rp=3 tb=250 tp=2 op=0
  ident=[{type=1, ratType=COMBINED, metered=false, transports={1}}] uid=10150 set=FOREGROUND tag=0x0
    NetworkStatsHistory: bucketDuration=7200
      st=1793196000 rb=100 rp=3 tb=50 tp=2 op=0
  ident=[{type=1, ratType=COMBINED, metered=false, transports={1}}] uid=10150 set=DEFAULT tag=0x1f
    NetworkStatsHistory: bucketDuration=7200
      st=1793196000 rb=9999 rp=3 tb=9999 tp=2 op=0
  ident=[{type=1, ratType=COMBINED, metered=false, transports={1}}] uid=1000 set=DEFAULT tag=0x0
    NetworkStatsHistory: bucketDuration=7200
      st=1793196000 rb=10 rp=1 tb=5 tp=1 op=0
------ 1.2s was the duration of 'CHECKIN NETSTATS' ------

""".trimStart()

    @Test
    fun networkReadsModernConnectivityAndCheckinNetstats() = runTest {
        val netstats = service("netstats", "Active interfaces:\n  iface=wlan0 ident=[{type=1}]")
        val text = report(listOf(connectivity, dnsresolver, netstats), after = checkinNetstats + checkinPackage)
        BugReportFile.open(zip(text), cache).use { f ->
            val n = assertNotNull(readNetwork(f, readUidNames(f)))
            assertEquals("Wi-Fi Placeholder Net", n.current)
            assertEquals("opportunistic", n.privateDns)
            // Oldest first, as the screen expects; only the "Events" block.
            assertEquals(
                listOf(
                    "11-30 11:45:28.347" to "Stop all keepalives on 169 because -20",
                    "11-30 14:03:59.240" to "Stop all keepalives on 172 because -20",
                ),
                n.events,
            )
            // Tagged rows repeat the untagged totals and uid -1 is the device total: both left out.
            assertEquals(listOf("com.example.shop" to 900L, "Android system" to 15L), n.dataUse)
        }
    }
}
