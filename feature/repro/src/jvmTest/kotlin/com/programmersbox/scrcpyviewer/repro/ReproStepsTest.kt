package com.programmersbox.scrcpyviewer.repro

import com.programmersbox.scrcpyviewer.actions.ActionCodec
import com.programmersbox.scrcpyviewer.actions.StepsAction
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.InputSender
import com.programmersbox.scrcpyviewer.scrcpy.Position
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class ReproStepsTest {
    private fun touch(action: Int, at: Long) = KeptMessage(
        ControlMessage.InjectTouch(action, -1, Position(540, 1170, 1080, 2340), if (action == 1) 0f else 1f, 0, 0), at,
    )

    @Test
    fun positionsAndTimes() {
        val json = reproStepsJson(listOf(touch(0, 100), touch(1, 150), KeptMessage(ControlMessage.BackOrScreenOn(0), 900, InputSender.Agent("Claude"))), "Repro", hideTypedText = true)!!
        val root = Json.parseToJsonElement(json).jsonObject
        val macro = ActionCodec.decode(root.getValue("macro").jsonPrimitive.content).single() as StepsAction
        assertEquals(2, macro.steps.size)
        assertEquals(listOf(100L, 900L), root.getValue("times").jsonArray.map { it.jsonPrimitive.long })
        assertEquals(listOf("you", "Claude"), root.getValue("by").jsonArray.map { it.jsonPrimitive.content })
    }

    @Test
    fun typedTextHidden() {
        val json = reproStepsJson(listOf(KeptMessage(ControlMessage.InjectText("hunter2"), 10)), "Repro", hideTypedText = true)!!
        assertFalse("hunter2" in json)
    }

    @Test
    fun noSteps() = assertNull(reproStepsJson(emptyList(), "Repro", hideTypedText = true))
}
