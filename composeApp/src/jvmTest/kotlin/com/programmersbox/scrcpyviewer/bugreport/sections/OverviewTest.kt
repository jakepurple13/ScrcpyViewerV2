package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.bugReportFixture
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OverviewTest {
    private val dir: Path = createTempDirectory("overview-test")
    private val cache: Path = dir.resolve("cache")

    private fun zipOf(main: String, name: String = "r.zip"): Path = writeFixtureZip(
        dir.resolve(name),
        "main_entry.txt" to "m.txt",
        "m.txt" to main,
    )

    @Test
    fun parsesPropertiesAndMultiLineValues() {
        val lines = sequenceOf(
            "[ro.build.version.sdk]: [34]",
            "[persist.note]: [first",
            "second]",
            "garbage line",
            "",
            "[ro.empty]: []",
            "[ro.product.model]: [SM-A156U1]",
        )
        val props = parseProperties(lines)
        assertEquals("34", props["ro.build.version.sdk"])
        assertEquals("first\nsecond", props["persist.note"])
        assertEquals("", props["ro.empty"])
        assertEquals("SM-A156U1", props["ro.product.model"])
        assertEquals(4, props.size)
    }

    @Test
    fun skipsGarbageLines() {
        assertEquals(mapOf("a" to "b"), parseProperties(sequenceOf("junk", "[a]: [b]", "more junk")))
    }

    @Test
    fun overviewFromFixture() = runTest {
        BugReportFile.open(zipOf(bugReportFixture("main-small.txt")), cache).use { f ->
            val props = readProperties(f)
            val o = readOverview(f, props)
            assertEquals("SM-A156U1", o.deviceName)
            assertEquals("SM-A156U1", o.model)
            assertEquals("Android 14 · One UI 6.1", o.software)
            assertEquals(62, o.batteryLevel)
            assertEquals(31.0, o.batteryTempC)
            assertEquals(36, o.sdk)
            assertEquals("BP1A.250505.005", o.build)
            assertEquals("up 0 weeks, 1 day, 2 hours, 3 minutes", o.uptime)
        }
    }

    @Test
    fun noBatterySectionGivesNulls() = runTest {
        val main = "== dumpstate: 2026-11-30 11:42:07\n"
        BugReportFile.open(zipOf(main, "nb.zip"), cache).use { f ->
            val o = readOverview(f, mapOf("ro.product.marketname" to "Galaxy A15", "ro.build.version.release" to "15"))
            assertNull(o.batteryLevel)
            assertNull(o.batteryTempC)
            assertEquals("Galaxy A15", o.deviceName)
            assertEquals("Android 15", o.software)
        }
    }

    @Test
    fun hugeBatteryNumbersGiveNull() = runTest {
        val main = "------ DUMPSYS (/system/bin/dumpsys) ------\n" +
            "DUMP OF SERVICE battery:\n  level: 99999999999\n  temperature: 99999999999\n" +
            "------ 0s was the duration of 'DUMPSYS' ------\n"
        BugReportFile.open(zipOf(main, "huge.zip"), cache).use { f ->
            val o = readOverview(f, emptyMap())
            assertNull(o.batteryLevel)
            assertNull(o.batteryTempC)
        }
    }

    @Test
    fun nonNumericOneUiLeavesPlainAndroid() = runTest {
        BugReportFile.open(zipOf("x\n", "ui.zip"), cache).use { f ->
            val o = readOverview(f, mapOf("ro.build.version.release" to "14", "ro.build.version.oneui" to "abc"))
            assertEquals("Android 14", o.software)
        }
    }

    @Test
    fun deviceNameFallback() = runTest {
        BugReportFile.open(zipOf("x\n", "fb.zip"), cache).use { f ->
            assertEquals("Android device", readOverview(f, emptyMap()).deviceName)
        }
    }

    // Header lines cut from the NUU report (Android 12): boot keys on the kernel command line.
    private val nuuHeader = "== dumpstate: 2026-12-01 04:06:31\n" +
        "Build: sys_mssi_64_ww-userdebug 12 SP1A.210812.016 1722569137 release-keys\n" +
        "Build fingerprint: 'NUU/X6P_S/S6003LA:12/SP1A.210812.016/1722569137:userdebug/release-keys'\n" +
        "Bootloader: unknown\n" +
        "Radio: MOLY.LR12A.R3.MP.V218.3.P16\n" +
        "Network: Verizon Wireless\n" +
        "Kernel: Linux version 4.19.191 (nobody@android-build) (Android clang version 11.0.1) #1 SMP PREEMPT\n" +
        "Command line: console=tty0 androidboot.hardware=mt6761 maxcpus=8 loop.max_part=7 " +
        "androidboot.vbmeta.device_state=locked androidboot.verifiedbootstate=green androidboot.serialno=X " +
        "androidboot.bootreason=reboot gpt=1\n" +
        "Uptime: up 0 weeks, 0 days, 21 hours, 20 minutes\n\n" +
        "------ DUMPSYS (/system/bin/dumpsys) ------\n" +
        "-------------------------------------------------------------------------------\n" +
        "DUMP OF SERVICE display:\n" +
        "  DisplayDeviceInfo{\"Built-in Screen\": uniqueId=\"local:0\", 720 x 1560, modeId 1, defaultModeId 1, " +
        "supportedModes [{id=1, width=720, height=1560, fps=60.0, alternativeRefreshRates=[]}], colorMode 0, " +
        "supportedColorModes [0], density 320, state ON, FLAG_DEFAULT_DISPLAY}\n" +
        "------ 0.5s was the duration of 'DUMPSYS' ------\n"

    // The Galaxy A15 (Android 16): boot keys in the bootconfig block, no carrier, a real bootloader.
    private val a15Header = "== dumpstate: 2026-11-30 17:28:24\n" +
        "Build fingerprint: 'samsung/a15xue/a15x:16/BP4A.251205.006/A156U1UESCEZG1:user/release-keys'\n" +
        "Bootloader: A156U1UESCEZG1\n" +
        "Radio: A156U1UESCEZG1,A156U1UESCEZG1\n" +
        "Network: ,\n" +
        "Kernel: Linux version 5.15.189-android13-8-33641424 (build-user@build-host) #1 SMP PREEMPT\n" +
        "Command line: console=tty0 root=/dev/ram\n" +
        "Bootconfig: androidboot.hardware = \"mt6835\"\n" +
        "androidboot.boot_devices = \"bootdevice\", \"soc/112b0000.ufshci\"\n" +
        "androidboot.vbmeta.device_state = \"locked\"\n" +
        "androidboot.verifiedbootstate = \"green\"\n" +
        "androidboot.serialno = \"X\"\n" +
        "androidboot.bootreason = \"reboot\"\n" +
        "Uptime: up 6 weeks, 0 days, 10 hours, 26 minutes\n"

    @Test
    fun nuuHeaderFacts() = runTest {
        BugReportFile.open(zipOf(nuuHeader, "nuu.zip"), cache).use { f ->
            val o = readOverview(f, emptyMap())
            assertEquals("NUU/X6P_S/S6003LA:12/SP1A.210812.016/1722569137:userdebug/release-keys", o.fingerprint)
            assertEquals("4.19.191", o.kernel)
            assertEquals("MOLY.LR12A.R3.MP.V218.3.P16", o.baseband)
            assertNull(o.bootloader, "\"unknown\" is no bootloader")
            assertEquals("Verizon Wireless", o.carrier)
            assertEquals("Green · locked", o.verifiedBoot)
            assertEquals("reboot", o.bootReason)
            assertEquals("mt6761 · 8 cores", o.chip)
            assertEquals("720 × 1560 · 60 Hz", o.display)
            assertNull(f.header.boot["androidboot.serialno"], "only the keys Overview needs are kept")
        }
    }

    @Test
    fun theBootconfigWinsOverTheCommandLine() = runTest {
        // The same keys in both, with different values; the bootconfig's are kept whichever comes first.
        val cmdlineFirst = "== dumpstate: 2026-11-30 17:28:24\n" +
            "Command line: androidboot.bootreason=kernel_panic androidboot.verifiedbootstate=orange\n" +
            "Bootconfig: androidboot.bootreason = \"reboot\"\n" +
            "androidboot.verifiedbootstate = \"green\"\n" +
            "Uptime: up 0 weeks, 0 days, 1 hours, 0 minutes\n"
        val bootconfigFirst = "== dumpstate: 2026-11-30 17:28:24\n" +
            "Bootconfig: androidboot.bootreason = \"reboot\"\n" +
            "androidboot.verifiedbootstate = \"green\"\n" +
            "Command line: androidboot.bootreason=kernel_panic androidboot.verifiedbootstate=orange\n" +
            "Uptime: up 0 weeks, 0 days, 1 hours, 0 minutes\n"
        for ((i, header) in listOf(cmdlineFirst, bootconfigFirst).withIndex()) {
            BugReportFile.open(zipOf(header, "boot$i.zip"), cache).use { f ->
                assertEquals("reboot", f.header.boot["androidboot.bootreason"], "case $i")
                assertEquals("green", f.header.boot["androidboot.verifiedbootstate"], "case $i")
            }
        }
    }

    @Test
    fun a15BootconfigFacts() = runTest {
        BugReportFile.open(zipOf(a15Header, "a15.zip"), cache).use { f ->
            val o = readOverview(f, emptyMap())
            assertEquals("5.15.189-android13-8-33641424", o.kernel)
            assertEquals("A156U1UESCEZG1", o.baseband, "the same baseband per SIM shows once")
            assertEquals("A156U1UESCEZG1", o.bootloader)
            assertNull(o.carrier, "Network: , lists no carrier")
            assertEquals("Green · locked", o.verifiedBoot)
            assertEquals("reboot", o.bootReason)
            assertEquals("mt6835", o.chip, "no core count in this cut")
            assertNull(o.display)
            assertEquals("up 6 weeks, 0 days, 10 hours, 26 minutes", o.uptime, "the bootconfig block ends at the next header line")
        }
    }

    @Test
    fun bootFactsFallBackToProps() = runTest {
        BugReportFile.open(zipOf("x\n", "props.zip"), cache).use { f ->
            val o = readOverview(
                f,
                mapOf(
                    "ro.boot.verifiedbootstate" to "orange", "ro.boot.vbmeta.device_state" to "unlocked",
                    "sys.boot.reason" to "reboot,userrequested", "ro.boot.hardware" to "qcom", "ro.boot.maxcpus" to "1",
                    "ro.build.fingerprint" to "g/p/d:14/X/1:user/release-keys",
                ),
            )
            assertEquals("Orange · unlocked", o.verifiedBoot)
            assertEquals("reboot,userrequested", o.bootReason)
            assertEquals("qcom · 1 core", o.chip)
            assertEquals("g/p/d:14/X/1:user/release-keys", o.fingerprint)
            assertNull(o.kernel)
            assertNull(o.carrier)
        }
    }
}
