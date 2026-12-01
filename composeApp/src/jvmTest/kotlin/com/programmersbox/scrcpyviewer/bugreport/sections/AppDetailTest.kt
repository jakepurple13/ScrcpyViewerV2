package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import java.time.LocalDateTime
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppDetailTest {
    private val pkg = "com.gabb.services"
    private val app = AppInfo(pkg, "2.1", 21, null, 33, debuggable = false, system = false)

    private fun crash(p: String, type: CrashType = CrashType.Crash) =
        CrashEvent(type, LocalDateTime.of(2026, 12, 1, 3, 50), p, "boom", emptyList(), CrashSource.MainText(0))

    private fun detail(
        crashes: List<CrashEvent> = emptyList(),
        exits: List<ProcessExit> = emptyList(),
        graphics: GraphicsData? = null,
        memory: MemoryData? = null,
        battery: BatteryData? = null,
        keptAwake: KeptAwakeData? = null,
        network: NetworkData? = null,
    ) = buildAppDetail(app, crashes, exits, graphics, memory, battery, keptAwake, network, emptyList(), emptyList())

    @Test
    fun gathersEachSectionForTheApp() {
        val removed = ProcessExit(pkg, pkg, 1_000L, "Other", null, "remove task", 42_000)
        val older = ProcessExit(pkg, pkg, 500L, "Low memory", null, null, null)
        val d = detail(
            crashes = listOf(crash(pkg, CrashType.Anr), crash("com.other")),
            exits = listOf(older, removed, ProcessExit("com.other", "com.other", 2_000L, "Crashed", null, null, null)),
            graphics = GraphicsData(
                listOf(AppJank(pkg, 12, 216, 78, 36.11), AppJank("com.gabb.launcherphone", 13, 1849, 249, 13.47)),
                emptyList(),
            ),
            memory = MemoryData(
                null, null,
                listOf(ProcessMemory(pkg, 50_000), ProcessMemory("com.other", 9_000)),
                listOf(MemoryKill(1L, pkg, null), MemoryKill(2L, "com.other", null)),
            ),
            battery = BatteryData(emptyList(), null, listOf(BatteryUse(pkg, 2.5), BatteryUse("Screen", 30.0))),
            keptAwake = KeptAwakeData(
                null,
                listOf(WakeLock(pkg, "*job*/com.gabb.services/.Sync", 60_000), WakeLock("android", "x", 1)),
                listOf(AlarmWakeups(pkg, 4), AlarmWakeups("android", 9)),
            ),
            network = NetworkData(null, null, emptyList(), listOf(pkg to 2_000_000L, "com.other" to 5L)),
        )
        assertEquals(listOf(pkg), d.crashes.map { it.pkg })
        assertEquals(listOf(removed, older), d.exits, "newest first, other apps left out")
        assertEquals("remove task", d.exits.first().description)
        assertEquals(78L, d.jank?.janky)
        assertEquals(216L, d.jank?.frames)
        assertEquals(50_000L, d.pssKb)
        assertEquals(1, d.memoryKills)
        assertEquals(2.5, d.batteryPercent)
        assertEquals(1, d.wakeLocks.size)
        assertEquals(4, d.alarms)
        assertEquals(2_000_000L, d.dataBytes)
        assertFalse(d.noActivity)
    }

    @Test
    fun aProcessOfTheAppCountsForIt() {
        val remote = "$pkg:remote"
        val d = detail(
            crashes = listOf(crash(remote)),
            exits = listOf(ProcessExit("com.shared", remote, 1L, "Crashed", null, null, null)),
            graphics = GraphicsData(listOf(AppJank(remote, 1, 10, 1, 10.0)), emptyList()),
            memory = MemoryData(null, null, listOf(ProcessMemory(pkg, 100), ProcessMemory(remote, 20)), listOf(MemoryKill(1L, remote, null))),
            keptAwake = KeptAwakeData(null, emptyList(), listOf(AlarmWakeups(pkg, 1), AlarmWakeups(remote, 2))),
        )
        assertEquals(1, d.crashes.size)
        assertEquals(1, d.exits.size)
        assertEquals(remote, d.jank?.pkg)
        assertEquals(120L, d.pssKb, "PSS adds up over the app's processes")
        assertEquals(1, d.memoryKills)
        assertEquals(3, d.alarms)
    }

    @Test
    fun aPackageThatOnlySharesAPrefixIsNotTheApp() {
        val d = detail(
            crashes = listOf(crash("$pkg.extra"), crash("${pkg}2")),
            memory = MemoryData(null, null, listOf(ProcessMemory("$pkg.extra", 1)), emptyList()),
        )
        assertTrue(d.crashes.isEmpty())
        assertNull(d.pssKb)
    }

    @Test
    fun anAppWithNothingHasNoActivity() {
        val d = detail(
            graphics = GraphicsData(emptyList(), emptyList()),
            memory = MemoryData(null, null, emptyList(), emptyList()),
        )
        assertTrue(d.noActivity)
        assertNull(d.jank)
        assertNull(d.alarms)
        assertNull(d.dataBytes)
        assertNull(d.batteryPercent)
    }

    // Permissions from `dumpsys package`.

    private val packageDump = """
        Database versions:
          Internal:
            sdkVersion=33

        Packages:
          Package [com.other] (1a2b3c):
            userId=10100
            install permissions:
              android.permission.INTERNET: granted=true
          Package [$pkg] (4d5e6f):
            userId=10291
            requested permissions:
              android.permission.ACCESS_FINE_LOCATION
            install permissions:
              android.permission.INTERNET: granted=true
              android.permission.WAKE_LOCK: granted=true
            User 0: ceDataInode=1 installed=true hidden=false
              gids=[3003]
              runtime permissions:
                android.permission.ACCESS_FINE_LOCATION: granted=true
                android.permission.READ_CONTACTS: granted=false, flags=[ USER_SET ]
            User 10: ceDataInode=2 installed=true
              runtime permissions:
                android.permission.ACCESS_FINE_LOCATION: granted=false
          Package [com.third] (777):
            install permissions:
              android.permission.CAMERA: granted=true

        Hidden system packages:
          Package [$pkg] (888):
            install permissions:
              android.permission.REBOOT: granted=true
    """.trimIndent()

    @Test
    fun readsPermissionsRuntimeFirst() {
        val perms = parseAppPermissions(packageDump.lineSequence(), pkg)
        assertEquals(
            listOf(
                AppPermission("android.permission.ACCESS_FINE_LOCATION", true),
                AppPermission("android.permission.READ_CONTACTS", false),
                AppPermission("android.permission.INTERNET", true),
                AppPermission("android.permission.WAKE_LOCK", true),
            ),
            perms,
        )
    }

    @Test
    fun noPermissionsForAPackageTheDumpLacks() {
        assertNull(parseAppPermissions(packageDump.lineSequence(), "com.missing"))
    }

    // App ops from `dumpsys appops`.

    private val appopsDump = """
        Current AppOps Service state:
          Settings:
            top_state_settle_time=+5s0ms
          Op mode watchers:
            Op RUN_IN_BACKGROUND:
              #0: ModeCallback{9e2eac4 watchinguid=-1 flags=0x0 op=RUN_IN_BACKGROUND from uid=1000 pid=1202}
          Uid u0a100:
            state=cch
              COARSE_LOCATION: mode=ignore
            Package com.other:
              RUN_IN_BACKGROUND: mode=ignore; time=+1h
          Uid u0a291:
            state=cch
            capability=----
              FINE_LOCATION: mode=ignore
              READ_CONTACTS: mode=allow
            Package $pkg:
              RUN_IN_BACKGROUND: mode=ignore; time=+2m
              READ_CONTACTS (allow):
                null=[
                  Access: [top-s] 2026-11-17 06:58:14.615 (-13d21h10m0s494ms)
                ]
              WRITE_SETTINGS (default):
                null=[
                  Reject: [top-s]2026-11-16 13:02:24.760 (-14d15h5m50s349ms)
                ]
              FINE_LOCATION (allow):
          Uid u0a300:
            Package com.third:
              CAMERA: mode=ignore
    """.trimIndent()

    @Test
    fun readsNonDefaultAppOps() {
        val ops = parseAppOps(appopsDump.lineSequence(), pkg)
        assertEquals(
            listOf(
                AppOp("RUN_IN_BACKGROUND", "ignore"),
                AppOp("READ_CONTACTS", "allow"),
                // The uid's ignore wins over the package's allow.
                AppOp("FINE_LOCATION", "ignore"),
            ),
            ops,
        )
    }

    @Test
    fun noAppOpsForAPackageTheDumpLacks() {
        assertNull(parseAppOps(appopsDump.lineSequence(), "com.missing"))
    }

    // Through the report: of several blocks, the last that lists the app wins.

    private val dir: Path = createTempDirectory("appdetail-test")

    private fun <T> read(services: String, block: (BugReportFile) -> T): T {
        val text = "== dumpstate: 2026-12-01 04:06:31\n\n" +
            "------ DUMPSYS (/system/bin/dumpsys) ------\n" + services +
            "------ 0.5s was the duration of 'DUMPSYS' ------\n"
        val zip = writeFixtureZip(dir.resolve("r.zip"), "main_entry.txt" to "m.txt", "m.txt" to text)
        var out: T? = null
        runTest { BugReportFile.open(zip, dir.resolve("cache")).use { out = block(it) } }
        @Suppress("UNCHECKED_CAST")
        return out as T
    }

    private fun service(name: String, body: String) =
        "-------------------------------------------------------------------------------\n" +
            "DUMP OF SERVICE $name:\n" + body + "\n"

    @Test
    fun readsFromTheReport() {
        val ops = "Current AppOps Service state:\n  Uid u0a1:\n    Package $pkg:\n      RUN_IN_BACKGROUND: mode=ignore\n"
        val (perms, appOps) = read(service("package", packageDump) + service("appops", ops)) {
            readAppPermissions(it, pkg) to readAppOps(it, pkg)
        }
        assertEquals(4, perms.size)
        assertEquals(listOf(AppOp("RUN_IN_BACKGROUND", "ignore")), appOps)
    }

    @Test
    fun aReportWithoutTheDumpsHasNone() {
        val (perms, appOps) = read(service("battery", "level: 50")) { readAppPermissions(it, pkg) to readAppOps(it, pkg) }
        assertTrue(perms.isEmpty())
        assertTrue(appOps.isEmpty())
    }

    @Test
    fun anExitSharedByTheUidShowsOnEachPackagesPage() {
        val shared = ProcessExit("com.gabb.first", "com.gabb.shared", 1_000L, "Other", null, null, null, sharedWith = listOf(pkg))
        val d = detail(exits = listOf(shared, ProcessExit("com.other", "com.other", 2_000L, "Crashed", null, null, null)))
        assertEquals(listOf(shared), d.exits)
    }

    @Test
    fun aUidOpInItsDefaultModeKeepsThePackagesMode() {
        val dump = """
            Current AppOps Service state:
              Uid u0a291:
                  READ_CONTACTS: mode=default
                  CAMERA: mode=default
                Package $pkg:
                  READ_CONTACTS (ignore):
        """.trimIndent()
        assertEquals(listOf(AppOp("READ_CONTACTS", "ignore")), parseAppOps(dump.lineSequence(), pkg))
    }

    @Test
    fun theLastBlockThatListsTheAppWins() {
        val oldPerms = "Packages:\n  Package [$pkg] (1):\n    install permissions:\n      android.permission.INTERNET: granted=false\n"
        val newPerms = "Packages:\n  Package [$pkg] (1):\n    install permissions:\n      android.permission.INTERNET: granted=true\n"
        val otherPerms = "Packages:\n  Package [com.other] (2):\n    install permissions:\n      android.permission.CAMERA: granted=true\n"
        val oldOps = "Current AppOps Service state:\n  Uid u0a1:\n    Package $pkg:\n      CAMERA: mode=ignore\n"
        val newOps = "Current AppOps Service state:\n  Uid u0a1:\n    Package $pkg:\n      CAMERA: mode=allow\n"
        val otherOps = "Current AppOps Service state:\n  Uid u0a2:\n    Package com.other:\n      CAMERA: mode=ignore\n"
        val services = service("package", oldPerms) + service("package", newPerms) + service("package", otherPerms) +
            service("appops", oldOps) + service("appops", newOps) + service("appops", otherOps)
        val (perms, ops) = read(services) { readAppPermissions(it, pkg) to readAppOps(it, pkg) }
        assertEquals(listOf(AppPermission("android.permission.INTERNET", true)), perms, "the later block; one without the app doesn't count")
        assertEquals(listOf(AppOp("CAMERA", "allow")), ops, "the later block; one without the app doesn't count")
    }
}
