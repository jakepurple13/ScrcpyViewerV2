package com.programmersbox.scrcpyviewer.ui.mirror.network

import com.programmersbox.scrcpyviewer.capture.ConditionPreset
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.capture.Kind
import com.programmersbox.scrcpyviewer.capture.NetworkCondition
import com.programmersbox.scrcpyviewer.capture.Timing
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.settings.helpScene
import com.programmersbox.scrcpyviewer.ui.settings.node
import com.programmersbox.scrcpyviewer.ui.settings.nodeContaining
import androidx.compose.runtime.CompositionLocalProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The time a network condition added: "+544" in the row, a phase and a headline in Timing; and the Retried label. */
class AddedTimeTest {
    private fun ex(id: Long, path: String, start: Long, total: Long?, added: Long? = null, status: Int? = 200, error: String? = null) = Exchange(
        id = id, uid = NOTES_UID, method = "GET", url = "https://api.example.com$path", host = "api.example.com", status = status,
        kind = Kind.Http, requestHeaders = emptyList(), responseHeaders = emptyList(), requestBody = null, responseBody = null,
        wsMessages = emptyList(), startedAt = start, timing = Timing(20, 30, 400, total, added), bytesUp = 10, bytesDown = 20,
        error = error,
    )

    @Test
    fun rowsShowTheAddedTime() = onEdt {
        val r = NetRig().watching(listOf(ex(1, "/shaped", 1_000, 664, added = 544), ex(2, "/plain", 2_000, 120)))
        try {
            val d = netScene(r, 1000)
            repeat(3) { r.advance(); d.frames(10) }
            assertNotNull(d.node("+544"), "the shaped row")
            assertNotNull(d.node("664 ms"))
            assertNotNull(d.node("120 ms"))
            assertNull(d.nodeContaining("+0"))
            d.scene.close()
        } finally {
            r.close()
        }
    }

    @Test
    fun timingShowsTheAddedPhase() = onEdt {
        val d = helpScene(700, 700) {
            CompositionLocalProvider(LocalReduceMotion provides true) {
                NetworkDetail(
                    ex(1, "/shaped", 1_000, 664, added = 544), DetailTab.Timing, {}, bodyDropped = false, motion = false,
                    onBack = null, onClose = {}, actions = DetailActions({ _, _ -> }, {}), conditionName = "Slow 3G",
                )
            }
        }
        d.frames(10)
        assertNotNull(d.node("Server 120 ms · Slow 3G +544 ms"))
        assertNotNull(d.node("Added by Slow 3G"))
        d.scene.close()
    }

    @Test
    fun retriedMarksARepeatAfterAFailure() {
        val failed = ex(1, "/a", 1_000, 300, status = 500)
        val retry = ex(2, "/a", 2_500, 200)
        val late = ex(3, "/a", 9_000, 200)
        val other = ex(4, "/b", 2_600, 200)
        val dropped = ex(5, "/c", 1_000, 100, status = null, error = "Connection reset")
        val again = ex(6, "/c", 1_500, 100)
        assertEquals(setOf(2L, 6L), retriedIds(listOf(failed, retry, late, other, dropped, again)))
        assertEquals(emptySet(), retriedIds(listOf(ex(1, "/a", 1_000, 300), ex(2, "/a", 1_400, 200))))
    }

    @Test
    fun lossConditionsMarkRetries() {
        assertEquals(true, NetworkCondition.of(ConditionPreset.LossyWifi).marksRetries())
        assertEquals(false, NetworkCondition.of(ConditionPreset.Slow3G).marksRetries())
    }
}
