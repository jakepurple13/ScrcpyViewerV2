package com.programmersbox.scrcpyviewer.inspect.live

import com.programmersbox.scrcpyviewer.capture.protocol.LayoutMessage
import com.programmersbox.scrcpyviewer.inspect.ScreenDumper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class PreferLiveDumperTest {
    private val phone = FakeLayoutPhone()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val live = LiveLayout(phone, scope, { "Mac" }, { true }, "1.35.0")
    private val old = ScreenDumper { "uiautomator says hi" }
    private val dumper = PreferLiveDumper(live, old)

    @AfterTest
    fun tearDown() {
        scope.cancel()
        phone.close()
    }

    @Test
    fun offUsesUiautomator() = runBlocking {
        assertEquals("uiautomator says hi", dumper.dump("S"))
        assertEquals(0, phone.dumps.size)
    }

    @Test
    fun onUsesLive() = runBlocking {
        live.probe("S")
        assertEquals(FakeLayoutPhone.XML, dumper.dump("S"))
    }

    @Test
    fun liveNullFallsBack() = runBlocking {
        phone.answer = { LayoutMessage.DumpFailed(it.id, "null root node") }
        live.probe("S")
        assertEquals("uiautomator says hi", dumper.dump("S"))
    }

    @Test
    fun untrustedAnswersFallBack() = runBlocking {
        live.probe("S")
        listOf("hello", "<html><body/></html>", "<?xml version='1.0'?><screen/>").forEach { bad ->
            phone.answer = { LayoutMessage.DumpResult(it.id, bad) }
            assertEquals("uiautomator says hi", dumper.dump("S"), "for $bad")
        }
    }
}
