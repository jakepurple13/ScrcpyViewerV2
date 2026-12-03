package com.programmersbox.scrcpyviewer.bugreport.trace

import okio.ByteString.Companion.toByteString
import perfetto.protos.QueryResult
import perfetto.protos.QueryResult.CellsBatch
import perfetto.protos.QueryResult.CellsBatch.CellType
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class QueryResultDecodeTest {
    private fun ByteArray.split(vararg at: Int): Sequence<ByteArray> {
        val cuts = listOf(0) + at.toList() + size
        return cuts.zipWithNext { a, b -> copyOfRange(a, b) }.asSequence()
    }

    @Test
    fun mixedCellTypesDecodeRowMajor() {
        val result = QueryResult(
            column_names = listOf("id", "dur", "name", "raw", "parent"),
            batch = listOf(
                CellsBatch(
                    cells = listOf(
                        CellType.CELL_VARINT, CellType.CELL_FLOAT64, CellType.CELL_STRING, CellType.CELL_BLOB, CellType.CELL_NULL,
                        CellType.CELL_VARINT, CellType.CELL_FLOAT64, CellType.CELL_STRING, CellType.CELL_NULL, CellType.CELL_VARINT,
                    ),
                    varint_cells = listOf(1L, 2L, -7L),
                    float64_cells = listOf(1.5, 2.25),
                    blob_cells = listOf(byteArrayOf(1, 2, 3).toByteString()),
                    string_cells = "Choreographer#doFrame\u0000émoji ✓\u0000",
                    is_last_batch = true,
                ),
            ),
        )
        val rows = decodeQueryResult(sequenceOf(result.encode()))
        assertEquals(listOf("id", "dur", "name", "raw", "parent"), rows.columns)
        assertEquals(2, rows.rows.size)
        val first = rows.rows[0]
        assertEquals(1L, first[0])
        assertEquals(1.5, first[1])
        assertEquals("Choreographer#doFrame", first[2])
        assertContentEquals(byteArrayOf(1, 2, 3), assertIs<ByteArray>(first[3]))
        assertEquals(null, first[4])
        assertEquals(listOf<Any?>(2L, 2.25, "émoji ✓", null, -7L), rows.rows[1])
    }

    @Test
    fun emptyStringsSurviveTheNulSplit() {
        val result = QueryResult(
            column_names = listOf("a", "b"),
            batch = listOf(
                CellsBatch(
                    cells = listOf(CellType.CELL_STRING, CellType.CELL_STRING),
                    string_cells = "\u0000x\u0000",
                    is_last_batch = true,
                ),
            ),
        )
        assertEquals(listOf(listOf<Any?>("", "x")), decodeQueryResult(sequenceOf(result.encode())).rows)
    }

    /** The server streams one QueryResult message per batch, cut into HTTP chunks anywhere (rpc.cc, httpd.cc). */
    @Test
    fun severalMessagesCutAtArbitraryChunkBoundaries() {
        val first = QueryResult(
            column_names = listOf("ts"),
            batch = listOf(CellsBatch(cells = List(3) { CellType.CELL_VARINT }, varint_cells = listOf(10L, 20L, 30L), string_cells = "")),
        ).encode()
        val second = QueryResult(
            batch = listOf(CellsBatch(cells = List(2) { CellType.CELL_VARINT }, varint_cells = listOf(40L, 50L), is_last_batch = true)),
        ).encode()
        val body = first + second
        for (cut in 1 until body.size) {
            val rows = decodeQueryResult(body.split(cut))
            assertEquals(listOf("ts"), rows.columns)
            assertEquals(listOf(10L, 20L, 30L, 40L, 50L), rows.rows.map { it.single() })
        }
        // A zero-length chunk (the serializer's empty final callback) is harmless too.
        assertEquals(5, decodeQueryResult(sequenceOf(first, ByteArray(0), second)).rows.size)
    }

    @Test
    fun noRowsStillHasColumns() {
        val result = QueryResult(column_names = listOf("count"), batch = listOf(CellsBatch(is_last_batch = true)))
        val rows = decodeQueryResult(sequenceOf(result.encode()))
        assertEquals(listOf("count"), rows.columns)
        assertEquals(emptyList<List<Any?>>(), rows.rows)
    }

    @Test
    fun errorResultThrowsQueryException() {
        val result = QueryResult(
            column_names = emptyList(),
            error = "no such table: slices",
            batch = listOf(CellsBatch(is_last_batch = true)),
        )
        val e = assertFailsWith<QueryException> { decodeQueryResult(sequenceOf(result.encode())) }
        assertEquals("no such table: slices", e.message)
    }

    @Test
    fun moreRowsThanTheCapThrowsTooLarge() {
        val result = QueryResult(
            column_names = listOf("ts"),
            batch = listOf(CellsBatch(cells = List(3) { CellType.CELL_VARINT }, varint_cells = listOf(1L, 2L, 3L), is_last_batch = true)),
        )
        assertEquals(3, decodeQueryResult(result.encode(), maxRows = 3).rows.size)
        val e = assertFailsWith<QueryException> { decodeQueryResult(result.encode(), maxRows = 2) }
        assertEquals(TooLargeMessage, e.message)
    }

    @Test
    fun streamWithoutTheLastBatchIsTruncated() {
        val result = QueryResult(
            column_names = listOf("ts"),
            batch = listOf(CellsBatch(cells = listOf(CellType.CELL_VARINT), varint_cells = listOf(1L))),
        )
        assertFailsWith<IOException> { decodeQueryResult(sequenceOf(result.encode())) }
    }

    @Test
    fun cellsThatDoNotFillWholeRowsAreRejected() {
        val result = QueryResult(
            column_names = listOf("a", "b"),
            batch = listOf(CellsBatch(cells = listOf(CellType.CELL_NULL), is_last_batch = true)),
        )
        assertFailsWith<IOException> { decodeQueryResult(sequenceOf(result.encode())) }
    }
}
