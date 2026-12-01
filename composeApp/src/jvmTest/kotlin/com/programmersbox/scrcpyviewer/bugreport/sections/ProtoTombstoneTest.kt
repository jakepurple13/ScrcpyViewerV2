package com.programmersbox.scrcpyviewer.bugreport.sections

import com.android.server.os.Architecture
import com.android.server.os.BacktraceFrame
import com.android.server.os.Signal
import com.android.server.os.Tombstone
import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import java.time.LocalDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.io.path.outputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import com.android.server.os.Thread as TombstoneThread

class ProtoTombstoneTest {
    private val dir: Path = createTempDirectory("proto-tombstone-test")
    private val cache: Path = dir.resolve("cache")

    private val main = """
        ========================================================
        == dumpstate: 2026-11-30 11:50:00
        ========================================================

    """.trimIndent() + "\n"

    private val frames = listOf(
        BacktraceFrame(rel_pc = 0xb0c7c, file_name = "/apex/com.android.runtime/lib64/bionic/libc.so", function_name = "abort", function_offset = 156, build_id = "de07"),
        BacktraceFrame(rel_pc = 0x16438, file_name = "/system/lib64/libfoo.so", file_map_offset = 0x2000, function_name = "crash"),
        BacktraceFrame(rel_pc = 0x1234, file_name = "/data/app/base.apk"),
    )

    private fun tombstone(arch: Architecture = Architecture.ARM64) = Tombstone(
        arch = arch,
        timestamp = "2026-11-30 11:41:02.123456789+0000",
        pid = 777,
        tid = 778,
        command_line = listOf("com.example.shop", "--flag"),
        signal_info = Signal(number = 11, name = "SIGSEGV", code = 1, code_name = "SEGV_MAPERR", has_fault_address = true, fault_address = 0x10),
        threads = mapOf(
            777 to TombstoneThread(id = 777, name = "main", current_backtrace = listOf(BacktraceFrame(rel_pc = 1, file_name = "/other.so"))),
            778 to TombstoneThread(id = 778, name = "RenderThread", current_backtrace = frames),
        ),
    )

    private val textTomb = """
        Timestamp: 2026-11-30 11:41:02.123456789+0000
        pid: 777, tid: 778, name: RenderThread  >>> com.example.shop <<<
        signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0000000000000010
        backtrace:
              #00 pc 00000000000b0c7c  /apex/com.android.runtime/lib64/bionic/libc.so (abort+156) (BuildId: de07)
    """.trimIndent()

