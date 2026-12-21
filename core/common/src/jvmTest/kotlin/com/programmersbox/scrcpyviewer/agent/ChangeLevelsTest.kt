package com.programmersbox.scrcpyviewer.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChangeLevelsTest {
    private fun AgentSettings.assertNewInstallDefaults() {
        assertEquals(ChangeLevel.Ask, level(AgentSwitch.AppControl))
        assertEquals(ChangeLevel.Off, level(AgentSwitch.AllApps))
        assertEquals(ChangeLevel.Allow, level(AgentSwitch.Input))
        assertEquals(ChangeLevel.Allow, newToolLevel)
    }

    @Test
    fun `new install defaults`() = AgentSettings().normalized().assertNewInstallDefaults()

    @Test
    fun `untouched old file is a new install`() = AgentSettings(changeMode = null).normalized().assertNewInstallDefaults()

    @Test
    fun `a file with a saved change mode is an existing install`() =
        AgentSettings(changeMode = ChangeMode.Ask).normalized().let {
            assertEquals(ChangeLevel.Ask, it.newToolLevel)
        }

    @Test
    fun `migrates Ask mode`() {
        val a = AgentSettings(enabled = true, changeMode = ChangeMode.Ask, switches = mapOf("input" to false)).normalized()
        assertEquals(ChangeLevel.Off, a.level(AgentSwitch.Input))
        assertEquals(ChangeLevel.Ask, a.level(AgentSwitch.DeviceSettings))
        assertEquals(ChangeLevel.Off, a.level(AgentSwitch.AllApps))
        assertEquals(ChangeLevel.Ask, a.newToolLevel)
        assertNull(a.changeMode)
        AgentSwitch.entries.filter { it.kind == SwitchKind.Changes }.forEach { assertTrue(it.id in a.changeLevels, it.id) }
    }

    @Test
    fun `migrates Allow mode`() {
        val a = AgentSettings(enabled = true, changeMode = ChangeMode.Allow, switches = mapOf("all_apps" to true)).normalized()
        assertEquals(ChangeLevel.Allow, a.level(AgentSwitch.AllApps))
        assertEquals(ChangeLevel.Allow, a.level(AgentSwitch.AppControl))
        assertEquals(ChangeLevel.Allow, a.newToolLevel)
    }

    @Test
    fun `a missing level follows the new tool level`() {
        val a = AgentSettings(newToolLevel = ChangeLevel.Ask)
        assertEquals(ChangeLevel.Ask, a.level(AgentSwitch.Input))
        assertEquals(ChangeLevel.Off, a.level(AgentSwitch.AllApps))
        assertEquals(ChangeLevel.Ask, a.level(AgentSwitch.AppControl))
    }

    @Test
    fun `all changes skips tools that are Off`() {
        val a = AgentSettings(newToolLevel = ChangeLevel.Ask)
            .withLevel(AgentSwitch.Input, ChangeLevel.Off).withLevel(AgentSwitch.LogcatClear, ChangeLevel.Ask)
            .withAllChanges(ChangeLevel.Allow)
        assertEquals(ChangeLevel.Off, a.level(AgentSwitch.Input))
        assertEquals(ChangeLevel.Allow, a.level(AgentSwitch.LogcatClear))
        assertEquals(ChangeLevel.Ask, a.newToolLevel)
    }

    @Test
    fun `switching a change tool on restores the new tool level`() {
        val a = AgentSettings(newToolLevel = ChangeLevel.Ask).withLevel(AgentSwitch.Input, ChangeLevel.Off)
        assertEquals(ChangeLevel.Ask, a.withSwitch(AgentSwitch.Input, true).level(AgentSwitch.Input))
        assertEquals(ChangeLevel.Off, a.withSwitch(AgentSwitch.Input, true).withSwitch(AgentSwitch.Input, false).level(AgentSwitch.Input))
    }

    @Test
    fun `isOn of a change tool is not Off`() {
        val a = AgentSettings().withLevel(AgentSwitch.Input, ChangeLevel.Ask)
        assertTrue(a.isOn(AgentSwitch.Input))
        assertEquals(false, a.withLevel(AgentSwitch.Input, ChangeLevel.Off).isOn(AgentSwitch.Input))
    }

    @Test
    fun `switching a group on never raises a tool past its default`() {
        val a = AgentSettings().withGroup(AgentGroup.Apps, false).withGroup(AgentGroup.Apps, true).withGroup(AgentGroup.Capture, true)
        assertEquals(ChangeLevel.Ask, a.level(AgentSwitch.AppControl))
        assertEquals(ChangeLevel.Ask, a.level(AgentSwitch.AllApps), "a default-Off tool comes on at Ask")
        assertEquals(ChangeLevel.Allow, a.level(AgentSwitch.CaptureControl))
    }

    @Test
    fun `network conditions follow the new tool level and whole phone starts off`() {
        val fresh = AgentSettings().normalized()
        assertEquals(ChangeLevel.Allow, fresh.level(AgentSwitch.NetworkConditions))
        assertEquals(ChangeLevel.Off, fresh.level(AgentSwitch.WholePhoneOffline))
        val asks = AgentSettings(changeMode = ChangeMode.Ask).normalized()
        assertEquals(ChangeLevel.Ask, asks.level(AgentSwitch.NetworkConditions))
        assertEquals(ChangeLevel.Off, asks.level(AgentSwitch.WholePhoneOffline))
        assertEquals(AgentTab.Network, AgentSwitch.NetworkConditions.group.tab)
        assertEquals("Network conditions", AgentSwitch.WholePhoneOffline.group.title)
    }

    @Test
    fun broadcastDefaults() {
        kotlin.test.assertEquals(ChangeLevel.Ask, AgentSettings().level(AgentSwitch.SendBroadcasts))
        kotlin.test.assertEquals(ChangeLevel.Ask, AgentSettings(newToolLevel = ChangeLevel.Allow).level(AgentSwitch.SendBroadcasts))
        kotlin.test.assertEquals(ChangeLevel.Off, AgentSettings(newToolLevel = ChangeLevel.Off).level(AgentSwitch.SendBroadcasts))
    }

    @Test
    fun notificationAndActivityFollowNewToolLevel() {
        for (s in listOf(AgentSwitch.PostNotifications, AgentSwitch.StartActivities)) {
            for (l in ChangeLevel.entries) kotlin.test.assertEquals(l, AgentSettings(newToolLevel = l).level(s), "$s at $l")
        }
    }

    @Test
    fun sendGroupOnPhoneTab() {
        kotlin.test.assertEquals(AgentTab.Phone, AgentGroup.Send.tab)
        kotlin.test.assertEquals(
            listOf(AgentSwitch.PostNotifications, AgentSwitch.SendBroadcasts, AgentSwitch.StartActivities),
            AgentSwitch.entries.filter { it.group == AgentGroup.Send },
        )
        kotlin.test.assertEquals("send a broadcast to", AgentSwitch.SendBroadcasts.promptPhrase)
    }
}
