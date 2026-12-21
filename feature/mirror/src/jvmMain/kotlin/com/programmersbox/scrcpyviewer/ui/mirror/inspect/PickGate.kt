package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import androidx.compose.ui.geometry.Offset

/** What a mirror pointer event is, as far as picking cares. */
sealed interface PickInput {
    data class Press(val primary: Boolean) : PickInput
    /** [pressed]: some button is down. A move with none drops a press whose release went elsewhere. */
    data class Move(val pressed: Boolean) : PickInput
    data object Release : PickInput

    /** The wheel, or anything else: always the phone's. */
    data object Other : PickInput
}

/** What to do with an event while Layout picks. */
sealed interface PickDecision<out E> {
    /** A click: pick what is at [at]. */
    data class Pick(val at: Offset) : PickDecision<Nothing>

    /** Send these to the phone, in order. */
    data class Forward<E>(val events: List<E>) : PickDecision<E>

    /** Keep it back: a press that may still be a click. */
    data object Hold : PickDecision<Nothing>

    /** The pointer moved with nothing pressed. */
    data class Hover(val at: Offset) : PickDecision<Nothing>
}

/**
 * While Layout picks, a primary click picks instead of tapping. A press that moves past [slopPx] turns into a drag the
 * phone gets from its press point (the held press first); the wheel, other buttons and keys always go to the phone.
 * [E] is the event the window forwards (a Compose `PointerEvent`).
 */
class PickGate<E>(private val slopPx: Float = 8f) {
    private var held: Pair<Offset, E>? = null
    private var dragging = false
    private var otherDown = false

    /** Forgets any press: called whenever events stop coming here (picking off, the view detached). */
    fun reset() {
        held = null
        dragging = false
        otherDown = false
    }

    fun onEvent(input: PickInput, at: Offset, event: E): PickDecision<E> = when (input) {
        is PickInput.Press -> if (input.primary && held == null && !dragging) {
            held = at to event
            PickDecision.Hold
        } else {
            otherDown = true
            PickDecision.Forward(listOf(event))
        }
        is PickInput.Move -> {
            if (!input.pressed) reset()
            val h = held
            when {
                dragging || otherDown -> PickDecision.Forward(listOf(event))
                h != null && (at - h.first).getDistance() > slopPx -> {
                    dragging = true
                    held = null
                    PickDecision.Forward(listOf(h.second, event))
                }
                h != null -> PickDecision.Hold
                else -> PickDecision.Hover(at)
            }
        }
        PickInput.Release -> when {
            dragging || otherDown -> {
                dragging = false
                otherDown = false
                PickDecision.Forward(listOf(event))
            }
            held != null -> {
                held = null
                PickDecision.Pick(at)
            }
            else -> PickDecision.Forward(listOf(event))
        }
        PickInput.Other -> PickDecision.Forward(listOf(event))
    }
}
