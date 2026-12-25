package com.programmersbox.scrcpyviewer.emulator.packages

import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission.GROUP_EXECUTE
import java.nio.file.attribute.PosixFilePermission.OTHERS_EXECUTE
import java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE
import java.util.zip.ZipException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UnpackTest {
    private val root: Path = Files.createTempDirectory("unpack")
    private val into: Path = root.resolve("a").resolve("into")

    private fun zip(bytes: ByteArray): Path = Files.write(root.resolve("image.zip"), bytes)

    private fun files(): List<String> = Files.walk(root).use { s ->
        s.filter { Files.isRegularFile(it) }.map { root.relativize(it).joinToString("/") }.sorted().toList()
    }

    @Test
    fun `files and folders are unpacked`() {
        val big = "0123456789".repeat(50_000)
        val zip = zip(
            zipOf(
                "arm64-v8a/" to "",
                "arm64-v8a/system.img" to big,
                "arm64-v8a/data/empty/" to "",
                "arm64-v8a/data/app/x" to "x",
            ),
        )
        val top = unpack(zip, into) {}
        assertEquals(into.resolve("arm64-v8a"), top)
        assertEquals(big, Files.readString(top.resolve("system.img")))
        assertEquals("x", Files.readString(top.resolve("data").resolve("app").resolve("x")))
        assertTrue(Files.isDirectory(top.resolve("data").resolve("empty")))
        assertEquals(big.length + 1L, unpackedSize(zip))
        // On Windows this fails while the zip is still open.
        Files.delete(zip)
    }

    @Test
    fun `a file the zip marks as a program can be executed`() {
        if ("posix" !in root.fileSystem.supportedFileAttributeViews()) return
        val zip = zip(
            zipOf("top/run" to "#!/bin/sh", "top/data" to "x", "top/sly" to "x").withModes(
                "top/run" to "100755".toInt(8),
                "top/data" to "100644".toInt(8),
                // Setuid and writable by all: only the execute bits may come of it.
                "top/sly" to "104777".toInt(8),
            ),
        )
        val top = unpack(zip, into) {}
        assertTrue(Files.isExecutable(top.resolve("run")))
        assertFalse(Files.isExecutable(top.resolve("data")))
        fun permissions(name: String) = Files.getPosixFilePermissions(top.resolve(name))
        val execute = setOf(OWNER_EXECUTE, GROUP_EXECUTE, OTHERS_EXECUTE)
        assertEquals(permissions("data") + execute, permissions("run"))
        assertEquals(permissions("run"), permissions("sly"))
        assertEquals(0, (Files.getAttribute(top.resolve("sly"), "unix:mode") as Int) and "7000".toInt(8))
    }

    @Test
    fun `the execute bit is set before the file is forced to disk`() {
        if ("posix" !in root.fileSystem.supportedFileAttributeViews()) return
        var executable: Boolean? = null
        val disk = object : Disk() {
            override fun force(path: Path, channel: FileChannel) {
                executable = Files.isExecutable(path)
                super.force(path, channel)
            }
        }
        unpack(zip(zipOf("top/run" to "x").withModes("top/run" to "100755".toInt(8))), into, disk) {}
        assertEquals(true, executable)
    }

    @Test
    fun `unsafe zips are refused`() {
        val unsafe = listOf(
            "../x", "/x", "C:\\x", "C:/x", "top/../../x", "top/..\\..\\x", "top//x", "top/./x", "top/.. /x", "top/x\u0000y", "../", "/",
            "top/NUL", "top/con.txt", "top/aux/x", "Lpt9/x", "top/com1.a.b", "top/prn .txt",
        )
        for (name in unsafe) {
            val zip = zip(zipOf("top/ok" to "ok", name to "bad"))
            assertFailsWith<ZipException>(name) { unpack(zip, into) {} }
            assertEquals(listOf("image.zip"), files(), name)
        }
    }

    @Test
    fun `names that only look like a device's are fine`() {
        val names = listOf("console", "nul2", "com0", "lpt10", "x.con", "auxiliary.txt")
        val top = unpack(zip(zipOf(*names.map { "top/$it" to it }.toTypedArray())), into) {}
        for (name in names) assertEquals(name, Files.readString(top.resolve(name)))
    }

    @Test
    fun `a zip without one top folder is refused`() {
        for (bytes in listOf(zipOf("a/x" to "x", "b/x" to "x"), zipOf("a/x" to "x", "y" to "y"), zipOf("x" to "x"), zipOf())) {
            val zip = zip(bytes)
            assertFailsWith<ZipException> { unpack(zip, into) {} }
            assertEquals(listOf("image.zip"), files())
        }
    }

    @Test
    fun `an entry unpacking to another size than listed is refused`() {
        for (listed in listOf(100, 300_000)) {
            val zip = zip(zipOf("a/x" to "x".repeat(200_000)).listingFirstSize(listed))
            assertFailsWith<ZipException> { unpack(zip, root.resolve("into-$listed")) {} }
            val written = root.resolve("into-$listed").resolve("a").resolve("x")
            assertTrue(Files.size(written) <= listed, "$listed")
        }
    }

    @Test
    fun `something that isn't a zip is refused`() {
        val zip = zip("<html>Sign in to the network</html>".encodeToByteArray())
        assertFailsWith<ZipException> { unpack(zip, into) {} }
    }

    @Test
    fun `it can stop in the middle of a file`() {
        val zip = zip(zipOf("a/x" to "x".repeat(2_000_000)))
        var calls = 0
        assertFailsWith<IllegalStateException> { unpack(zip, into) { check(++calls < 5) } }
        assertTrue(Files.size(into.resolve("a").resolve("x")) in 1 until 2_000_000)
    }
}
