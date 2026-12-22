package com.programmersbox.scrcpyviewer.actions.macros

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The element a tap was recorded on, as the layout read named it. Every field is optional. */
@Serializable
data class StepTarget(
    val resourceId: String? = null,
    val desc: String? = null,
    val text: String? = null,
    val cls: String? = null,
)

/** A point as fractions (0..1) of the screen, so a step plays on any screen size. */
@Serializable
data class Point(val x: Float, val y: Float)

/** One step of a macro. [delayMs] is the pause before it, as recorded; "Keep my timing" plays it back. */
@Serializable
sealed interface MacroStep {
    val delayMs: Long
}

@Serializable
@SerialName("tap")
data class Tap(val at: Point, val target: StepTarget? = null, override val delayMs: Long = 0) : MacroStep

@Serializable
@SerialName("long_press")
data class LongPress(val at: Point, val target: StepTarget? = null, val durationMs: Long = 600, override val delayMs: Long = 0) : MacroStep

/** Always by position: a drag has no element. */
@Serializable
@SerialName("swipe")
data class Swipe(val from: Point, val to: Point, val durationMs: Long = 300, override val delayMs: Long = 0) : MacroStep

@Serializable
@SerialName("key")
data class Key(val keycode: Int, override val delayMs: Long = 0) : MacroStep

/** [text] is null when it was left out of an exported file; it's asked for when the macro plays. */
@Serializable
@SerialName("type")
data class Type(val text: String?, override val delayMs: Long = 0) : MacroStep

/** Waits until [text] shows on screen, for up to [timeout]. */
@Serializable
@SerialName("wait_text")
data class WaitForText(val text: String, val timeoutMs: Long = 10_000, override val delayMs: Long = 0) : MacroStep

@Serializable
@SerialName("wait")
data class WaitFor(val ms: Long, override val delayMs: Long = 0) : MacroStep

/** How a macro paces its steps. */
@Serializable
enum class PlayTiming {
    /** Waits for the screen to stop changing before each step. */
    @SerialName("screen") WaitForScreen,

    /** The pauses as recorded. */
    @SerialName("mine") KeepMyTiming,
}

const val MAX_WAIT_MS = 30_000L

/** The longest pause before a step, and the longest press or swipe, a macro keeps. */
const val MAX_DELAY_MS = 60_000L
const val MAX_PRESS_MS = 10_000L

/** The shortest time a wait-until-text waits. */
const val MIN_TEXT_WAIT_MS = 1_000L

private fun Point.clamped() = Point(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))

/** This step with its times and positions in range: what a file read from elsewhere can hold. */
fun MacroStep.clamped(): MacroStep {
    val d = delayMs.coerceIn(0, MAX_DELAY_MS)
    return when (this) {
        is Tap -> copy(at = at.clamped(), delayMs = d)
        is LongPress -> copy(at = at.clamped(), durationMs = durationMs.coerceIn(0, MAX_PRESS_MS), delayMs = d)
        is Swipe -> copy(from = from.clamped(), to = to.clamped(), durationMs = durationMs.coerceIn(0, MAX_PRESS_MS), delayMs = d)
        is Key -> copy(delayMs = d)
        is Type -> copy(delayMs = d)
        is WaitForText -> copy(timeoutMs = timeoutMs.coerceIn(MIN_TEXT_WAIT_MS, MAX_WAIT_MS), delayMs = d)
        is WaitFor -> copy(ms = ms.coerceIn(0, MAX_WAIT_MS), delayMs = d)
    }
}

/** [WaitForText.timeoutMs], kept to 1 ms..30 s. */
val WaitForText.timeout: Long get() = timeoutMs.coerceIn(1, MAX_WAIT_MS)

/** A step with nothing to find it by plays at its recorded position. */
val StepTarget?.positionOnly: Boolean
    get() = this == null || (resourceId.isNullOrEmpty() && desc.isNullOrEmpty() && text.isNullOrEmpty())

/** How a step names its element to the user: its text, else its description, id, or class. */
fun StepTarget.label(): String = text?.takeIf { it.isNotEmpty() }
    ?: desc?.takeIf { it.isNotEmpty() }
    ?: resourceId?.takeIf { it.isNotEmpty() }?.substringAfter(":id/")
    ?: cls?.substringAfterLast('.')
    ?: "the element"
