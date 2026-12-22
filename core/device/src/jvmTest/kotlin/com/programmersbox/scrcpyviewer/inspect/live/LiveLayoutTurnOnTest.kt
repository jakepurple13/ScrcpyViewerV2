package com.programmersbox.scrcpyviewer.inspect.live

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class LiveLayoutTurnOnTest {
    private val talkBack = "com.google.android.marvin.talkback/.TalkBackService"
    private val phone = FakeLayoutPhone()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var setting: String? = talkBack
    private var companion = CompanionLayoutStatus.Ready
    /** A phone whose policy refuses the service: our entry is written, but it never starts. */
    private var blocked = false

    init {
        phone.sayHello = false
        phone.shellAnswer = { cmd ->
            when {
                cmd.startsWith("settings get secure enabled_accessibility_services") -> setting ?: "null"
                cmd.startsWith("settings put secure enabled_accessibility_services") ->
                    "".also { setting = cmd.substringAfter("enabled_accessibility_services ").trim('\'', ' ') }
                cmd.startsWith("settings delete secure enabled_accessibility_services") -> "".also { setting = null }
                else -> ""
            }.also { phone.sayHello = !blocked && hasLayoutService(setting) }
        }
    }

    private val live = LiveLayout(
        adb = phone, scope = scope, computer = { "Mac" }, offOnDisconnect = { true }, appVersion = "1.35.0",
        companion = object : CompanionSetup {
            override suspend fun status(serial: String) = companion
            override suspend fun install(serial: String) = true
        },
    )

    @AfterTest
    fun tearDown() {
        scope.cancel()
        phone.close()
    }

    @Test
    fun turnOnKeepsOtherServices() = runBlocking {
        assertIs<LiveState.On>(live.turnOn("S"))
        assertEquals("$talkBack:$LAYOUT_SERVICE", setting)
        assertTrue("settings put secure accessibility_enabled 1" in phone.shells)
    }

    @Test
    fun turnOnWithNoCompanionSaysSo() = runBlocking {
        companion = CompanionLayoutStatus.Missing
        assertEquals(LiveState.NoCompanion, live.turnOn("S"))
        assertTrue(phone.shells.none { it.startsWith("settings put") })
        assertEquals(LiveState.NoCompanion, live.state("S"))
    }

    @Test
    fun turnOnOutdated() = runBlocking {
        companion = CompanionLayoutStatus.Outdated
        assertEquals(LiveState.Outdated, live.turnOn("S"))
        assertTrue(phone.shells.none { it.startsWith("settings put") })
    }

    @Test
    fun turnOnThatNeverAnswersIsBlocked() {
        blocked = true
        val start = System.nanoTime()
        runBlocking { assertEquals(LiveState.Blocked, live.turnOn("S")) }
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue(ms < 8_000, "took $ms ms")
    }

    @Test
    fun turnOnWithAnUnreadableSettingWritesNothing() = runBlocking {
        setting = "cmd: Can't find service: settings"
        assertEquals(LiveState.Blocked, live.turnOn("S"))
        assertEquals("cmd: Can't find service: settings", setting)
        assertTrue(phone.shells.none { it.startsWith("settings put") }, phone.shells.toString())
    }

    @Test
    fun turnOnThatFailsOverAdbEndsOff() = runBlocking {
        val answer = phone.shellAnswer
        phone.shellAnswer = { if (it.startsWith("settings put")) throw java.io.IOException("device gone") else answer(it) }
        assertEquals(LiveState.Off, live.turnOn("S"))
        assertEquals(LiveState.Off, live.state("S"))
    }

    @Test
    fun turnOffRemovesOnlyOurs() = runBlocking {
        live.turnOn("S")
        live.turnOff("S")
        assertEquals(talkBack, setting)
        assertEquals(LiveState.Off, live.state("S"))
        assertTrue(phone.shells.none { it.contains("accessibility_enabled 0") })
    }

    @Test
    fun turnOffWhenOnlyOursDeletes() = runBlocking {
        setting = null
        live.turnOn("S")
        assertEquals(LAYOUT_SERVICE, setting)
        live.turnOff("S")
        assertEquals(null, setting)
        assertTrue("settings delete secure enabled_accessibility_services" in phone.shells)
    }

    @Test
    fun openingSettingsUsesTheListPage() = runBlocking {
        live.openSettingsOnPhone("S")
        assertEquals("am start -a android.settings.ACCESSIBILITY_SETTINGS", phone.shells.single())
    }
}
