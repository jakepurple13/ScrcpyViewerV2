package com.programmersbox.scrcpyviewer.macros

import com.programmersbox.scrcpyviewer.actions.macros.PlayResult
import com.programmersbox.scrcpyviewer.actions.macros.StepTarget
import com.programmersbox.scrcpyviewer.actions.macros.positionOnly

/**
 * What a step found when it was recorded, for Review: `“Add to cart” · #add_btn` (the id after its package), or the
 * words or id alone. Null for a position-only step.
 */
fun matchLine(target: StepTarget?): String? {
    if (target.positionOnly) return null
    val words = (target?.text ?: target?.desc)?.let { "“$it”" }
    val id = target?.resourceId?.substringAfterLast('/')?.let { "#$it" }
    return listOfNotNull(words, id).joinToString(" · ").ifEmpty { null }
}

/** A failed play, as the tab says it: the player's reason already starts "Step N: "; others get it here. */
fun failureLine(r: PlayResult.Failed): String = if (r.reason.startsWith("Step ")) r.reason else "Step ${r.step}: ${r.reason}"
