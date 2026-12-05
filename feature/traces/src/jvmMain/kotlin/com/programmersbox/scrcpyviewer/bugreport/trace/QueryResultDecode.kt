package com.programmersbox.scrcpyviewer.bugreport.trace

import perfetto.protos.QueryResult
import perfetto.protos.QueryResult.CellsBatch.CellType
import java.io.IOException

/**
 * Rows a trace processor query returned. Each cell is a [Long], [Double], [String], [ByteArray] or null, in the
 * order of [columns].
 */
data class QueryRows(val columns: List<String>, val rows: List<List<Any?>>)

/**
 * A query failed: the trace processor reported an error (bad SQL, missing table, …), the result was too large, or the
 * processor stopped.
 */
class QueryException(message: String) : Exception(message)

/** Most rows one query may return. */
internal const val MAX_QUERY_ROWS = 500_000

/** Most bytes one query's reply may hold. */
internal const val MAX_QUERY_BYTES = 64L * 1024 * 1024

internal const val TooLargeMessage = "Result too large — narrow the query"

/**
 * Decodes the body of `POST /query`.
 *
 * How the stream is framed (Perfetto v59.1): `Rpc::Query`
 * (https://github.com/google/perfetto/blob/v59.1/src/trace_processor/rpc/rpc.cc) asks `QueryResultSerializer` for one
 * `QueryResult` message at a time and hands each message's heap slices to the HTTP handler, which writes every slice
 * as one HTTP chunk (https://github.com/google/perfetto/blob/v59.1/src/trace_processor/rpc/httpd.cc). The messages
 * aren't length-delimited, and a chunk boundary doesn't have to fall between messages. The body is therefore a plain
 * concatenation of `QueryResult` messages, which protobuf reads as one message: repeated fields (`column_names`, only
 * written by the first message, and `batch`) append, and the last `error` wins. That is also how Perfetto's Python
 * client reads it (`python/perfetto/trace_processor/http.py` parses the whole body with one `ParseFromString`).
 *
 * Each `CellsBatch` holds whole rows (`query_result_serializer.cc`), and the last one sets `is_last_batch`. A body
 * without it was cut off, and throws [IOException]. A non-empty `error` throws [QueryException].
 *
 * Results are held in memory whole: more than [maxRows] rows throws [QueryException] ([TooLargeMessage]). Callers
 * window and aggregate in SQL instead of reading whole tables.
 */
internal fun decodeQueryResult(chunks: Sequence<ByteArray>, maxRows: Int = MAX_QUERY_ROWS): QueryRows {
    val parts = chunks.toList()
    val body = parts.singleOrNull() ?: ByteArray(parts.sumOf { it.size }).also { joined ->
        var at = 0
        parts.forEach { it.copyInto(joined, at); at += it.size }
    }
    return decodeQueryResult(body, maxRows)
}

/** [decodeQueryResult] for a body already in one array; decodes it in place. */
internal fun decodeQueryResult(body: ByteArray, maxRows: Int = MAX_QUERY_ROWS): QueryRows {
    val result = QueryResult.ADAPTER.decode(body)
    result.error?.takeIf { it.isNotEmpty() }?.let { throw QueryException(it) }
    if (result.batch.lastOrNull()?.is_last_batch != true) throw IOException("query result ended before its last batch")
    val columns = result.column_names
    if (columns.isNotEmpty() && result.batch.sumOf { it.cells.size.toLong() } / columns.size > maxRows) {
        throw QueryException(TooLargeMessage)
    }
    val rows = ArrayList<List<Any?>>()
    for (batch in result.batch) {
        if (batch.cells.isEmpty()) continue
        if (columns.isEmpty() || batch.cells.size % columns.size != 0) {
            throw IOException("a batch of ${batch.cells.size} cells doesn't fill rows of ${columns.size} columns")
        }
        // Every string cell is NUL-terminated, so the text after the last NUL is always empty and dropped.
        val strings = batch.string_cells.orEmpty().split('\u0000').dropLast(1)
        var varint = 0
        var float = 0
        var string = 0
        var blob = 0
        fun <T> List<T>.cell(index: Int, type: CellType): T =
            getOrNull(index) ?: throw IOException("query result is missing a $type value")
        batch.cells.chunked(columns.size).forEach { types ->
            rows += types.map { type ->
                when (type) {
                    CellType.CELL_NULL -> null
                    CellType.CELL_VARINT -> batch.varint_cells.cell(varint++, type)
                    CellType.CELL_FLOAT64 -> batch.float64_cells.cell(float++, type)
                    CellType.CELL_STRING -> strings.cell(string++, type)
                    CellType.CELL_BLOB -> batch.blob_cells.cell(blob++, type).toByteArray()
                    CellType.CELL_INVALID -> throw IOException("invalid cell type in query result")
                }
            }
        }
    }
    return QueryRows(columns, rows)
}
