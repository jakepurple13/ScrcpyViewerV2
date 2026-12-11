package com.programmersbox.scrcpyviewer.runmany

import com.programmersbox.scrcpyviewer.actions.ActionSource
import com.programmersbox.scrcpyviewer.actions.RunOnceAction
import com.programmersbox.scrcpyviewer.actions.ToggleAction
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.ui.devices.LinkedDevice
import com.programmersbox.scrcpyviewer.ui.mirror.QuickToggle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ActionTilesTest {
    @Test
    fun builtInsFollowUserActions() {
        val t = actionTiles(listOf(toggle("taps"), runOnce("clear")))
        assertEquals(
            listOf("taps", "clear", "builtin:DarkMode", "builtin:WiFi", "builtin:AirplaneMode", "builtin:ShowTaps", "builtin:AutoRotate"),
            t.map { it.id },
        )
    }

    @Test
    fun queryMatchesCommand() = assertEquals(
        listOf("builtin:WiFi"),
        filterTiles(actionTiles(emptyList()), "svc wifi", TileFilter.All, emptyList(), emptyList()).map { it.id },
    )

    @Test
    fun recentKeepsOrder() = assertEquals(
        listOf("b", "a"),
        filterTiles(tiles("a", "b"), "", TileFilter.Recent, emptyList(), listOf("b", "a")).map { it.id },
    )

    @Test
    fun toggleTaskUsesOnOrOff() =
        assertEquals("svc wifi disable", ActionTile.BuiltIn(QuickToggle.WiFi).task(on = false, values = emptyMap())!!.command)

    @Test
    fun refusedSubstitutionIsNull() =
        assertNull(ActionTile.Custom(runOnce("x", command = "sh -c {v}")).task(true, mapOf("v" to "a")))

    @Test
    fun cutsWifi() {
        assertTrue(ActionTile.BuiltIn(QuickToggle.WiFi).cutsWifi(false))
        assertFalse(ActionTile.BuiltIn(QuickToggle.WiFi).cutsWifi(true))
        assertTrue(ActionTile.BuiltIn(QuickToggle.AirplaneMode).cutsWifi(true))
    }

    @Test
    fun cutsWifiListsWifiOnlyPhones() {
        val both = LinkedDevice(usb("u1"), wifi("w1"))
        val w = LinkedDevice(null, wifi("w2"))
        assertEquals(listOf(w), wifiOnly(listOf(both, w, LinkedDevice(usb("u3"), null))))
    }

    @Test
    fun aiActionAlwaysConfirms() = assertTrue(ActionTile.Custom(runOnce("x", source = ActionSource.Ai)).alwaysConfirm())

    private fun toggle(id: String) = ToggleAction(id = id, name = id, on = "echo on", off = "echo off")

    private fun runOnce(id: String, command: String = "echo $id", source: ActionSource = ActionSource.User) =
        RunOnceAction(id = id, name = id, command = command, source = source)

    private fun tiles(vararg ids: String): List<ActionTile> = ids.map { ActionTile.Custom(runOnce(it)) }

    private fun usb(serial: String) = Device(serial, DeviceState.Device, "device", null, null, null, isTcp = false)

    private fun wifi(serial: String) = Device(serial, DeviceState.Device, "device", null, null, null, isTcp = true)
}
