package com.programmersbox.scrcpyviewer.ui.common

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically

/**
 * The app's emphasized curves: things arriving decelerate, things leaving accelerate. The control points (x1, y1, x2,
 * y2) are also handed to AppKit when it animates a window frame natively.
 */
val EMPHASIZED_DECELERATE_CURVE = floatArrayOf(0.05f, 0.7f, 0.1f, 1f)
val EMPHASIZED_ACCELERATE_CURVE = floatArrayOf(0.3f, 0f, 0.8f, 0.15f)
val EmphasizedDecelerate = EMPHASIZED_DECELERATE_CURVE.let { CubicBezierEasing(it[0], it[1], it[2], it[3]) }
val EmphasizedAccelerate = EMPHASIZED_ACCELERATE_CURVE.let { CubicBezierEasing(it[0], it[1], it[2], it[3]) }

/** Duration of something growing in (emphasized-decelerate) and of something shrinking away (emphasized-accelerate). */
const val OPEN_MILLIS = 260
const val CLOSE_MILLIS = 200

/** Content that opens its space downward while fading in. */
fun expandFadeIn(): EnterTransition =
    expandVertically(layoutSpring()) + fadeIn(tween(OPEN_MILLIS, easing = EmphasizedDecelerate))

/** Content that fades out while its space closes upward. */
fun shrinkFadeOut(): ExitTransition =
    shrinkVertically(layoutSpring()) + fadeOut(tween(CLOSE_MILLIS, easing = EmphasizedAccelerate))
