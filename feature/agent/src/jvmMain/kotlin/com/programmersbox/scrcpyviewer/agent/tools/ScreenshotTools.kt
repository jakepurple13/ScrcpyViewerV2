package com.programmersbox.scrcpyviewer.agent.tools

import androidx.compose.ui.graphics.asSkiaBitmap
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.int
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp
import org.jetbrains.skia.Image

private const val DEFAULT_MAX_SIZE = 1280
private const val MIN_MAX_SIZE = 64
private const val MAX_MAX_SIZE = 4096
private const val NO_SHOT =
    "The phone didn't return a screenshot (it may be locked or showing a secure screen)."

/** `screenshot`: the phone's screen as a picture. Nothing is saved to disk. */
internal fun AgentToolsImpl.screenshotTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "screenshot",
        "Takes a picture of the phone's screen and returns it as an image. Uses the mirror window's frame when one is " +
            "open, else asks the phone. The longest side is scaled down to max_size pixels (default $DEFAULT_MAX_SIZE); " +
            "big pictures come back as JPEG. Nothing is saved.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "max_size" to int(
                "Longest side in pixels, $MIN_MAX_SIZE to $MAX_MAX_SIZE. Default $DEFAULT_MAX_SIZE.",
                min = MIN_MAX_SIZE, max = MAX_MAX_SIZE,
            ),
        ),
        readOnly = true, switch = AgentSwitch.Screenshots,
    ) {
        val serial = phoneSerial()
        val maxSize = (int("max_size") ?: DEFAULT_MAX_SIZE).coerceIn(MIN_MAX_SIZE, MAX_MAX_SIZE)
        val frame = phone.mirror.latestFrame(serial)
        val (image, source) = if (frame != null) {
            Image.makeFromBitmap(frame.asSkiaBitmap()) to "the mirror window"
        } else {
            val bytes = phone.adb.execOut(serial, "screencap -p")
            val decoded = if (bytes.isEmpty()) null else runCatching { Image.makeFromEncoded(bytes) }.getOrNull()
            (decoded ?: return@tool AgentToolsImpl.Reply.Error(NO_SHOT, "$serial · no screenshot")) to "screencap"
        }
        image.use {
            val (bytes, mime) = encodeForAgent(it, maxSize)
            val size = "${it.width}×${it.height}"
            AgentToolsImpl.Reply.Image(bytes, mime, "$serial · $size", "$size from $source")
        }
    }
}
