package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.error
import com.programmersbox.scrcpyviewer.agent.obj
import com.programmersbox.scrcpyviewer.agent.ok
import com.programmersbox.scrcpyviewer.agent.withSwitch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppToolsTest {
    private var harness: AgentHarness? = null

    @AfterTest
    fun tearDown() {
        harness?.close()
    }

    private val device = Device("serial", DeviceState.Device, "device", "Pixel", "p", 1, false)
    private val dump = checkNotNull(javaClass.getResource("/agent/dumpsys_package_settings.txt")).readText()

    private fun harness(adb: FakeAgentAdb, settings: AgentSettings? = null) = AgentHarness(
        PhoneDeps(adb, { listOf(device) }, null, { Path.of("") }, { Path.of("") }, { emptyList() }, LogcatBuffers { null }),
        settings,
    ).also { harness = it }

    @Test
    fun thirdPartyOnlyByDefault(): Unit = runBlocking {
        val adb = FakeAgentAdb("cmd package list packages" to "package:com.b.two\r\npackage:com.a.one\n")
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("list_apps", "serial" to "serial").ok().obj
        assertEquals(listOf("com.a.one", "com.b.two"), r["packages"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertEquals("cmd package list packages -3", adb.commands.single())
        assertEquals("serial · 2 apps", h.activity.events.value.single().summary)
        client.call("list_apps", "serial" to "serial", "third_party_only" to false).ok()
        assertEquals("cmd package list packages", adb.commands.last())
    }

    @Test
    fun filterAndCap(): Unit = runBlocking {
        val many = (1..600).joinToString("\n") { "package:com.many.app$it" } + "\npackage:org.other.Thing"
        val h = harness(FakeAgentAdb("cmd package list packages" to many))
        val client = h.connect(h.start(), "claude-code")
        val capped = client.call("list_apps", "serial" to "serial").ok().obj
        assertEquals(500, capped["packages"]!!.jsonArray.size)
        assertTrue("601" in capped["note"]!!.jsonPrimitive.content, capped.toString())
        val byFilter = client.call("list_apps", "serial" to "serial", "filter" to "OTHER.thing").ok().obj
        assertEquals(listOf("org.other.Thing"), byFilter["packages"]!!.jsonArray.map { it.jsonPrimitive.content })
        assertNull(byFilter["note"])
    }

    @Test
    fun appInfoParsesVersionInstallAndPermissions(): Unit = runBlocking {
        val info = assertNotNull(parseAppInfo(dump, "com.android.settings"))
        assertEquals("12", info.versionName)
        assertEquals(31L, info.versionCode)
        assertEquals("2008-12-31 17:00:00", info.firstInstall)
        assertEquals("2008-12-31 17:00:00", info.lastUpdate)
        assertTrue(info.system)
        assertFalse(info.debuggable)
        val byName = info.permissions.associate { it.name to it.granted }
        assertEquals(true, byName["android.permission.WRITE_SETTINGS"], "install permission")
        assertEquals(true, byName["android.permission.CALL_PHONE"], "runtime permission")
        assertEquals(false, byName["android.permission.READ_CONTACTS"], "denied runtime permission")
        assertEquals(false, byName["android.permission.WRITE_MEDIA_STORAGE"], "requested, never granted")
        assertNull(byName["android.permission.REAL_GET_TASKS"], "granted but not requested")
        assertNull(parseAppInfo(dump, "com.nope.app"))
        val debug = dump.replace("flags=[ SYSTEM HAS_CODE", "flags=[ DEBUGGABLE HAS_CODE")
        assertTrue(assertNotNull(parseAppInfo(debug, "com.android.settings")).debuggable)

        val adb = FakeAgentAdb("dumpsys package com.android.settings" to dump)
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("app_info", "serial" to "serial", "package" to "com.android.settings").ok().obj
        assertEquals("12", r["versionName"]!!.jsonPrimitive.content)
        assertEquals("serial · com.android.settings", h.activity.events.value.single().summary)
    }

    private val sharedDump = """
        Packages:
          Package [com.example.shared] (aa):
            userId=10050
            sharedUser=SharedUserSetting{bb com.example.uid/10050}
            versionCode=7 minSdk=24 targetSdk=34
            versionName=1.0
            flags=[ HAS_CODE ALLOW_CLEAR_USER_DATA ]
            requested permissions:
              android.permission.CAMERA
              android.permission.READ_CONTACTS
              android.permission.INTERNET
            User 0: ceDataInode=1 installed=true
              gids=[3003]
            User 10: ceDataInode=2 installed=true
          Package [com.example.multi] (cc):
            userId=10060
            versionCode=3 minSdk=24 targetSdk=34
            versionName=2.0
            flags=[ HAS_CODE ]
            requested permissions:
              android.permission.CAMERA
              android.permission.RECORD_AUDIO
            User 0: ceDataInode=3 installed=true
              runtime permissions:
                android.permission.CAMERA: granted=true, flags=[ USER_SET ]
                android.permission.RECORD_AUDIO: granted=false, flags=[ ]
            User 10: ceDataInode=4 installed=true
              runtime permissions:
                android.permission.CAMERA: granted=false, flags=[ ]
                android.permission.RECORD_AUDIO: granted=true, flags=[ USER_SET ]

        Shared users:
          SharedUser [com.example.uid] (bb):
            userId=10050
            Packages:
              PackageSetting{dd com.example.shared/10050}
            install permissions:
              android.permission.INTERNET: granted=true
            User 0:
              gids=[3003]
              runtime permissions:
                android.permission.CAMERA: granted=true, flags=[ USER_SET ]
                android.permission.READ_CONTACTS: granted=false, flags=[ ]
            User 10:
              runtime permissions:
                android.permission.READ_CONTACTS: granted=true, flags=[ USER_SET ]
    """.trimIndent()

    @Test
    fun sharedUserAppsReadTheSharedUsersGrants() {
        val info = assertNotNull(parseAppInfo(sharedDump, "com.example.shared"))
        assertEquals(
            mapOf(
                "android.permission.CAMERA" to true,
                "android.permission.READ_CONTACTS" to false,
                "android.permission.INTERNET" to true,
            ),
            info.permissions.associate { it.name to it.granted },
        )
    }

    @Test
    fun userZerosGrantsWinOverOtherUsers() {
        val info = assertNotNull(parseAppInfo(sharedDump, "com.example.multi"))
        assertEquals(
            mapOf("android.permission.CAMERA" to true, "android.permission.RECORD_AUDIO" to false),
            info.permissions.associate { it.name to it.granted },
        )
        // No User 0 (a work profile only): the lowest user's grants count.
        val noOwner = sharedDump.replace("User 0: ceDataInode=3", "User 11: ceDataInode=3")
        assertEquals(
            mapOf("android.permission.CAMERA" to false, "android.permission.RECORD_AUDIO" to true),
            assertNotNull(parseAppInfo(noOwner, "com.example.multi")).permissions.associate { it.name to it.granted },
        )
    }

    @Test
    fun missingAppIsBadArgs(): Unit = runBlocking {
        val h = harness(FakeAgentAdb("dumpsys package" to "Unable to find package: com.nope.app\n"))
        val client = h.connect(h.start(), "claude-code")
        assertEquals(
            "com.nope.app isn't installed on serial.",
            client.call("app_info", "serial" to "serial", "package" to "com.nope.app").error(),
        )
    }

    @Test
    fun appInfoRejectsABadPackageName(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        assertTrue("package" in client.call("app_info", "serial" to "serial", "package" to "x; reboot").error())
        assertTrue("package" in client.call("app_info", "serial" to "serial").error())
        assertTrue(adb.commands.isEmpty())
    }

    @Test
    fun switchOffRefuses(): Unit = runBlocking {
        val base = AgentSettings(enabled = true, key = "k")
        val h = harness(FakeAgentAdb(), base.withSwitch(AgentSwitch.AppsList, false))
        val client = h.connect(h.start(), "claude-code")
        val msg = "\"List apps\" is off in Scrcpy Vwr Settings › AI › Phone. Ask the user to turn it on."
        assertEquals(msg, client.call("list_apps", "serial" to "serial").error())
        assertEquals(msg, client.call("app_info", "serial" to "serial", "package" to "com.a.b").error())
    }
}
