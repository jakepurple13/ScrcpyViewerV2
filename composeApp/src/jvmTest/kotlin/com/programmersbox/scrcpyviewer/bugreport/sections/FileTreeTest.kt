package com.programmersbox.scrcpyviewer.bugreport.sections

import com.android.server.os.BacktraceFrame
import com.android.server.os.Signal
import com.android.server.os.Tombstone
import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import kotlinx.coroutines.test.runTest
import java.io.ByteArrayOutputStream
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.io.path.outputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import com.android.server.os.Thread as TombstoneThread

/** Files' "Open as tree": schema-less protobuf decoding and the entries it applies to. */
class FileTreeTest {
    private val dir: Path = createTempDirectory("file-tree-test")

    // Any Wire-encoded message stands in for a dump: the decoder never sees its schema.
    private val fixture = Tombstone(
        timestamp = "2026-11-30 11:41:02",
        pid = 777,
        command_line = listOf("com.example.shop"),
        signal_info = Signal(number = 11, name = "SIGSEGV"),
        threads = mapOf(777 to TombstoneThread(id = 777, name = "main", current_backtrace = listOf(BacktraceFrame(rel_pc = 0x16438)))),
    ).encode()

    @Test
    fun decodesFieldsWithoutTheSchema() {
        val fields = decodeProtoTree(fixture)
        val timestamp = fields.single { it.field == 4 }
        assertEquals(ProtoKind.Text, timestamp.kind)
        assertEquals("\"2026-11-30 11:41:02\"", timestamp.value)
        assertEquals(ProtoNode(5, ProtoKind.Varint, "777"), fields.single { it.field == 5 })
        assertEquals("\"com.example.shop\"", fields.single { it.field == 9 }.value)
        val signal = fields.single { it.field == 10 }
        assertEquals(ProtoKind.Message, signal.kind)
        assertEquals("2 fields", signal.value)
        assertEquals(listOf(ProtoNode(1, ProtoKind.Varint, "11"), ProtoNode(2, ProtoKind.Text, "\"SIGSEGV\"")), signal.children)
        // The thread map: entry (key 1, value 2) > Thread > backtrace frame > rel_pc.
        val thread = fields.single { it.field == 16 }.children.single { it.field == 2 }
        assertEquals("\"main\"", thread.children.single { it.field == 2 }.value)
        val frame = thread.children.single { it.field == 4 }
        assertEquals(ProtoNode(1, ProtoKind.Varint, "91192"), frame.children.single())
    }

    @Test
    fun fixedAndBytesFields() {
        val out = ByteArrayOutputStream()
        // Field 1 fixed32 1.5f, field 2 fixed64 -1, field 3 three non-text bytes.
        out.write(byteArrayOf(0x0D, 0x00, 0x00, 0xC0.toByte(), 0x3F))
        out.write(byteArrayOf(0x11) + ByteArray(8) { 0xFF.toByte() })
        out.write(byteArrayOf(0x1A, 0x03, 0x00, 0x01, 0xFF.toByte()))
        val fields = decodeProtoTree(out.toByteArray())
        assertEquals(ProtoNode(1, ProtoKind.Fixed32, "1069547520 · 1.5"), fields[0])
        assertEquals(ProtoNode(2, ProtoKind.Fixed64, "-1"), fields[1])
        assertEquals(ProtoNode(3, ProtoKind.Bytes, "3 bytes · 00 01 ff"), fields[2])
    }

    @Test
    fun corruptOrTruncatedInputFails() {
        assertIs<FileTree.Failed>(protoTree(fixture.copyOf(fixture.size - 3)), "cut short")
        assertIs<FileTree.Failed>(protoTree("hello, not a proto".toByteArray()), "text")
        assertIs<FileTree.Failed>(protoTree(byteArrayOf(0x0B, 0x00)), "a group")
        assertIs<FileTree.Empty>(protoTree(ByteArray(0)))
        assertIs<FileTree.Proto>(protoTree(fixture))
    }

    private fun varint(v: Int): ByteArray {
        val out = ByteArrayOutputStream()
        var x = v
        while (x >= 0x80) {
            out.write((x and 0x7F) or 0x80)
            x = x ushr 7
        }
        out.write(x)
        return out.toByteArray()
    }

    /** [count] varint fields `field 1 = 1`. */
    private fun varints(count: Int): ByteArray = ByteArray(count * 2) { if (it % 2 == 0) 0x08 else 0x01 }

    @Test
    fun pastTheNodeCapAMoreNodeCountsTheRest() {
        val fields = decodeProtoTree(varints(MaxProtoNodes + 2))
        assertEquals(MaxProtoNodes + 1, fields.size)
        assertEquals(ProtoNode(0, ProtoKind.More, "2 more fields not shown"), fields.last())
    }

