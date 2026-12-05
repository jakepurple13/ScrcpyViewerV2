package com.programmersbox.scrcpyviewer.presets

import com.programmersbox.scrcpyviewer.options.OptionValues
import com.programmersbox.scrcpyviewer.state.DeviceOptionsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BuiltInPresetsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val dir = Files.createTempDirectory("builtins")
    private val file = dir.resolve("presets.json")
    private val a = Preset("a", "A", options = OptionValues(mapOf("max-size" to "800")))

    private fun store() = PresetStore(file, scope, builtIns = BuiltInPresets.all)

    @Test
    fun builtInComesFirstAndIsNotSaved() {
        val s = store()
        s.upsert(a)
        assertEquals(listOf(BuiltInPresets.REMOTE_LOW_DATA_ID, "a"), s.presets.value.map { it.id })
        assertTrue(s.presets.value.first().builtIn)
        assertFalse(Files.readString(file).contains(BuiltInPresets.REMOTE_LOW_DATA_ID))
        assertEquals(listOf(BuiltInPresets.REMOTE_LOW_DATA_ID, "a"), store().presets.value.map { it.id })
    }

    @Test
    fun builtInCannotBeDeletedOrOverwritten() {
        val s = store()
        s.delete(BuiltInPresets.REMOTE_LOW_DATA_ID)
        s.upsert(BuiltInPresets.remoteLowData.copy(name = "Mine", options = OptionValues(emptyMap())))
        s.upsertAll(listOf(BuiltInPresets.remoteLowData.copy(name = "Imported")))
        assertEquals(listOf(BuiltInPresets.remoteLowData), s.presets.value)
        assertTrue(s.isNameTaken("Remote (low data)"))
    }

    @Test
    fun duplicateOfBuiltInIsEditable() {
        val copy = store().duplicate(BuiltInPresets.REMOTE_LOW_DATA_ID)
        assertFalse(copy.builtIn)
        assertEquals("Remote (low data) (2)", copy.name)
        assertEquals(BuiltInPresets.remoteLowData.options, copy.options)
        assertEquals(listOf(BuiltInPresets.REMOTE_LOW_DATA_ID, copy.id), store().presets.value.map { it.id })
    }

    @Test
    fun lowDataValues() {
        val e = BuiltInPresets.remoteLowData.options.entries
        assertEquals("2M", e["video-bit-rate"])
        assertEquals("30", e["max-fps"])
        assertEquals("1024", e["max-size"])
        assertEquals("Remote (low data)", BuiltInPresets.remoteLowData.name)
    }

    @Test
    fun remoteKeyStartsFromLowData() {
        val s = store()
        s.upsert(a)
        s.setDefault("a")
        val options = DeviceOptionsStore(dir.resolve("devices.json"), s, scope)
        val ws = options.workingSet("remote:3A28").value
        assertEquals(BuiltInPresets.remoteLowData.options, ws.values)
        assertEquals(BuiltInPresets.REMOTE_LOW_DATA_ID, ws.basePresetId)
        assertFalse(options.isModified("remote:3A28"))
    }

    @Test
    fun usbKeyStillUsesDefault() {
        val s = store()
        s.upsert(a)
        s.setDefault("a")
        val options = DeviceOptionsStore(dir.resolve("devices.json"), s, scope)
        assertEquals("a", options.workingSet("3A28").value.basePresetId)
    }

    @Test
    fun saveToBuiltInBaseChangesNothing() {
        val s = store()
        val options = DeviceOptionsStore(dir.resolve("devices.json"), s, scope)
        options.edit("remote:3A28", OptionValues(mapOf("max-size" to "640")))
        options.saveToBasePreset("remote:3A28")
        assertEquals(BuiltInPresets.remoteLowData, s.presets.value.first())
    }
}
