package com.programmersbox.scrcpyviewer.actions.macros

/** The mirror session a macro played through went away. */
class InputClosedException : Exception("the mirror window closed")

/** The phone said no to the input, for example `input` without permission to inject events. [message] is its words. */
class InputRefusedException(message: String) : Exception(message)

/** How a macro's steps reach the phone. Points are fractions of the current screen. */
interface StepInput {
    /** True when steps go through the mirror session; false over `adb shell input`. */
    val viaSession: Boolean

    /** Whether [text] can be typed this way (adb types only ASCII). */
    fun canType(text: String): Boolean

    suspend fun tap(at: Point)
    suspend fun longPress(at: Point, ms: Long)
    suspend fun swipe(from: Point, to: Point, ms: Long)
    suspend fun key(keycode: Int)
    suspend fun type(text: String)

    /** Returns when the screen has stopped changing for [SETTLE_QUIET_MS], or after [SETTLE_MAX_MS]. */
    suspend fun settle()
}

const val SETTLE_QUIET_MS = 300L
const val SETTLE_MAX_MS = 5_000L
