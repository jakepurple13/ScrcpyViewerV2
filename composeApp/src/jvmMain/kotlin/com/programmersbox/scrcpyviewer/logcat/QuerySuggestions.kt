package com.programmersbox.scrcpyviewer.logcat

/** One autocomplete row; accepting it replaces `[replaceStart, replaceEnd)` of the text with [insert]. */
data class Suggestion(
    val label: String,
    val description: String,
    val replaceStart: Int,
    val replaceEnd: Int,
    val insert: String,
)

/**
 * What the filter can complete from: tag line counts, known packages and processes, the picked app. [buffers] is
 * non-null only in a saved bug report; it adds the `buffer:` key and these values. [inReport] (true with [buffers])
 * words `package:mine` for a report, where the app is picked from a menu, not the Apps tab.
 */
data class SuggestionContext(
    val tags: Map<String, Int>,
    val packages: Set<String>,
    val processes: Set<String>,
    val mine: String?,
    val buffers: Set<String>? = null,
) {
    /** True in a saved report (follows [buffers], also through `copy`). */
    val inReport: Boolean get() = buffers != null
}

private val valueToken = Regex("""^(-?)([a-z]+)([~=]?):(.*)$""")

/** The rest of a key after the caret, up to its `:` (`g~:` of `ta|g~:x`). */
private val keyRest = Regex("""^[a-z]*([~=]?):""")
private const val MAX_SUGGESTIONS = 7

/** A saved report's keys in suggestion order: the live keys with `buffer:` after `level:`. */
private val reportKeys: Map<String, String> = buildMap {
    for ((k, d) in LogcatQuery.KEYS) {
        put(k, d)
        if (k == "level") put(LogcatQuery.BUFFER_KEY, LogcatQuery.BUFFER_DESCRIPTION)
    }
}

/**
 * Up to 7 suggestions for the token at [caret], matched on its part before the caret. Without a `:` it lists
 * matching keys (inserting `key:`, keeping a leading `-`); after `key:` it lists matching values (inserting the
 * value plus a space, quoted when it has whitespace). Matching is a case-insensitive prefix; a value already fully
 * typed is skipped.
 *
 * With the caret inside the token, accepting replaces the rest of it too: a key up to its `:` (`ta|g:x` gives
 * `tag:x`, keeping the value and a `~` or `=`), a value up to the next whitespace, which the value's own space
 * then takes the place of. With the caret before a token's key (`|is:crash`) there is nothing to complete.
 */
fun suggest(text: String, caret: Int, ctx: SuggestionContext): List<Suggestion> {
    var start = caret
    while (start > 0 && !text[start - 1].isWhitespace()) start--
    var tokenEnd = caret
    while (tokenEnd < text.length && !text[tokenEnd].isWhitespace()) tokenEnd++
    val tok = text.substring(start, caret)
    val m = valueToken.matchEntire(tok)
    if (m == null) {
        if (':' in tok) return emptyList()
        val neg = if (tok.startsWith("-")) "-" else ""
        val word = tok.removePrefix("-")
        val after = text.substring(caret, tokenEnd)
        // Before a `key:value` token's key nothing is typed yet, so nothing says the user wants a different key.
        if (word.isEmpty() && ':' in after) return emptyList()
        val rest = keyRest.find(after)
        val end = rest?.let { caret + it.value.length } ?: tokenEnd
        val op = rest?.groupValues?.get(1).orEmpty()
        // In a report `buffer:` goes right after `level:`, inside the 7 an empty token lists.
        val keys = if (ctx.buffers == null) LogcatQuery.KEYS else reportKeys
        return keys.filter { it.key.startsWith(word, ignoreCase = true) }.map { (k, d) ->
            Suggestion(neg + k + ":", d, start, end, neg + k + op + ":")
        }.take(MAX_SUGGESTIONS)
    }
    val key = m.groupValues[2]
    val typed = m.groupValues[4]
    val pre = tok.dropLast(typed.length)
    val vals: List<Pair<String, String>> = when (key) {
        "level" -> LogLevel.entries.map { it.word to "" }
        "package" -> listOf("mine" to mineDescription(ctx)) +
            ctx.packages.map { it to "" }
        "process" -> ctx.processes.map { it to "" }
        "is" -> listOf("crash" to "app crashes", "stacktrace" to "lines with a stack trace")
        "age" -> listOf("30s", "5m", "1h", "1d").map { it to "" }
        LogcatQuery.BUFFER_KEY -> ctx.buffers?.map { it to "" } ?: return emptyList()
        "tag" -> ctx.tags.entries.sortedByDescending { it.value }.map { it.key to "${it.value} lines" }
        else -> return emptyList()
    }
    val needle = typed.removePrefix("\"")
    // The inserted value ends in a space: it stands in for one already after the token.
    val end = if (tokenEnd < text.length) tokenEnd + 1 else tokenEnd
    return vals.filter { (v, _) -> v.startsWith(needle, ignoreCase = true) && v != typed }
        .take(MAX_SUGGESTIONS)
        .map { (v, d) ->
            val shown = if (v.any { it.isWhitespace() }) "\"$v\"" else v
            Suggestion(pre + v, d, start, end, "$pre$shown ")
        }
}

/** What `package:mine` stands for: the app picked in Apps (live tab) or in the "mine =" menu (a report). */
private fun mineDescription(ctx: SuggestionContext): String = if (ctx.inReport) {
    ctx.mine?.let { "picked: $it" } ?: "Pick an app"
} else {
    ctx.mine?.let { "picked in Apps: $it" } ?: "Pick an app in Apps"
}

/** The text with the suggestion applied, and the caret placed right after the inserted text. */
fun Suggestion.applyTo(text: String): Pair<String, Int> =
    text.substring(0, replaceStart) + insert + text.substring(replaceEnd) to replaceStart + insert.length
