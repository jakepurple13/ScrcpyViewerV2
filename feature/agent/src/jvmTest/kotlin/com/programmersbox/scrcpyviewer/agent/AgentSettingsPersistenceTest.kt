package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.state.AppSettings
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentSettingsPersistenceTest {
    private val file = Files.createTempDirectory("settings").resolve("settings.json")

    @Test
    fun `file without agent loads defaults`() {
        Files.writeString(file, "{\"themeMode\":\"Dark\"}")
        assertEquals(AgentSettings(), AppSettings(file).settings.value.agent)
    }

    @Test
    fun `a file from before session mode reads Ask`() {
        Files.writeString(file, """{"agent":{"enabled":true,"changeMode":"Allow","key":"sv_k"}}""")
        assertEquals(SessionMode.Ask, AppSettings(file).settings.value.agent.sessionMode)
    }

    @Test
    fun `agent settings round-trip`() {
        val a = AgentSettings(
            enabled = true, switches = mapOf("clear_save" to false), changeLevels = mapOf("all_apps" to ChangeLevel.Allow), newToolLevel = ChangeLevel.Ask,
            sessionMode = SessionMode.Background, hideSecrets = false, extraSecretNames = listOf("X-Foo"), bodyLimitKb = 256,
            port = 50000, portFallback = false, key = "sv_abc",
        )
        AppSettings(file).update { it.copy(agent = a) }
        assertEquals(a, AppSettings(file).settings.value.agent)
    }

    private val posix = "posix" in FileSystems.getDefault().supportedFileAttributeViews()

    @Test
    fun `settings file is owner-only on POSIX when created`() {
        if (!posix) return
        AppSettings(file).update { it.copy(agent = AgentSettings(enabled = true, key = "sv_k")) }
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
    }

    @Test
    fun `a looser settings file is made owner-only`() {
        if (!posix) return
        Files.writeString(file, "{\"agent\":{\"key\":\"sv_k\"}}")
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"))
        AppSettings(file)
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
        AppSettings(file).update { it.copy(agent = it.agent.copy(enabled = true)) }
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)))
    }

    @Test
    fun `toString never contains the key`() {
        val s = com.programmersbox.scrcpyviewer.state.Settings(agent = AgentSettings(key = "sv_secret123"))
        assertFalse(s.toString().contains("sv_secret123"))
        assertFalse(s.agent.toString().contains("secret123"))
    }

    @Test
    fun `out-of-range port and body limit reset on load`() {
        Files.writeString(file, "{\"agent\":{\"port\":80,\"bodyLimitKb\":5,\"key\":\"sv_k\"}}")
        val a = AppSettings(file).settings.value.agent
        assertEquals(47321, a.port)
        assertEquals(64, a.bodyLimitKb)
        assertEquals("sv_k", a.key)
        Files.writeString(file, "{\"agent\":{\"port\":50000,\"bodyLimitKb\":256}}")
        assertEquals(50000, AppSettings(file).settings.value.agent.port)
        assertEquals(256, AppSettings(file).settings.value.agent.bodyLimitKb)
    }

    @Test
    fun `old Off turns every change switch off`() {
        Files.writeString(file, """{"agent":{"control":"Off","key":"sv_k"}}""")
        val a = AppSettings(file).settings.value.agent
        AgentSwitch.entries.filter { it.kind == SwitchKind.Changes }.forEach { assertFalse(a.isOn(it), it.id) }
        assertTrue(a.isOn(AgentSwitch.CaptureRead))
        assertEquals(ChangeLevel.Ask, a.newToolLevel)
        assertNull(a.control)
    }

    @Test
    fun `old Off beats old allApps true`() {
        Files.writeString(file, """{"agent":{"control":"Off","allApps":true,"key":"sv_k"}}""")
        assertFalse(AppSettings(file).settings.value.agent.isOn(AgentSwitch.AllApps))
    }

    @Test
    fun `explicit switch entry beats old Off`() {
        Files.writeString(file, """{"agent":{"control":"Off","switches":{"capture_control":true},"key":"sv_k"}}""")
        val a = AppSettings(file).settings.value.agent
        assertTrue(a.isOn(AgentSwitch.CaptureControl))
        assertFalse(a.isOn(AgentSwitch.AllApps))
    }

    @Test
    fun `old Allow becomes change mode Allow`() {
        Files.writeString(file, """{"agent":{"control":"Allow","key":"sv_k"}}""")
        val a = AppSettings(file).settings.value.agent
        assertEquals(ChangeLevel.Allow, a.newToolLevel)
        assertTrue(a.isOn(AgentSwitch.CaptureControl))
        assertNull(a.control)
    }

    @Test
    fun `old allApps and clearAndSave become switches`() {
        Files.writeString(file, """{"agent":{"allApps":true,"clearAndSave":false,"key":"sv_k"}}""")
        val a = AppSettings(file).settings.value.agent
        assertTrue(a.isOn(AgentSwitch.AllApps))
        assertFalse(a.isOn(AgentSwitch.ClearSave))
        assertNull(a.allApps)
        assertNull(a.clearAndSave)
    }

    @Test
    fun `a saved file has no legacy keys an older build would reject`() {
        Files.writeString(file, """{"agent":{"control":"Allow","allApps":true,"clearAndSave":false,"key":"sv_k"}}""")
        AppSettings(file).update { it.copy(agent = it.agent.copy(enabled = true)) }
        val saved = Files.readString(file)
        for (legacy in listOf("control", "allApps", "clearAndSave")) assertFalse("\"$legacy\"" in saved, "$legacy in $saved")
        val a = AppSettings(file).settings.value.agent
        assertEquals(ChangeLevel.Allow, a.newToolLevel)
        assertTrue(a.isOn(AgentSwitch.AllApps))
        assertFalse(a.isOn(AgentSwitch.ClearSave))
    }

    @Test
    fun `defaults have every switch on but Watch every app, Offline for the whole phone and Delete emulators`() {
        val a = AgentSettings()
        val off = setOf(AgentSwitch.AllApps, AgentSwitch.WholePhoneOffline, AgentSwitch.EmulatorsDelete)
        off.forEach { assertFalse(a.isOn(it)) }
        AgentSwitch.entries.filter { it !in off }.forEach { assertTrue(a.isOn(it)) }
    }

    @Test
    fun `group switch sets every switch in it`() {
        val a = AgentSettings().withGroup(AgentGroup.Capture, false)
        AgentSwitch.entries.filter { it.group == AgentGroup.Capture }.forEach { assertFalse(a.isOn(it)) }
    }

    @Test
    fun `a saved file has levels and no change mode`() {
        Files.writeString(file, """{"agent":{"enabled":true,"changeMode":"Allow","key":"sv_k"}}""")
        AppSettings(file).update { it.copy(agent = it.agent.copy(port = 47322)) }
        val saved = Files.readString(file)
        assertTrue("\"changeLevels\"" in saved, saved)
        assertFalse("\"changeMode\"" in saved, saved)
        assertEquals(ChangeLevel.Allow, AppSettings(file).settings.value.agent.newToolLevel)
    }

    @Test
    fun `a new install keeps Allow across a restart`() {
        AppSettings(file).update { it.copy(agent = it.agent.copy(enabled = true, key = "sv_k").withSwitch(AgentSwitch.Export, false)) }
        val a = AppSettings(file).settings.value.agent
        assertEquals(ChangeLevel.Allow, a.level(AgentSwitch.Input))
        assertEquals(ChangeLevel.Ask, a.level(AgentSwitch.AppControl))
        assertEquals(ChangeLevel.Off, a.level(AgentSwitch.AllApps))
        assertEquals(ChangeLevel.Allow, a.newToolLevel)
    }

    @Test
    fun `a file from before the emulator switches gets their defaults and keeps its levels`() {
        Files.writeString(
            file,
            """{"agent":{"enabled":true,"switches":{"macros_list":false},"changeLevels":{"input":"Ask","all_apps":"Allow"},"newToolLevel":"Allow","key":"sv_k"}}""",
        )
        val a = AppSettings(file).settings.value.agent
        assertTrue(a.isOn(AgentSwitch.EmulatorsList))
        assertEquals(ChangeLevel.Allow, a.level(AgentSwitch.EmulatorsRun))
        assertEquals(ChangeLevel.Ask, a.level(AgentSwitch.EmulatorsCreate))
        assertEquals(ChangeLevel.Off, a.level(AgentSwitch.EmulatorsDelete))
        assertFalse(a.isOn(AgentSwitch.MacrosList))
        assertEquals(mapOf("input" to ChangeLevel.Ask, "all_apps" to ChangeLevel.Allow), a.changeLevels)
    }
}
