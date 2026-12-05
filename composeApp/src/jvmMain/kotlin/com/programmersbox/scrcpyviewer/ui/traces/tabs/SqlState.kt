package com.programmersbox.scrcpyviewer.ui.traces.tabs

import com.programmersbox.scrcpyviewer.bugreport.trace.QueryRows
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.math.BigDecimal
import java.util.Locale
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** The inline error for a statement that writes or isn't a query. */
const val ReadOnlyQueriesText = "Only read queries run here (SELECT, WITH, INCLUDE PERFETTO MODULE)."

/**
 * The inline error for a statement that would change the trace session every tab and window shares: a Perfetto
 * function, view, table or metric. (INCLUDE PERFETTO MODULE runs: it only loads the stdlib's tables.)
 */
const val SessionChangeText =
    "This would change the trace session the other tabs share, so it doesn't run here. Functions, tables and metrics can't be added from the SQL tab."

/** The inline error for a `;` followed by more SQL. */
const val OneStatementText = "Run one statement at a time. Remove the SQL after the first semicolon (;)."

/** The inline note after a cancelled query kept the processor busy and the trace was read again. */
const val StuckReloadedText = "The query didn't stop, so the trace was reloaded."

/** How long the processor has to answer a probe after a cancel before it counts as stuck. */
val StuckProbeTimeout = 5.seconds

/** The SQL tab's last run: [Running], the [Rows] with how long they took, or the processor's (or our) [Error]. */
sealed interface SqlResult {
    data object Running : SqlResult
    data class Rows(val rows: QueryRows, val ms: Long) : SqlResult
    data class Error(val message: String) : SqlResult
}

/** "1,234 rows · 85 ms". */
fun sqlCountText(rows: Int, ms: Long): String =
    String.format(Locale.ROOT, "%,d %s · %,d ms", rows, if (rows == 1) "row" else "rows", ms)

/**
 * The SQL tab's query [text] and its last [result], kept by the viewer while the trace is loaded (across tab switches).
 * Queries go to [query] and run in [scope].
 *
 * The trace processor session is shared by every tab and window on the trace, so only one read statement runs
 * ([checkReadOnlySql]); anything else is refused with an inline [SqlResult.Error] and never sent.
 *
 * The processor can't interrupt a statement, so a cancelled one keeps it busy until it ends, and every other tab and
 * window waits behind it. With [reloader], a cancel probes the processor (`SELECT 1`, [probeTimeout]); without an
 * answer, the trace is read again: [reloader] is asked at the cancel for the restart of the session that ran the query,
 * which runs when the probe times out, and [note] says so. It answers null when no session is ready then (the trace is
 * still loading): nothing is probed or restarted. A run while the probe waits goes after it, so it never
 * queues behind the cancelled statement on a session about to be restarted.
 */
