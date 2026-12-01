package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.settings.helpScene
import com.programmersbox.scrcpyviewer.ui.settings.nodes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class NetworkPoppedCardTest {
    @Test
    fun theCardFollowsAWindowDragInTheSameFrame() = onEdt {
        // Under a narrow mirror window the card is window-sized: its width must not lag a drag (repo rule).
        val rig = NetRig().watching()
        rig.controller.popOut()
        val width = mutableStateOf(200)
        val d = helpScene(600, 600) {
            CompositionLocalProvider(LocalReduceMotion provides false) {
                // The outer Box drops the Surface's minimum width.
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.width(width.value.dp).fillMaxHeight()) { NetworkPoppedCard(rig.controller, motion = true) }
                }
            }
        }
        try {
            d.frames(30)
            fun cardWidth(): Float {
                val card = d.nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == POPPED_CARD_TAG }
                return assertNotNull(card, "the card").boundsInRoot.width
            }
            assertEquals(168f, cardWidth()) // 200 less 16 dp each side
            width.value = 300
            d.frame()
            assertEquals(268f, cardWidth(), "a wider window widens the card at once, not over a spring")
        } finally {
            d.scene.close()
            rig.close()
        }
    }
}
