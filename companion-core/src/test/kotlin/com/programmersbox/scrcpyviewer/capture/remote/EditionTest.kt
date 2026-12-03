package com.programmersbox.scrcpyviewer.capture.remote

import com.programmersbox.scrcpyviewer.remote.Edition
import kotlin.test.Test
import kotlin.test.assertEquals

class EditionTest {
    @Test
    fun wearMetaIsWear() = assertEquals(Edition.Wear, editionOf("Wear"))

    @Test
    fun missingMetaIsPhone() {
        assertEquals(Edition.Phone, editionOf(null))
        assertEquals(Edition.Phone, editionOf("Phone"))
    }
}
