package com.programmersbox.scrcpyviewer.repro

import com.programmersbox.scrcpyviewer.ui.mirror.network.exchange
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ReproReadsTest {
    private val commands = mutableListOf<String>()

    @Test
    fun layoutComesFromTheDumper() = runBlocking {
        val xml = "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation=\"0\"></hierarchy>"
        val reads = ReproReads({ _, cmd -> commands += cmd; "" }, { 0 }, dump = { xml })
        assertEquals(xml, reads.layout("S"))
        assertTrue(commands.isEmpty(), commands.toString())
    }

    @Test
    fun offsetIsHalfTheRoundTrip() = runBlocking {
        val clock = ArrayDeque(listOf(1_000L, 1_040L))
        val reads = ReproReads({ _, _ -> "5020\n" }, { clock.removeFirst() })
        assertEquals(4_000, reads.phoneOffsetMs("S"))
    }

    @Test
    fun logcatAsksFromTheStartAndCutsAtTheEnd() = runBlocking {
        val out = "     5.000  1000  1001 I Tag: early\n     9.000  1000  1001 E Tag: late\n    15.000  1000  1001 I Tag: after\n"
        val reads = ReproReads({ _, cmd -> commands += cmd; out }, { 0 })
        val part = assertNotNull(reads.logcat("S", fromMs = 0, toMs = 10_000, offsetMs = 4_000))
        assertTrue(commands.single().contains("-T 4.000"), commands.single())
        assertEquals(2, part.text.lines().count { it.isNotBlank() })
        assertEquals(1_000, part.fromMs, "the first line, on the computer's clock")
    }

    @Test
    fun oldDateWithoutNanosecondsFallsBackToSeconds() = runBlocking {
        val clock = ArrayDeque(listOf(1_000L, 1_040L))
        // Old toybox prints the unknown %3N back; plain %s works.
        val reads = ReproReads({ _, cmd -> if (cmd == "date +%s%3N") "53N\n" else "5\n" }, { clock.removeFirst() })
        assertEquals(5_500 - 1_020, reads.phoneOffsetMs("S"))
    }

    @Test
    fun logcatMayTakeLongerThanASmallRead() = runBlocking {
        // 300 ms answers: past a small read's 200 ms, well inside the log's 600 ms even on a slow CI runner.
        val reads = ReproReads({ _, _ -> kotlinx.coroutines.delay(300); "     5.000  1000  1001 I Tag: x\n" }, { 0 }, timeoutMs = 200)
        val skipped = mutableMapOf<ReproPart, String>()
        assertNull(reads.read(ReproPart.Device, skipped) { reads.device("S") }, "a small read gives up")
        assertEquals(600, reads.logcatTimeoutMs)
        assertNotNull(reads.read(ReproPart.Logcat, skipped, reads.logcatTimeoutMs) { reads.logcat("S", 0, 10_000, 0) })
        assertNull(skipped[ReproPart.Logcat])
    }

    @Test
    fun aSilentPhoneIsSkippedNotHung() = runBlocking {
        val reads = ReproReads({ _, _ -> awaitCancellation() }, { 0 }, timeoutMs = 50)
        val skipped = mutableMapOf<ReproPart, String>()
        assertNull(reads.read(ReproPart.Layout, skipped) { reads.layout("S") })
        assertEquals(REPRO_READ_TIMEOUT_TEXT, skipped[ReproPart.Layout])
        assertEquals("The phone didn't answer in 10 s", REPRO_READ_TIMEOUT_TEXT)
    }

    @Test
    fun harKeepsOnlyTheWindow() {
        val reads = ReproReads({ _, _ -> "" }, { 0 })
        val ex = listOf(1_000L, 5_000L, 20_000L).mapIndexed { i, at -> exchange(i.toLong(), 1000).copy(startedAt = at) }
        val har = assertNotNull(reads.har(ex, 0, 10_000))
        val entries = Json.parseToJsonElement(har).jsonObject.getValue("log").jsonObject.getValue("entries").jsonArray
        assertEquals(2, entries.size)
        assertNull(reads.har(ex, 30_000, 40_000), "nothing in the window")
    }

    @Test
    fun deviceReadsModelAndForegroundApp() = runBlocking {
        val out = "model=Pixel 8\nrelease=15\nlocale=en-US\nsize=Physical size: 1080x2400\n" +
            "top=  topResumedActivity=ActivityRecord{1 u0 com.app/.Main t5}\nversion=    versionName=2.3.1\n"
        val reads = ReproReads({ _, _ -> out }, { 0 })
        val json = Json.parseToJsonElement(assertNotNull(reads.device("S"))).jsonObject
        assertEquals("Pixel 8", json.getValue("model").toString().trim('"'))
        assertEquals("com.app", json.getValue("app").toString().trim('"'))
        assertEquals("2.3.1", json.getValue("appVersion").toString().trim('"'))
        assertEquals("S", json.getValue("serial").toString().trim('"'))
    }
}
