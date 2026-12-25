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
        assertEquals(ChangeLevel.Ask, AgentSettings().level(AgentSwitch.SendBroadcasts))
        assertEquals(ChangeLevel.Ask, AgentSettings(newToolLevel = ChangeLevel.Allow).level(AgentSwitch.SendBroadcasts))
        assertEquals(ChangeLevel.Off, AgentSettings(newToolLevel = ChangeLevel.Off).level(AgentSwitch.SendBroadcasts))
    }

    @Test
    fun notificationAndActivityFollowNewToolLevel() {
        for (s in listOf(AgentSwitch.PostNotifications, AgentSwitch.StartActivities)) {
            for (l in ChangeLevel.entries) assertEquals(l, AgentSettings(newToolLevel = l).level(s), "$s at $l")
        }
    }

    @Test
    fun sendGroupOnPhoneTab() {
        assertEquals(AgentTab.Phone, AgentGroup.Send.tab)
        assertEquals(
            listOf(AgentSwitch.PostNotifications, AgentSwitch.SendBroadcasts, AgentSwitch.StartActivities),
            AgentSwitch.entries.filter { it.group == AgentGroup.Send },
        )
        assertEquals("send a broadcast to", AgentSwitch.SendBroadcasts.promptPhrase)
    }

    private val emulators = listOf(AgentSwitch.EmulatorsRun, AgentSwitch.EmulatorsCreate, AgentSwitch.EmulatorsDelete)

    @Test
    fun emulatorDefaults() {
        fun at(l: ChangeLevel) = emulators.map(AgentSettings(newToolLevel = l)::level)
        assertEquals(listOf(ChangeLevel.Allow, ChangeLevel.Ask, ChangeLevel.Off), at(ChangeLevel.Allow))
        assertEquals(listOf(ChangeLevel.Ask, ChangeLevel.Ask, ChangeLevel.Off), at(ChangeLevel.Ask))
        assertEquals(listOf(ChangeLevel.Off, ChangeLevel.Off, ChangeLevel.Off), at(ChangeLevel.Off))
        assertTrue(AgentSettings().isOn(AgentSwitch.EmulatorsList))
    }

    @Test
    fun `an old file's Allow never lets an agent create or delete emulators unasked`() {
        val a = AgentSettings(enabled = true, changeMode = ChangeMode.Allow).normalized()
        assertEquals(listOf(ChangeLevel.Allow, ChangeLevel.Ask, ChangeLevel.Off), emulators.map(a::level))
        val off = AgentSettings(enabled = true, control = AgentControl.Off).normalized()
        assertEquals(List(3) { ChangeLevel.Off }, emulators.map(off::level))
    }

    @Test
    fun emulatorGroup() {
        assertEquals(AgentTab.Phone, AgentGroup.Emulators.tab)
        assertEquals(
            listOf("emulators_list", "emulators_run", "emulators_create", "emulators_delete"),
            AgentSwitch.entries.filter { it.group == AgentGroup.Emulators }.map { it.id },
        )
        assertEquals(SwitchKind.Reads, AgentSwitch.EmulatorsList.kind)
        val all = AgentSettings().withAllChanges(ChangeLevel.Allow)
        assertEquals(listOf(ChangeLevel.Allow, ChangeLevel.Allow, ChangeLevel.Off), emulators.map(all::level), "All allow leaves Off alone")
        val group = AgentSettings().withGroup(AgentGroup.Emulators, false).withGroup(AgentGroup.Emulators, true)
        assertEquals(listOf(ChangeLevel.Allow, ChangeLevel.Ask, ChangeLevel.Ask), emulators.map(group::level))
    }
}
