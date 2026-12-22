package com.programmersbox.scrcpyviewer.repro

import com.programmersbox.scrcpyviewer.actions.ActionCodec
import com.programmersbox.scrcpyviewer.actions.StepsAction
import com.programmersbox.scrcpyviewer.macros.StepRecorder
import com.programmersbox.scrcpyviewer.scrcpy.label
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * `steps.json`: `{ "macro": <the macro file>, "times": [ms per step], "by": [who sent each step] }`. Steps are kept
 * by position only (a repro never reads the layout per tap). Null when there are no steps.
 */
fun reproStepsJson(steps: List<KeptMessage>, name: String, hideTypedText: Boolean): String? {
    if (steps.isEmpty()) return null
    val recorder = StepRecorder()
    steps.forEach { recorder.onSent(it.message, it.atMs, 0, null, it.by) }
    val macro = recorder.finish(steps.last().atMs)
    if (macro.isEmpty()) return null
    val info = recorder.info
    val action = StepsAction(id = "repro-${steps.first().atMs}", name = name, steps = macro)
    return buildJsonObject {
        put("macro", ActionCodec.encode(listOf(action), leaveTypedTextOut = hideTypedText))
        putJsonArray("times") { info.forEach { add(JsonPrimitive(it.atMs)) } }
        putJsonArray("by") { info.forEach { add(JsonPrimitive(it.by.label())) } }
    }.toString()
}
