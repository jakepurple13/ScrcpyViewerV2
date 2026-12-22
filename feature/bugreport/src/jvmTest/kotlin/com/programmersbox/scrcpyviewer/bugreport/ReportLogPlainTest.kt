package com.programmersbox.scrcpyviewer.bugreport

import com.programmersbox.scrcpyviewer.logcat.LogLevel
import kotlinx.coroutines.runBlocking
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReportLogPlainTest {
    @Test
    fun readsAPlainFile() = runBlocking {
        val file = createTempDirectory("plain-log").resolve("logcat.txt")
        file.writeText(
            """
            12-21 12:30:00.100  100  100 I Boot: started
            12-21 12:30:01.200  200  200 E AndroidRuntime: FATAL EXCEPTION: main
            12-21 12:30:01.200  200  200 E AndroidRuntime: 	at com.example.Foo.bar(Foo.kt:1)
            12-21 12:30:02.300  300  300 W Net: slow
            """.trimIndent(),
        )
        ReportLog.openPlain(file, takenAtMillis = 0).use { log ->
            assertEquals(3, log.size)
            assertEquals(listOf(LogLevel.Info, LogLevel.Error, LogLevel.Warn), (0 until 3).map(log::level))
            assertEquals(listOf("Boot", "AndroidRuntime", "Net"), (0 until 3).map(log::tag))
            val times = (0 until 3).map(log::timeMillis)
            assertTrue(times.zipWithNext().all { (a, b) -> a < b }, times.toString())
            assertEquals(1, log.entry(1).trace.size)
        }
    }
}
