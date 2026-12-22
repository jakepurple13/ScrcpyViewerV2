package com.programmersbox.scrcpyviewer.ui.mirror.send

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.send.Components
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.settings.click
import com.programmersbox.scrcpyviewer.ui.settings.helpScene
import com.programmersbox.scrcpyviewer.ui.settings.node
import com.programmersbox.scrcpyviewer.ui.settings.nodes
import com.programmersbox.scrcpyviewer.ui.settings.type
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ComponentPickerTest {
    private val apps = listOf(
        DeviceApp("com.google.android.deskclock", "Clock", system = false, versionName = null, versionCode = null),
        DeviceApp("com.android.settings", "Settings", system = true, versionName = null, versionCode = null),
    )
    private val clock = Components(
        activities = listOf("com.google.android.deskclock/com.android.deskclock.DeskClock"),
        receivers = listOf("com.google.android.deskclock/com.android.deskclock.AlarmInitReceiver"),
    )

    private class Holder {
        var value by mutableStateOf("")
    }

    private fun scene(h: Holder, kind: PickKind, load: suspend (String) -> Components? = { clock }): SceneDriver = helpScene(700, 700) {
        CompositionLocalProvider(LocalReduceMotion provides true) {
            ComponentField(h.value, { h.value = it }, kind, { apps }, load, motion = false)
        }
    }.also { it.frames(10) }

    private fun SceneDriver.open() {
        click(assertNotNull(nodes().firstOrNull { n -> n.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it == "Pick" } == true }).boundsInRoot.center)
        frames(20)
    }

    @Test
    fun pickFillsTheField() = onEdt {
        val h = Holder()
        val d = scene(h, PickKind.Receiver)
        d.open()
        d.click("Clock")
        d.frames(20)
        d.click("com.android.deskclock.AlarmInitReceiver")
        d.frames(10)
        assertEquals("com.google.android.deskclock/com.android.deskclock.AlarmInitReceiver", h.value)
        d.scene.close()
    }

    @Test
    fun searchFilters() = onEdt {
        val d = scene(Holder(), PickKind.Activity)
        d.open()
        d.click("Search apps")
        d.type("clo")
        d.frames(10)
        assertNotNull(d.node("Clock"))
        assertNull(d.node("Settings"))
        d.scene.close()
    }

    @Test
    fun emptyComponentsSaysSo() = onEdt {
        val d = scene(Holder(), PickKind.Receiver) { Components(emptyList(), emptyList()) }
        d.open()
        d.click("Clock")
        d.frames(20)
        assertNotNull(d.node("No receivers found; type one"))
        d.scene.close()
    }

    @Test
    fun unreadableAppSaysSo() = onEdt {
        val d = scene(Holder(), PickKind.Activity) { null }
        d.open()
        d.click("Clock")
        d.frames(20)
        assertNotNull(d.node("Couldn't read this app"))
        d.scene.close()
    }

    @Test
    fun backReturnsToApps() = onEdt {
        val d = scene(Holder(), PickKind.Activity)
        d.open()
        d.click("Clock")
        d.frames(20)
        d.click("‹ Clock")
        d.frames(20)
        assertNotNull(d.node("Settings"))
        d.scene.close()
    }
}
