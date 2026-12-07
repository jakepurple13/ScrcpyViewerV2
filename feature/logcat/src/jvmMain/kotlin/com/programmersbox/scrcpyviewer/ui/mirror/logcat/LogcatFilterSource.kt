package com.programmersbox.scrcpyviewer.ui.mirror.logcat

import com.programmersbox.scrcpyviewer.logcat.LogcatQuery
import com.programmersbox.scrcpyviewer.logcat.SuggestionContext

/**
 * What [LogcatFilterField] edits: the live tab's [LogcatController], or a saved bug report's Logcat section. [query]
 * is the field's only state; [parsed] is it parsed; [suggestionContext] is what autocomplete completes from, read as
 * the user types.
 */
interface LogcatFilterSource {
    var query: String
    val parsed: LogcatQuery
    val suggestionContext: SuggestionContext

    /** Parses text the source doesn't hold yet, with the source's keys (for the field's syntax colors). */
    fun parse(text: String): LogcatQuery = LogcatQuery.parse(text)
}
