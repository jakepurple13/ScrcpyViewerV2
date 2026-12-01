package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.state.AppSettings
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class AgentSettingsPersistenceTest {
    private val file = Files.createTempDirectory("settings").resolve("settings.json")

    @Test
    fun `file without agent loads defaults`() {
        Files.writeString(file, "{\"themeMode\":\"Dark\"}")
        assertEquals(AgentSettings(), AppSettings(file).settings.value.agent)
    }

    @Test
    fun `agent settings round-trip`() {
        val a = AgentSettings(
            enabled = true, control = AgentControl.Allow, allApps = true,
            clearAndSave = false, hideSecrets = false, extraSecretNames = listOf("X-Foo"), bodyLimitKb = 256,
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
}
