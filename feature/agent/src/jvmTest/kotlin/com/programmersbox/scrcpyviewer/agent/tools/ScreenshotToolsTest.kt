package com.programmersbox.scrcpyviewer.agent.tools

import androidx.compose.ui.graphics.asComposeImageBitmap
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.AgentSettings
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.error
import com.programmersbox.scrcpyviewer.agent.withSwitch
import com.programmersbox.scrcpyviewer.ui.ensureComposeGraphics
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.nio.file.Path
import java.util.Base64
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScreenshotToolsTest {
    private var harness: AgentHarness? = null

    @AfterTest
    fun tearDown() {
        harness?.close()
    }

    private val device = Device("serial", DeviceState.Device, "device", "Pixel", "p", 1, false)

    private fun harness(adb: FakeAgentAdb, mirror: FakeAgentMirror = FakeAgentMirror(), settings: AgentSettings? = null) = AgentHarness(
        PhoneDeps(adb, { listOf(device) }, null, { Path.of("") }, { Path.of("") }, { emptyList() }, LogcatBuffers { null }, mirror = mirror),
        settings,
    ).also { harness = it }

    /** A [w]x[h] bitmap: flat colour, or noise that PNG can't squeeze. */
    private fun bitmap(w: Int, h: Int, noise: Boolean = false): Bitmap {
        val bmp = Bitmap()
        val info = ImageInfo.makeN32Premul(w, h)
        val pixels = ByteArray(w * h * 4)
        if (noise) Random(1).nextBytes(pixels) else pixels.fill(0x7f)
        for (i in 3 until pixels.size step 4) pixels[i] = -1
        bmp.installPixels(info, pixels, w * 4)
        return bmp
    }

    private fun png(w: Int, h: Int): ByteArray =
        Image.makeFromBitmap(bitmap(w, h)).encodeToData(EncodedImageFormat.PNG)!!.bytes

    private fun CallToolResult.shot(): CallToolResult = apply { assertTrue(isError != true, "expected an image: $content") }

    private fun CallToolResult.image(): ImageContent = content.filterIsInstance<ImageContent>().single()

    private fun CallToolResult.caption(): String = content.filterIsInstance<TextContent>().single().text

    private fun ImageContent.decoded(): Image = Image.makeFromEncoded(Base64.getDecoder().decode(data))

    @Test
    fun usesTheMirrorFrameWhenOpen(): Unit = runBlocking {
        ensureComposeGraphics()
        val adb = FakeAgentAdb()
        val mirror = FakeAgentMirror(open = mutableSetOf("serial"), frame = bitmap(200, 100).asComposeImageBitmap())
        val h = harness(adb, mirror)
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("screenshot", "serial" to "serial").shot()
        assertEquals("image/png", r.image().mimeType)
        assertEquals("200×100 from the mirror window", r.caption())
        assertTrue(adb.commands.isEmpty(), "no adb call: ${adb.commands}")
        assertEquals("serial · 200×100", h.activity.events.value.single().summary)
    }

    @Test
    fun fallsBackToScreencap(): Unit = runBlocking {
        val adb = FakeAgentAdb().also { it.binary["screencap -p"] = png(120, 60) }
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("screenshot", "serial" to "serial").shot()
        assertEquals(listOf("screencap -p"), adb.commands)
        assertEquals("120×60 from screencap", r.caption())
        assertEquals(120, r.image().decoded().width)
    }

    @Test
    fun scalesToMaxSizeKeepingAspect(): Unit = runBlocking {
        val adb = FakeAgentAdb().also { it.binary["screencap -p"] = png(800, 400) }
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val small = client.call("screenshot", "serial" to "serial", "max_size" to 200).shot().image().decoded()
        assertEquals(200 to 100, small.width to small.height)
        val whole = client.call("screenshot", "serial" to "serial", "max_size" to 4000).shot().image().decoded()
        assertEquals(800 to 400, whole.width to whole.height)
    }

    @Test
    fun largeShotsBecomeJpeg() {
        val noisy = Image.makeFromBitmap(bitmap(600, 600, noise = true))
        assertTrue(noisy.encodeToData(EncodedImageFormat.PNG)!!.bytes.size > 1_000_000)
        val (bytes, mime) = encodeForAgent(noisy, 1280)
        assertEquals("image/jpeg", mime)
        assertTrue(bytes.size < 1_000_000)
        val (_, flatMime) = encodeForAgent(Image.makeFromBitmap(bitmap(600, 600)), 1280)
        assertEquals("image/png", flatMime)
    }

    @Test
    fun screencapFailureIsExplained(): Unit = runBlocking {
        val msg = "The phone didn't return a screenshot (it may be locked or showing a secure screen)."
        for (bytes in listOf(ByteArray(0), "not a picture".toByteArray())) {
            val adb = FakeAgentAdb().also { it.binary["screencap -p"] = bytes }
            val h = harness(adb)
            val client = h.connect(h.start(), "claude-code")
            assertEquals(msg, client.call("screenshot", "serial" to "serial").error())
            h.close()
        }
    }

    @Test
    fun switchOffRefuses(): Unit = runBlocking {
        val base = AgentSettings(enabled = true, key = "k")
        val h = harness(FakeAgentAdb(), settings = base.withSwitch(AgentSwitch.Screenshots, false))
        val client = h.connect(h.start(), "claude-code")
        val msg = "\"Screenshots\" is off in Scrcpy Vwr Settings › AI › Phone. Ask the user to turn it on."
        assertEquals(msg, client.call("screenshot", "serial" to "serial").error())
    }
}