    private fun zip(vararg entries: Pair<String, ByteArray>): Path {
        val path = dir.resolve("r.zip")
        ZipOutputStream(path.outputStream()).use { z ->
            for ((name, bytes) in listOf("main_entry.txt" to "m.txt".toByteArray(), "m.txt" to main.toByteArray()) + entries) {
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
        }
        return path
    }

    @Test
    fun decodesAProtobufTombstone() = runTest {
        val name = "FS/data/tombstones/tombstone_05.pb"
        BugReportFile.open(zip(name to Tombstone.ADAPTER.encode(tombstone())), cache).use { f ->
            val c = readCrashes(f, 2026).single()
            assertEquals(CrashType.Native, c.type)
            assertEquals("com.example.shop", c.pkg)
            assertEquals(LocalDateTime.of(2026, 11, 30, 11, 41, 2, 123_456_789), c.at)
            assertEquals("signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0x0000000000000010", c.message)
            assertEquals(
                listOf(
                    "      #00 pc 00000000000b0c7c  /apex/com.android.runtime/lib64/bionic/libc.so (abort+156) (BuildId: de07)",
                    "      #01 pc 0000000000016438  /system/lib64/libfoo.so (offset 0x2000) (crash+0)",
                    "      #02 pc 0000000000001234  /data/app/base.apk",
                ),
                c.trace,
            )
            assertEquals(CrashSource.ZipEntry(name), c.source)
        }
    }

    @Test
    fun thirtyTwoBitAddressesAndNoFaultAddress() = runTest {
        val t = tombstone(Architecture.ARM32).let {
            it.copy(signal_info = Signal(number = 6, name = "SIGABRT", code = -1, code_name = "SI_QUEUE", has_sender = true, sender_uid = 1000, sender_pid = 42))
        }
        BugReportFile.open(zip("FS/data/tombstones/tombstone_01.pb" to Tombstone.ADAPTER.encode(t)), cache).use { f ->
            val c = readCrashes(f, 2026).single()
            assertEquals("signal 6 (SIGABRT), code -1 (SI_QUEUE from pid 42, uid 1000), fault addr --------", c.message)
            assertEquals("      #00 pc 000b0c7c  /apex/com.android.runtime/lib64/bionic/libc.so (abort+156) (BuildId: de07)", c.trace.first())
        }
    }

    @Test
    fun aTextTwinMeansTheCrashShowsOnce() = runTest {
        val entries = arrayOf(
            "FS/data/tombstones/tombstone_05" to textTomb.toByteArray(),
            "FS/data/tombstones/tombstone_05.pb" to Tombstone.ADAPTER.encode(tombstone()),
        )
        BugReportFile.open(zip(*entries), cache).use { f ->
            val c = readCrashes(f, 2026).single()
            assertEquals(CrashSource.ZipEntry("FS/data/tombstones/tombstone_05"), c.source)
        }
    }

    @Test
    fun aTextTwinThatCannotBeReadFallsBackToTheProtobuf() = runTest {
        val entries = arrayOf(
            "FS/data/tombstones/tombstone_05" to "truncated".toByteArray(),
            "FS/data/tombstones/tombstone_05.pb" to Tombstone.ADAPTER.encode(tombstone()),
        )
        BugReportFile.open(zip(*entries), cache).use { f ->
            val c = readCrashes(f, 2026).single()
            assertEquals(CrashSource.ZipEntry("FS/data/tombstones/tombstone_05.pb"), c.source)
        }
    }

    @Test
    fun corruptEmptyOrSignalLessProtobufsAreSkipped() = runTest {
        val good = Tombstone.ADAPTER.encode(tombstone())
        val entries = arrayOf(
            "FS/data/tombstones/tombstone_01.pb" to byteArrayOf(0x0a, 0x7f, 0x01, 0x02),
            "FS/data/tombstones/tombstone_02.pb" to good.copyOf(good.size / 2),
            "FS/data/tombstones/tombstone_03.pb" to ByteArray(0),
            "FS/data/tombstones/tombstone_04.pb" to Tombstone.ADAPTER.encode(tombstone().copy(signal_info = null)),
        )
        BugReportFile.open(zip(*entries), cache).use { f ->
            assertTrue(readCrashes(f, 2026).isEmpty())
        }
    }

    @Test
    fun aTombstoneOverTheCapIsSkipped() = runTest {
        // A valid tombstone padded with an unknown field 99 to one byte past the cap.
        val good = Tombstone.ADAPTER.encode(tombstone())
        fun varint(v: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            var x = v
            while (x >= 0x80) {
                out.write((x and 0x7F) or 0x80)
                x = x ushr 7
            }
            out.write(x)
            return out.toByteArray()
        }
        val tag = varint((99 shl 3) or 2)
        fun padded(total: Int): ByteArray {
            // The length varint is 4 bytes for any pad near the cap.
            val pad = total - good.size - tag.size - 4
            return good + tag + varint(pad) + ByteArray(pad)
        }
        val over = padded(MaxTombstoneBytes + 1)
        val at = padded(MaxTombstoneBytes)
        assertEquals(MaxTombstoneBytes + 1, over.size)
        val entries = arrayOf(
            "FS/data/tombstones/tombstone_01.pb" to over,
            "FS/data/tombstones/tombstone_02.pb" to at,
        )
        BugReportFile.open(zip(*entries), cache).use { f ->
            val c = readCrashes(f, 2026).single()
            assertEquals(CrashSource.ZipEntry("FS/data/tombstones/tombstone_02.pb"), c.source, "only the one at the cap is read")
        }
    }
}
