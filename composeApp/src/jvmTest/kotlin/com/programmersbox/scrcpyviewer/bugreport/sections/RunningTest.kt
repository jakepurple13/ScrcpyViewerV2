package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RunningTest {
    private val dir: Path = createTempDirectory("running-test")

    private fun service(name: String, body: String) = "DUMP OF SERVICE $name:\n$body\n"

    private fun read(vararg services: String): RunningData? {
        val text = "== dumpstate: 2026-11-30 11:50:00\n\n" +
            "------ DUMPSYS (/system/bin/dumpsys) ------\n" + services.joinToString("") +
            "------ 0.5s was the duration of 'DUMPSYS' ------\n"
        val zip = writeFixtureZip(dir.resolve("r.zip"), "main_entry.txt" to "m.txt", "m.txt" to text)
        var data: RunningData? = null
        runTest { BugReportFile.open(zip, dir.resolve("cache")).use { data = readRunning(it) } }
        return data
    }

    // Lines from the NUU report.
    private val activity = service(
        "activity",
        "ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)\n" +
            "  mLastPausedActivity: null\n" +
            "    mResumedActivity: ActivityRecord{721ea7c u0 com.gabb.launcherphone/app.lawnchair.LawnchairLauncher t9}\n",
    )
    private val window = service(
        "window",
        "WINDOW MANAGER WINDOWS (dumpsys window windows)\n" +
            "  mCurrentFocus=Window{d7780d0 u0 com.gabb.launcherphone/app.lawnchair.LawnchairLauncher}\n",
    )
    private val notification = service(
        "notification",
        "Current Notification Manager state:\n  Notification List:\n  mSnoozedNotifications:\n",
    )

    @Test
    fun resumedActivityGivesPackageActivityAndTask() {
        val d = assertNotNull(read(activity, window, notification))
        assertEquals("com.gabb.launcherphone", d.focusedPackage)
        assertEquals("app.lawnchair.LawnchairLauncher", d.activity)
        assertEquals(9, d.taskId)
        assertTrue(d.resumed)
        assertEquals(0, d.notifications)
        assertEquals(emptyList(), d.windows)
    }

    @Test
    fun topResumedActivityExpandsShortName() {
        val d = assertNotNull(
            read(service("activity", "  topResumedActivity=ActivityRecord{1a2b3c u0 com.example.app/.Main t12}")),
        )
        assertEquals("com.example.app", d.focusedPackage)
        assertEquals("com.example.app.Main", d.activity)
        assertEquals(12, d.taskId)
        assertTrue(d.resumed)
        assertNull(d.notifications, "no notification section")
    }

    @Test
    fun currentFocusUsedWithoutActivityLine() {
        val d = assertNotNull(read(window))
        assertEquals("com.gabb.launcherphone", d.focusedPackage)
        assertEquals("app.lawnchair.LawnchairLauncher", d.activity)
        assertNull(d.taskId)
        assertFalse(d.resumed)
    }

    @Test
    fun notificationRecordsCounted() {
        val d = assertNotNull(
            read(
                service(
                    "notification",
                    "  Notification List:\n" +
                        "    NotificationRecord(0x0a1b: pkg=com.example.a user=UserHandle{0} id=1)\n" +
                        "    NotificationRecord(0x0a1c: pkg=com.example.b user=UserHandle{0} id=2)\n",
                ),
            ),
        )
        assertEquals(2, d.notifications)
        assertNull(d.focusedPackage)
    }

    // Android 11+: activity, window and notification are dumped at CRITICAL and NORMAL; the facts are in the short
    // CRITICAL block, the larger NORMAL one lacks them.
    @Test
    fun factsComeFromTheCriticalBlock() {
        val dashes = "-".repeat(79)
        val text = "== dumpstate: 2026-11-30 11:50:00\n\n" +
            "------ DUMPSYS CRITICAL (/system/bin/dumpsys) ------\n" +
            "$dashes\nDUMP OF SERVICE CRITICAL activity:\n" +
            "    mResumedActivity: ActivityRecord{721ea7c u0 com.gabb.launcherphone/app.lawnchair.LawnchairLauncher t9}\n" +
            "$dashes\nDUMP OF SERVICE CRITICAL notification:\n" +
            "    NotificationRecord(0x0a1b: pkg=com.example.a user=UserHandle{0} id=1)\n" +
            "    NotificationRecord(0x0a1c: pkg=com.example.b user=UserHandle{0} id=2)\n" +
            "    NotificationRecord(0x0a1d: pkg=com.example.c user=UserHandle{0} id=3)\n" +
            "------ 2.2s was the duration of 'DUMPSYS CRITICAL' ------\n" +
            "------ DUMPSYS NORMAL (/system/bin/dumpsys) ------\n" +
            "$dashes\nDUMP OF SERVICE activity:\n" + "  mLastPausedActivity: null\n".repeat(40) +
            "$dashes\nDUMP OF SERVICE notification:\n" + "  mSnoozedNotifications:\n".repeat(40) +
            "------ 100.6s was the duration of 'DUMPSYS NORMAL' ------\n"
        val zip = writeFixtureZip(dir.resolve("p.zip"), "main_entry.txt" to "m.txt", "m.txt" to text)
        var data: RunningData? = null
        runTest { BugReportFile.open(zip, dir.resolve("cache-p")).use { data = readRunning(it) } }
        val d = assertNotNull(data)
        assertEquals("com.gabb.launcherphone", d.focusedPackage)
        assertEquals("app.lawnchair.LawnchairLauncher", d.activity)
        assertEquals(9, d.taskId)
        assertTrue(d.resumed)
        assertEquals(3, d.notifications)
    }

    @Test
    fun nullWithoutAnySource() {
        assertNull(read(service("thermalservice", "Thermal Status: 0")))
    }
}