class SqlState(
    private val query: suspend (String) -> QueryRows,
    private val scope: CoroutineScope,
    private val reloader: (() -> (() -> Unit)?)? = null,
    private val probeTimeout: Duration = StuckProbeTimeout,
) {
    private val _text = MutableStateFlow("")
    val text: StateFlow<String> = _text.asStateFlow()

    private val _result = MutableStateFlow<SqlResult?>(null)
    val result: StateFlow<SqlResult?> = _result.asStateFlow()

    private val _note = MutableStateFlow<String?>(null)

    /** [StuckReloadedText] after a cancelled query made the trace reload; cleared by the next run. */
    val note: StateFlow<String?> = _note.asStateFlow()

    private var job: Job? = null

    /** The probe after the last cancel, while it waits for the processor's answer. */
    private var probe: Job? = null

    /** What was shown before the running query, put back when it is cancelled. */
    private var before: SqlResult? = null

    fun setText(t: String) {
        _text.value = t
    }

    /**
     * Runs the text: refused statements show their error at once; an empty one (only blanks and comments) does
     * nothing. A query still running is cancelled first.
     */
    fun run() {
        val sql = when (val check = checkReadOnlySql(_text.value)) {
            SqlCheck.Empty -> return
            is SqlCheck.Refused -> {
                stop()
                _result.value = SqlResult.Error(check.message)
                return
            }
            is SqlCheck.Ok -> check.sql
        }
        // A run that replaces a running one keeps what was shown before that one.
        if (!stop()) before = _result.value
        _note.value = null
        _result.value = SqlResult.Running
        val probing = probe?.takeIf { it.isActive }
        job = scope.launch {
            // The probe decides whether the session restarts: wait for it, so the query goes to the session that stays.
            probing?.join()
            val start = TimeSource.Monotonic.markNow()
            val outcome = try {
                val rows = query(sql)
                SqlResult.Rows(rows, start.elapsedNow().inWholeMilliseconds)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                SqlResult.Error(e.message ?: e.toString())
            }
            // A cancelled run never publishes, even one whose answer came back after its cancel.
            if (isActive) _result.value = outcome
        }
    }

    /**
     * Stops waiting for the running query and puts back what was shown before it. The session can't interrupt a
     * statement: the processor finishes it, and its answer is dropped.
     */
    fun cancel() {
        if (!stop()) return
        _result.value = before
        val restart = reloader?.invoke() ?: return
        probe = scope.launch {
            val answered = withTimeoutOrNull(probeTimeout) {
                try {
                    query("SELECT 1")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // An error is an answer: the processor isn't stuck on the cancelled statement.
                }
                true
            }
            if (answered == null) {
                restart()
                _note.value = StuckReloadedText
            }
        }
    }

    /**
     * Stops the running query without probing: the view is going away (another trace, or none), so nothing waits on
     * it any more. A probe already running after an earlier cancel goes on, so a stuck trace is still read again.
     */
    fun release() {
        job?.cancel()
        job = null
    }

    /** Cancels the running query; true when one was running. */
    private fun stop(): Boolean {
        val running = job?.isActive == true
        job?.cancel()
        job = null
        return running && _result.value == SqlResult.Running
    }
}

/** [checkReadOnlySql]'s verdict: the [Ok.sql] to send, nothing to run, or [Refused] with the inline error. */
sealed interface SqlCheck {
    data class Ok(val sql: String) : SqlCheck
    data object Empty : SqlCheck
    data class Refused(val message: String) : SqlCheck
}

private val ReadStarts = setOf("SELECT", "WITH", "VALUES", "EXPLAIN")

/**
 * Perfetto's functions that add to the session (a function, a view function, a module, a metric's tables), refused
 * when called: a word followed by `(`.
 */
private val SessionFunctions = setOf("RUN_METRIC", "CREATE_FUNCTION", "CREATE_VIEW_FUNCTION", "IMPORT")

/** Words that change data, wherever they sit (a `WITH` can lead into them). REPLACE is a function too: see below. */
private val WriteWords = setOf("INSERT", "UPDATE", "DELETE")

/**
 * Whether [text] is one read statement: after comments and blanks it starts with SELECT, WITH, VALUES, EXPLAIN or
 * INCLUDE PERFETTO MODULE, has
 * no INSERT, UPDATE, DELETE or REPLACE INTO outside strings and comments, calls none of the [SessionFunctions], and has
 * nothing but blanks, comments and `;` after its first `;`. [SqlCheck.Ok] holds the statement without that `;` and
 * what follows, trimmed. CREATE or DROP PERFETTO … and the session functions are refused with
 * [SessionChangeText]; other statements with [ReadOnlyQueriesText].
 */
fun checkReadOnlySql(text: String): SqlCheck {
    val tokens = sqlTokens(text)
    val end = tokens.indexOfFirst { it.semicolon }
    val head = if (end < 0) tokens else tokens.subList(0, end)
    if (head.isEmpty()) return if (tokens.isEmpty()) SqlCheck.Empty else SqlCheck.Refused(ReadOnlyQueriesText)
    if (end >= 0 && tokens.subList(end, tokens.size).any { !it.semicolon }) return SqlCheck.Refused(OneStatementText)
    // Keywords are bare words: a quoted "delete" is a column. Function names may be quoted ("create_function"(…)).
    val words = head.map { if (it.quoted) "" else it.word }
    val first = words[0]
    val include = first == "INCLUDE" && words.getOrNull(1) == "PERFETTO" && words.getOrNull(2) == "MODULE"
    val perfetto = (first == "CREATE" || first == "DROP") && words.getOrNull(1) == "PERFETTO"
    val calls = head.indices.any { i ->
        head[i].word in SessionFunctions && head.getOrNull(i + 1)?.let { text[it.at] == '(' } == true
    }
    if (perfetto || calls) return SqlCheck.Refused(SessionChangeText)
    val writes = words.withIndex().any { (i, w) -> w in WriteWords || (w == "REPLACE" && words.getOrNull(i + 1) == "INTO") }
    if ((first !in ReadStarts && !include) || writes) return SqlCheck.Refused(ReadOnlyQueriesText)
    val sql = if (end < 0) text else text.substring(0, tokens[end].at)
    return SqlCheck.Ok(sql.trim())
}

