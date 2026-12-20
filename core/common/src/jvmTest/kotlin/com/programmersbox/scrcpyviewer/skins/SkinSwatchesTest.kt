package com.programmersbox.scrcpyviewer.skins

import kotlin.test.Test
import kotlin.test.assertEquals

class SkinSwatchesTest {
    @Test
    fun equalizerSwatches() {
        val file = BuiltinSkins.files.first { it.first == BuiltinSkins.first }.second.second
        val spec = (SkinResolver.resolve(file, false) { null } as SkinResolve.Ok).spec
        val swatches = skinSwatches(spec)
        assertEquals(5, swatches.size)
        assertEquals(spec.colors["primary"], swatches[2])
    }
}
