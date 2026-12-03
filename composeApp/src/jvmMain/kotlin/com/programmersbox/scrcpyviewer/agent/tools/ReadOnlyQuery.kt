package com.programmersbox.scrcpyviewer.agent.tools

/** Words that start the main statement after a `WITH` clause; only the first two read. */
private val MAIN_VERBS = setOf("SELECT", "VALUES", "INSERT", "UPDATE", "DELETE", "REPLACE")

/**
 * The pragmas `db_query` runs: ones that read. Others (`hard_heap_limit`, `temp_store_directory`, …) change the whole
 * process's state, which a read-only connection doesn't stop.
 */
private val READ_PRAGMAS = setOf(
    "TABLE_INFO", "TABLE_XINFO", "INDEX_LIST", "INDEX_INFO", "INDEX_XINFO", "FOREIGN_KEY_LIST", "FOREIGN_KEY_CHECK",
    "USER_VERSION", "SCHEMA_VERSION", "APPLICATION_ID", "PAGE_COUNT", "PAGE_SIZE", "FREELIST_COUNT", "JOURNAL_MODE",
    "INTEGRITY_CHECK", "QUICK_CHECK", "DATABASE_LIST", "TABLE_LIST", "COMPILE_OPTIONS", "ENCODING", "COLLATION_LIST",
    "FUNCTION_LIST", "PRAGMA_LIST",
)

/** One SQL token: a [word] (upper-cased keyword or name), a quoted name or string ([word] null), or a symbol [sym]. */
private class Token(val word: String?, val sym: Char?, val start: Int, val end: Int)

/**
 * The one statement in [sql], without comments around it or a closing `;`, when it only reads: its first keyword is
 * `SELECT`, `WITH` (whose main statement is a `SELECT` or `VALUES`), `EXPLAIN`, or a `PRAGMA` from [READ_PRAGMAS]
 * with no `=`. Null when
 * [sql] holds no statement or more than one, or the statement may write. Semicolons, keywords and `=` inside quotes
 * and comments don't count. The caller still runs it on a read-only connection: this check is the first guard.
 */
fun readOnlyStatement(sql: String): String? {
    val statements = statements(sql).filter { it.isNotEmpty() }
    val tokens = statements.singleOrNull() ?: return null
    val ok = when (tokens.first().word) {
        "SELECT", "EXPLAIN" -> true
        "PRAGMA" -> tokens.none { it.sym == '=' } && pragmaName(tokens) in READ_PRAGMAS
        "WITH" -> mainVerb(tokens) in setOf("SELECT", "VALUES")
        else -> false
    }
    if (!ok) return null
    return sql.substring(tokens.first().start, tokens.last().end)
}

/** The pragma a `PRAGMA [schema.]name…` statement names, upper-cased; null when it names none. */
private fun pragmaName(tokens: List<Token>): String? =
    if (tokens.getOrNull(2)?.sym == '.') tokens.getOrNull(3)?.word else tokens.getOrNull(1)?.word

/** The first statement word outside parentheses after `WITH`: CTE bodies are always in parentheses. */
private fun mainVerb(tokens: List<Token>): String? {
    var depth = 0
    for (t in tokens.drop(1)) {
        when (t.sym) {
            '(' -> depth++
            ')' -> depth--
        }
        if (depth == 0 && t.word in MAIN_VERBS) return t.word
    }
    return null
}

/** [sql]'s tokens, split into statements at each `;` outside quotes and comments. */
private fun statements(sql: String): List<List<Token>> {
    val out = mutableListOf<List<Token>>()
    var current = mutableListOf<Token>()
    var i = 0
    val n = sql.length
    while (i < n) {
        val c = sql[i]
        when {
            c.isWhitespace() -> i++
            c == '-' && sql.startsWith("--", i) -> i = sql.indexOf('\n', i).let { if (it < 0) n else it + 1 }
            c == '/' && sql.startsWith("/*", i) -> i = sql.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }
            c == ';' -> {
                out += current
                current = mutableListOf()
                i++
            }
            c == '\'' || c == '"' || c == '`' || c == '[' -> {
                val close = if (c == '[') ']' else c
                var j = i + 1
                while (j < n) {
                    if (sql[j] == close) {
                        // A doubled quote is an escaped one, except in [brackets].
                        if (close != ']' && j + 1 < n && sql[j + 1] == close) {
                            j += 2
                            continue
                        }
                        break
                    }
                    j++
                }
                val end = minOf(j + 1, n)
                current += Token(null, null, i, end)
                i = end
            }
            c.isLetterOrDigit() || c == '_' || c == '$' -> {
                var j = i
                while (j < n && (sql[j].isLetterOrDigit() || sql[j] == '_' || sql[j] == '$')) j++
                current += Token(sql.substring(i, j).uppercase(), null, i, j)
                i = j
            }
            else -> {
                current += Token(null, c, i, i + 1)
                i++
            }
        }
    }
    out += current
    return out
}