/**
 * A token outside comments: a [word] (upper-cased; "" for anything else: a string, a number's dot, an operator), or a
 * [semicolon], starting at [at] in the text. A quoted name (`"…"`, `` `…` ``, `[…]`) has its unquoted content as its
 * word and is [quoted]: it can name a function, but it is never a keyword.
 */
private class SqlToken(val word: String, val semicolon: Boolean, val at: Int, val quoted: Boolean = false)

/** [text]'s tokens, skipping blanks and `--` and `/* */` comments; strings and quoted names are one token each. */
private fun sqlTokens(text: String): List<SqlToken> {
    val out = ArrayList<SqlToken>()
    var i = 0
    val n = text.length
    while (i < n) {
        val c = text[i]
        when {
            c.isWhitespace() -> i++
            c == '-' && text.startsWith("--", i) -> i = text.indexOf('\n', i).let { if (it < 0) n else it + 1 }
            c == '/' && text.startsWith("/*", i) -> i = text.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }
            c == '\'' || c == '"' || c == '`' || c == '[' -> {
                val close = if (c == '[') ']' else c
                var j = i + 1
                while (j < n) {
                    if (text[j] == close) {
                        // A doubled quote is one quote inside the string.
                        if (close != ']' && j + 1 < n && text[j + 1] == close) j += 2 else break
                    } else {
                        j++
                    }
                }
                // A string ('…') is no name; a quoted name's word is its content, a doubled quote standing for one.
                val name = if (c == '\'') "" else text.substring(i + 1, j.coerceAtMost(n)).let { if (close == ']') it else it.replace("$close$close", "$close") }
                out += SqlToken(name.uppercase(Locale.ROOT), false, i, quoted = c != '\'')
                i = (j + 1).coerceAtMost(n)
            }
            c == ';' -> {
                out += SqlToken("", true, i)
                i++
            }
            c.isLetterOrDigit() || c == '_' -> {
                var j = i
                while (j < n && (text[j].isLetterOrDigit() || text[j] == '_' || text[j] == '$')) j++
                out += SqlToken(text.substring(i, j).uppercase(Locale.ROOT), false, i)
                i = j
            }
            else -> {
                out += SqlToken("", false, i)
                i++
            }
        }
    }
    return out
}

/**
 * The rows as CSV (RFC 4180): a header of the column names, then a line per row, each ended by CRLF. A field with a
 * comma, quote, CR or LF is quoted, its quotes doubled. NULL is an empty field; a blob is "<blob N bytes>".
 */
fun QueryRows.toCsv(): String = buildString {
    fun field(s: String) {
        if (s.any { it == ',' || it == '"' || it == '\r' || it == '\n' }) {
            append('"').append(s.replace("\"", "\"\"")).append('"')
        } else {
            append(s)
        }
    }
    fun line(cells: List<String>) {
        cells.forEachIndexed { i, s ->
            if (i > 0) append(',')
            field(s)
        }
        append("\r\n")
    }
    line(columns)
    for (row in rows) line(row.map { if (it == null) "" else sqlCellText(it) })
}

/** A cell as text: strings and whole numbers as they are, decimals by [plainNumber], NULL, or "<blob N bytes>". */
fun sqlCellText(cell: Any?): String = when (cell) {
    null -> "NULL"
    is ByteArray -> "<blob ${cell.size} bytes>"
    is Double -> plainNumber(cell)
    is Float -> plainNumber(cell.toDouble())
    else -> cell.toString()
}

/**
 * [d] in plain notation, never with an exponent: its shortest exact digits, trailing zeros dropped ("0.0000001",
 * "123456789012345680", "2.5", "2"). NaN and infinities stay as Kotlin writes them.
 */
fun plainNumber(d: Double): String =
    if (d.isNaN() || d.isInfinite()) d.toString() else BigDecimal.valueOf(d).stripTrailingZeros().toPlainString()
