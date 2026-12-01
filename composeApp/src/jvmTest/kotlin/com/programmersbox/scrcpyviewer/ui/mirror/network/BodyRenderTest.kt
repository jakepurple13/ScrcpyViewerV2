package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.capture.BodyTap
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.settings.nodeContaining
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.GZIPOutputStream
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The detail's body views: big or encoded bodies are worked out off the UI thread, and a view never shows another
 * request's body, a grown body's old rendering for good, or old colors once the new rendering lands.
 */
class BodyRenderTest {
    private val renders = CopyOnWriteArrayList<Pair<Int, Thread>>()

    @BeforeTest
    fun hook() {
        BodyWork.observer = { size, thread -> renders += size to thread }
    }

    @AfterTest
    fun unhook() {
        BodyWork.observer = null
    }

    /** A JSON list of [items] objects, marked with [marker] at its start. */
    private fun json(marker: String, items: Int) =
        (1..items).joinToString(",", "{\"marker\":\"$marker\",\"items\":[", "]}") { """{"id":$it,"title":"Item number $it"}""" }

    private fun tapOf(bytes: ByteArray) = BodyTap().also { it.append(bytes, 0, bytes.size) }

    private fun response(id: Long, tap: BodyTap, gzip: Boolean = false): Exchange =
        exchange(id, NOTES_UID, url = "https://api.example.com/v1/body/$id").copy(
            responseBody = tap,
            responseHeaders = listOfNotNull("Content-Type" to "application/json", if (gzip) "Content-Encoding" to "gzip" else null),
        )

    private fun gzip(text: String): ByteArray = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray()

    /** The Network tab of [r], 1000 dp wide (the list and the detail side by side), in [theme]. */
    private fun scene(r: NetRig, theme: androidx.compose.runtime.State<ThemeMode>): SceneDriver {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(1000, 700)
        }
        return SceneDriver(
            ImageComposeScene(1000, 700, Density(1f)) {
                ScrcpyViewerTheme(theme.value) {
                    CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                        Surface {
                            Box(Modifier.width(1000.dp).fillMaxHeight()) { NetworkSheetTab(r.controller, 1000.dp, motion = false) }
                        }
                    }
                }
            },
        )
    }

    /** Frames (letting the off-thread work finish between them) until [done], or fails with [what]. */
    private fun SceneDriver.until(r: NetRig, what: String, done: () -> Boolean) {
        repeat(200) {
            r.advance()
            frames(2)
            if (done()) return
            Thread.sleep(5)
        }
        fail("never: $what")
    }

    private fun SceneDriver.shows(text: String) = nodeContaining(text) != null

    @Test
    fun `a big body is worked out off the UI thread, and so is a small gzip body that decodes big`() = onEdt {
        val ui = Thread.currentThread()
        val r = NetRig().watching(emptyList())
        try {
            val big = json("big", 1_500)
            val packed = gzip(json("packed", 3_000))
            assertTrue(packed.size < SYNC_BODY_BYTES, "the gzip body is small on the wire (${packed.size} bytes)")
            r.capture.onExchange(response(101, tapOf(big.toByteArray())))
            r.capture.onExchange(response(102, tapOf(packed), gzip = true))
            r.advance()
            r.controller.sheet.selected = 101
            r.controller.sheet.detailTab = DetailTab.Response
            val d = scene(r, mutableStateOf(ThemeMode.Light))
            d.until(r, "the big body shows") { d.shows("\"big\"") }
            r.controller.sheet.selected = 102
            d.until(r, "the gzip body shows") { d.shows("\"packed\"") }
            val onUi = renders.filter { it.second === ui && it.first > SYNC_BODY_BYTES }
            assertTrue(onUi.isEmpty(), "bodies over $SYNC_BODY_BYTES worked out on the UI thread: ${onUi.map { it.first }}")
            assertTrue(renders.count { it.first > SYNC_BODY_BYTES } >= 2, "both bodies went through renderBody: $renders")
            d.scene.close()
        } finally {
            r.close()
        }
    }

    @Test
    fun `selecting another big response shows its body, not the first one's`() = onEdt {
        val r = NetRig().watching(emptyList())
        try {
            r.capture.onExchange(response(201, tapOf(json("first", 1_500).toByteArray())))
            r.capture.onExchange(response(202, tapOf(json("second", 1_500).toByteArray())))
            r.advance()
            r.controller.sheet.selected = 201
            r.controller.sheet.detailTab = DetailTab.Response
            val d = scene(r, mutableStateOf(ThemeMode.Light))
            d.until(r, "the first body shows") { d.shows("\"first\"") }
            r.controller.sheet.selected = 202
            d.until(r, "the second body shows") { d.shows("\"second\"") }
            assertNull(d.nodeContaining("\"first\""), "the first request's body is gone")
            d.scene.close()
        } finally {
            r.close()
        }
    }

    @Test
    fun `a body that grows shows what arrived since`() = onEdt {
        val r = NetRig().watching(emptyList())
        try {
            val text = json("growing", 2_000)
            val bytes = text.toByteArray()
            val half = bytes.size / 2
            val tap = BodyTap().also { it.append(bytes, 0, half) }
            r.capture.onExchange(response(301, tap))
            r.advance()
            r.controller.sheet.selected = 301
            // Response shows the text as it is (half a JSON document isn't JSON): the last item's title appears once
            // the rest has arrived.
            r.controller.sheet.detailTab = DetailTab.Response
            val d = scene(r, mutableStateOf(ThemeMode.Light))
            d.until(r, "the first half shows") { d.shows("\"growing\"") }
            val before = renders.size
            tap.append(bytes, half, bytes.size - half)
            // The proxy sends the exchange again as more arrives (its byte count grows); the view shows the new snapshot.
            r.capture.onExchange(response(301, tap).copy(bytesDown = bytes.size.toLong()))
            d.until(r, "the grown body is worked out again") { renders.size > before }
            d.until(r, "the grown body shows as JSON") { d.shows("\"marker\": \"growing\"") }
            d.scene.close()
        } finally {
            r.close()
        }
    }

    @Test
    fun `a theme change works the body out again in the new colors`() = onEdt {
        val r = NetRig().watching(emptyList())
        try {
            r.capture.onExchange(response(401, tapOf(json("themed", 1_500).toByteArray())))
            r.advance()
            r.controller.sheet.selected = 401
            r.controller.sheet.detailTab = DetailTab.Response
            val theme = mutableStateOf(ThemeMode.Light)
            val d = scene(r, theme)
            d.until(r, "the body shows") { d.shows("\"themed\"") }
            val before = renders.size
            theme.value = ThemeMode.Dark
            d.until(r, "the body is worked out again for the dark palette") { renders.size > before }
            assertNotNull(d.nodeContaining("\"themed\""), "the body stays on screen meanwhile and after")
            d.scene.close()
        } finally {
            r.close()
        }
    }
}
