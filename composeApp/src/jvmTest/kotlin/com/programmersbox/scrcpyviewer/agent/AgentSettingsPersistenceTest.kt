package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.state.AppSettings
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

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
}