    @Test
    fun aMessageIsCountedBeforeItsFields() {
        // One message holding exactly the cap's worth of fields: the message itself takes one, so one field is left
        // out inside it, and nothing at the top.
        val inner = varints(MaxProtoNodes)
        val message = decodeProtoTree(byteArrayOf(0x0A) + varint(inner.size) + inner).single()
        assertEquals(ProtoKind.Message, message.kind)
        assertEquals(MaxProtoNodes - 1, message.children.count { it.kind == ProtoKind.Varint })
        assertEquals(ProtoNode(0, ProtoKind.More, "1 more field not shown"), message.children.last())
    }

    @Test
    fun deepNestingStopsAsBytes() {
        var bytes = byteArrayOf(0x08, 0x01)
        repeat(60) { bytes = byteArrayOf(0x0A) + varint(bytes.size) + bytes }
        var nodes = decodeProtoTree(bytes)
        var messages = 0
        while (nodes.single().kind == ProtoKind.Message) {
            messages++
            nodes = nodes.single().children
        }
        assertEquals(48, messages)
        assertEquals(ProtoKind.Bytes, nodes.single().kind)
    }

    @Test
    fun anOverlongVarintFails() {
        assertIs<FileTree.Failed>(protoTree(byteArrayOf(0x08) + ByteArray(10) { 0xFF.toByte() }), "a value of ten 0xff bytes")
        assertIs<FileTree.Failed>(protoTree(ByteArray(10) { 0xFF.toByte() }), "a tag of ten 0xff bytes")
    }

    @Test
    fun aLongStringIsCutBeforeItIsEscaped() {
        val text = "line\n".repeat(400)
        val node = decodeProtoTree(byteArrayOf(0x0A) + varint(text.length) + text.toByteArray()).single()
        assertEquals(ProtoKind.Text, node.kind)
        assertEquals("\"" + text.replace("\n", "\\n").take(300) + "…\"", node.value)
    }

    @Test
    fun aLongMessageIsReadAsAMessage() {
        // 200 fields `field 4 = 1, field 5 = "aaa…"`: the varint 1 makes the bytes non-printable, so it is a message.
        val one = byteArrayOf(0x20, 1, 0x2A, 37) + ByteArray(37) { 'a'.code.toByte() }
        val inner = ByteArray(one.size * 200) { one[it % one.size] }
        val node = decodeProtoTree(byteArrayOf(0x12) + varint(inner.size) + inner).single()
        assertEquals(ProtoKind.Message, node.kind)
        assertEquals(400, node.children.size)
    }

    @Test
    fun longPrintableTextStaysTextEvenIfItParsesAsAMessage() {
        // 200 × `"` + `%` + 37 a's: every byte is printable and it also parses as a message (field 4, length 37).
        // Like a short field, all-printable bytes that don't start with 0x0A read as text, not as a made-up message.
        val one = byteArrayOf(0x22, 37) + ByteArray(37) { 'a'.code.toByte() }
        val inner = ByteArray(one.size * 200) { one[it % one.size] }
        val node = decodeProtoTree(byteArrayOf(0x12) + varint(inner.size) + inner).single()
        assertEquals(ProtoKind.Text, node.kind)
    }

    @Test
    fun theCheckStopsALongDecode() {
        var calls = 0
        val e = runCatching {
            decodeProtoTree(varints(100_000)) { if (++calls == 3) throw kotlinx.coroutines.CancellationException("stop") }
        }.exceptionOrNull()
        assertIs<kotlinx.coroutines.CancellationException>(e)
        assertEquals(3, calls)
    }

    @Test
    fun treeEntries() {
        assertTrue(isTreeEntry("proto/activity.proto"))
        assertTrue(isTreeEntry("proto/SurfaceFlinger_CRITICAL.proto"))
        assertTrue(isTreeEntry("visible_windows.zip"))
        assertFalse(isTreeEntry("FS/data/misc/trace.pb"))
        assertFalse(isTreeEntry("activity.proto"))
        assertFalse(isTreeEntry("bugreport-x.txt"))
    }

    @Test
    fun readsAZipEntryAsATree() = runTest {
        val zip = dir.resolve("r.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            for ((name, bytes) in listOf(
                "main_entry.txt" to "m.txt".toByteArray(),
                "m.txt" to "== dumpstate: 2026-11-30 11:50:00\n".toByteArray(),
                "proto/window.proto" to fixture,
                "proto/bad.proto" to byteArrayOf(0x0A, 0x7F, 0x01),
                "proto/activity_CRITICAL.proto" to ByteArray(0),
            )) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
        }
        BugReportFile.open(zip, dir.resolve("cache")).use { f ->
            assertIs<FileTree.Proto>(readFileTree(f, "proto/window.proto"))
            assertIs<FileTree.Failed>(readFileTree(f, "proto/bad.proto"))
            assertIs<FileTree.Empty>(readFileTree(f, "proto/activity_CRITICAL.proto"))
            assertIs<FileTree.Failed>(readFileTree(f, "proto/missing.proto"))
            assertEquals(FileTree.Windows(emptyList()), readFileTree(f, "visible_windows.zip"))
        }
    }
}
