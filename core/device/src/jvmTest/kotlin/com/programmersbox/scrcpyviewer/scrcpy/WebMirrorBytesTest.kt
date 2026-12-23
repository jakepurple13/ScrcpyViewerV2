package com.programmersbox.scrcpyviewer.scrcpy

import kotlinx.serialization.json.Json
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The website's browser version (site/try) writes scrcpy's messages in JavaScript. Both sides are held to the same
 * bytes: this test checks the app against control-bytes.json, and site/try/test/control.test.mjs checks the page.
 */
class WebMirrorBytesTest {
    private val middle = Position(540, 1200, 1080, 2400)

    private fun touch(action: Int, pressure: Float, actionButton: Int, buttons: Int) =
        ControlMessage.InjectTouch(action, ControlMessage.POINTER_ID_MOUSE, middle, pressure, actionButton, buttons)

    private val messages = mapOf(
        "keyDownShift" to ControlMessage.InjectKeycode(0, 66, 0, 0x41),
        "text" to ControlMessage.InjectText("Hi é"),
        "touchDown" to touch(0, 1f, 1, 1),
        "touchMove" to touch(2, 1f, 0, 1),
        "touchUp" to touch(1, 0f, 1, 0),
        "scroll" to ControlMessage.InjectScroll(middle, 0f, -1f, 0),
        "backDown" to ControlMessage.BackOrScreenOn(0),
        "paste" to ControlMessage.SetClipboard(0, true, "Hi é"),
        "rotate" to ControlMessage.RotateDevice,
    )

    @Test
    fun theAppSendsTheBytesTheWebPageIsTestedAgainst() {
        val expected = Json.decodeFromString<Map<String, String>>(File("../../site/try/test/control-bytes.json").readText())
        assertEquals(expected, messages.mapValues { it.value.serialize().toHexString() })
    }
}
