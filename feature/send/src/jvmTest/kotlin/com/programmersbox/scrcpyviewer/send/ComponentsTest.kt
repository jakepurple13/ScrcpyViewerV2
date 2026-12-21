package com.programmersbox.scrcpyviewer.send

import com.programmersbox.scrcpyviewer.adb.ShellResult
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Fixtures are `dumpsys package <pkg>` from an API 31 emulator, cut before the Service Resolver Table. */
class ComponentsTest {
    private fun fixture(name: String) = checkNotNull(javaClass.getResource("/dumpsys-package-$name.txt")).readText()

    @Test
    fun launcherActivityFirst() {
        val c = parseComponents("com.android.settings", fixture("settings"))
        assertEquals("com.android.settings/.Settings", c.activities.first())
        assertEquals(c.activities.distinct(), c.activities)
        assertTrue("com.android.settings/.Settings\$ManageExternalStorageActivity" in c.activities)
    }

    @Test
    fun receiversParsed() {
        val c = parseComponents("com.google.android.deskclock", fixture("deskclock"))
        assertTrue(c.receivers.isNotEmpty())
        assertTrue(c.receivers.all { it.startsWith("com.google.android.deskclock/") })
        assertTrue("com.google.android.deskclock/com.android.deskclock.AlarmInitReceiver" in c.receivers)
        assertEquals("com.google.android.deskclock/com.android.deskclock.DeskClock", c.activities.first())
        assertTrue(c.receivers.none { it in c.activities })
    }

    @Test
    fun otherPackagesIgnored() {
        val out = """
            Activity Resolver Table:
              Non-Data Actions:
                  a.B:
                    1a2b other.app/.Main filter 3c
                    4d5e my.app/.Main filter 6f
        """.trimIndent()
        assertEquals(listOf("my.app/.Main"), parseComponents("my.app", out).activities)
    }

    @Test
    fun emptyOutputIsEmpty() {
        assertEquals(Components(emptyList(), emptyList()), parseComponents("a", ""))
    }

    @Test
    fun runnerReadsAndQuotesThePackage() = runTest {
        val shell = FakeShell { ShellResult(fixture("deskclock"), 0, 1) }
        val c = SendRunner(shell).components("com.google.android.deskclock")
        assertEquals("dumpsys package com.google.android.deskclock", shell.ran.single())
        assertTrue(c!!.receivers.isNotEmpty())
        assertNull(SendRunner(FakeShell { throw java.io.IOException("gone") }).components("a"))
    }
}
