package com.programmersbox.scrcpyviewer.repro.auto

import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReproCrashWatchTest {
    private val javaLines = listOf(
        "  1766400000.123  4321  4321 E AndroidRuntime: FATAL EXCEPTION: main",
        "  1766400000.124  4321  4321 E AndroidRuntime: Process: com.example.shop, PID: 4321",
    )
    private val anrLine = "  1766400001.000  1000  1100 I am_anr  : [0,4321,com.example.shop,952745540,Input dispatching timed out]"

    @Test
    fun javaCrashNamesTheProcessOnTheNextLine() {
        val r = CrashLineReader()
        assertNull(r.feed(javaLines[0]))
        assertEquals(CrashSeen("com.example.shop", CrashKind.Crash), r.feed(javaLines[1]))
    }

    @Test
    fun anrNamesThePackage() {
        assertEquals(CrashSeen("com.example.shop", CrashKind.Anr), CrashLineReader().feed(anrLine))
    }

    @Test
    fun nativeCrashNamesThePackage() {
        val line = "  1766400002.000  5000  5000 F DEBUG   : pid: 4321, tid: 4321, name: shop  >>> com.example.shop <<<"
        assertEquals(CrashSeen("com.example.shop", CrashKind.Native), CrashLineReader().feed(line))
    }

    @Test
    fun otherLinesAreIgnored() {
        val r = CrashLineReader()
        assertNull(r.feed("  1766400000.100  4321  4321 E AndroidRuntime: at com.example.Main.run(Main.kt:3)"))
        assertNull(r.feed("  1766400000.124  4321  4321 E AndroidRuntime: Process: com.example.shop, PID: 4321"))
    }

    @Test
    fun crashesFlowEndsWhenTheStreamEnds() = runBlocking {
        assertEquals(2, crashes(flowOf(*(javaLines + anrLine).toTypedArray())).toList().size)
    }

    @Test
    fun watchStartsAtThePhonesNowNotTheBuffersLastEntry() {
        // -T 1 prints the newest entry already in the buffers: an old crash would save a repro when the window opens.
        assertTrue("-T \"\$(date +%s).000\"" in CRASH_WATCH_COMMAND, CRASH_WATCH_COMMAND)
        assertFalse("-T 1 " in CRASH_WATCH_COMMAND)
    }

    @Test
    fun nativeCrashesOfSystemBinariesAreNotAppCrashes() {
        for (name in listOf("/system/bin/surfaceflinger", "/apex/com.android.runtime/bin/crash_dump64", "zygote64", "mediaserver")) {
            val line = "  1766400002.000  5000  5000 F DEBUG   : pid: 1, tid: 1, name: x  >>> $name <<<"
            assertNull(CrashLineReader().feed(line), name)
        }
    }
}
