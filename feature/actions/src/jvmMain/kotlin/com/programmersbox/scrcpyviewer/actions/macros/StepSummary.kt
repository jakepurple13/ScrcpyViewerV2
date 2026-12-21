package com.programmersbox.scrcpyviewer.actions.macros

import kotlin.math.abs
import kotlin.math.roundToInt

private val KEY_NAMES = mapOf(4 to "Back", 3 to "Home", 187 to "Recents", 66 to "Enter", 67 to "Delete")

/** One line naming what [step] does: "Tap “Add to cart”", "Swipe up", "Type (text left out)". */
fun stepSummary(step: MacroStep): String = when (step) {
    is Tap -> "Tap ${where(step.target, step.at)}"
    is LongPress -> "Long press ${where(step.target, step.at)}"
    is Swipe -> {
        val dx = step.to.x - step.from.x
        val dy = step.to.y - step.from.y
        "Swipe " + if (abs(dx) > abs(dy)) (if (dx > 0) "right" else "left") else (if (dy > 0) "down" else "up")
    }
    is Key -> "Key ${KEY_NAMES[step.keycode] ?: step.keycode}"
    is Type -> step.text?.let { "Type “$it”" } ?: "Type (text left out)"
    is WaitForText -> "Wait until “${step.text}” shows"
    is WaitFor -> "Wait ${(step.ms + 999) / 1000} s"
}

private fun where(target: StepTarget?, at: Point): String =
    if (target.positionOnly) "at ${(at.x * 100).roundToInt()}%, ${(at.y * 100).roundToInt()}%" else "“${target!!.label()}”"
