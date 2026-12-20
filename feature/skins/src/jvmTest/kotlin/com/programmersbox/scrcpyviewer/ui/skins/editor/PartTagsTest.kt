package com.programmersbox.scrcpyviewer.ui.skins.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import com.programmersbox.scrcpyviewer.skins.SkinSlot
import com.programmersbox.scrcpyviewer.skins.SkinState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PartTagsTest {
    @Test
    fun tagsSmallestWins() {
        val tags = PartTags()
        tags.set("track", PartTag(SkinSlot.SwitchTrack, null, Rect(0f, 0f, 40f, 20f)))
        tags.set("thumb", PartTag(SkinSlot.SwitchThumb, SkinState.Checked, Rect(20f, 2f, 38f, 18f)))
        assertEquals(SkinSlot.SwitchThumb, tags.at(Offset(30f, 10f))?.slot)
        assertEquals(SkinSlot.SwitchTrack, tags.at(Offset(5f, 10f))?.slot)
        assertNull(tags.at(Offset(100f, 100f)))
    }

    @Test
    fun removedTagIsGone() {
        val tags = PartTags()
        tags.set("a", PartTag(SkinSlot.Button, null, Rect(0f, 0f, 10f, 10f)))
        tags.remove("a")
        assertNull(tags.at(Offset(5f, 5f)))
    }

    @Test
    fun resettingAnOwnerReplacesItsTag() {
        val tags = PartTags()
        tags.set("a", PartTag(SkinSlot.Button, null, Rect(0f, 0f, 10f, 10f)))
        tags.set("a", PartTag(SkinSlot.Button, null, Rect(50f, 50f, 60f, 60f)))
        assertNull(tags.at(Offset(5f, 5f)))
        assertEquals(SkinSlot.Button, tags.at(Offset(55f, 55f))?.slot)
    }
}
