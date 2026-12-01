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
