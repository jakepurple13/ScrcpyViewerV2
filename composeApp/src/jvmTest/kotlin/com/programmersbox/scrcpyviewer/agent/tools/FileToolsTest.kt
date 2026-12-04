package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.error
import com.programmersbox.scrcpyviewer.agent.obj
import com.programmersbox.scrcpyviewer.agent.ok
import com.programmersbox.scrcpyviewer.files.hostFileName
import com.programmersbox.scrcpyviewer.files.listCommand
import com.programmersbox.scrcpyviewer.files.shellQuote
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readBytes
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FileToolsTest {
    private var harness: AgentHarness? = null
    private val tmp: Path = Files.createTempDirectory("agent-files")
    private val downloads: Path = tmp.resolve("Downloads").resolve("Scrcpy Vwr").resolve("agent")

    @AfterTest
    fun tearDown() {
        harness?.close()
        tmp.toFile().deleteRecursively()
    }

    private val device = Device("serial", DeviceState.Device, "device", "Pixel", "p", 1, false)

    private fun dump(pkg: String, debuggable: Boolean) =
        "Packages:\n  Package [$pkg] (1a2b3c):\n    versionCode=3 minSdk=24 targetSdk=34\n" +
            "    flags=[ ${if (debuggable) "DEBUGGABLE " else ""}HAS_CODE ALLOW_BACKUP ]\n"

    private fun record(type: String, size: Long, name: String) = "$type|$size|1700000000|./$name|__svend__"

    /** A `stat` reply for one path: its type and size, then the exit marker. */
    private fun stat(type: String, size: Long) = "$type|$size\n__svwr_exit=0\n"

    /** How pull_file reads [path] inside the app: run-as, errors dropped, the exit code after the bytes. */
    private fun cat(path: String) =
        "run-as com.example.notes sh -c " + shellQuote("cat ${shellQuote(path)} 2>/dev/null; printf __svwr_exit=%s \$?")

    /** [bytes] as the run-as read answers them: the file, then the exit marker. */
    private fun read(bytes: ByteArray, exit: Int = 0) = bytes + "__svwr_exit=$exit".toByteArray()

    private fun harness(adb: FakeAgentAdb) = AgentHarness(
        PhoneDeps(
            adb, { listOf(device) }, null, { Path.of("") }, { tmp.resolve("cache") }, { emptyList() }, LogcatBuffers { null },
            agentDownloads = { downloads },
        ),
    ).also { harness = it }

    @Test
    fun listsAFolder(): Unit = runBlocking {
        val listing = (1..600).joinToString("\n") { record("regular file", it.toLong(), "f$it.txt") } + "\n" +
            record("directory", 4096, "Camera") + "\n__svwr_exit=0\n"
        val adb = FakeAgentAdb(listCommand("/sdcard/DCIM") to listing)
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("list_dir", "path" to "/sdcard/DCIM").ok().obj
        val entries = r["entries"]!!.jsonArray.map { it.jsonObject }
        assertEquals(500, entries.size)
        assertTrue(r["truncated"]!!.jsonPrimitive.boolean)
        assertTrue(r["note"]!!.jsonPrimitive.content.contains("500"))
        assertEquals("f1.txt", entries[0]["name"]!!.jsonPrimitive.content)
        assertEquals(1L, entries[0]["size"]!!.jsonPrimitive.long)
        assertEquals(listOf(listCommand("/sdcard/DCIM") + " 2>&1; echo __svwr_exit=\$?"), adb.commands)
        assertEquals("serial · 500 of 601 entries", h.activity.events.value.last().summary)
    }

    @Test
    fun listsABlockedFolderAsAReadableError(): Unit = runBlocking {
        val adb = FakeAgentAdb(listCommand("/data") to "ls: /data: Permission denied\n__svwr_exit=13\n")
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val text = client.call("list_dir", "path" to "/data").error()
        assertEquals("Android won't let adb list /data: ls: /data: Permission denied", text)
    }

    @Test
    fun appFolderNeedsDebuggable(): Unit = runBlocking {
        // Not debuggable: refused before anything runs in the app's folder.
        val locked = FakeAgentAdb("dumpsys package com.example.notes" to dump("com.example.notes", false))
        val h = harness(locked)
        val client = h.connect(h.start(), "claude-code")
        for (tool in listOf("list_dir", "pull_file")) {
            val text = client.call(tool, "path" to "files", "package" to "com.example.notes").error()
            assertEquals(
                "com.example.notes isn't debuggable, so its data folder can't be read. Pass an absolute path in shared " +
                    "storage instead.",
                text,
            )
        }
        assertTrue(locked.commands.all { it.startsWith("dumpsys") }, "${locked.commands}")
        h.close()

        // Debuggable: listed through run-as, relative to the data folder.
        val runAs = "run-as com.example.notes sh -c " + shellQuote(listCommand("./files"))
        val adb = FakeAgentAdb(
            "dumpsys package com.example.notes" to dump("com.example.notes", true),
            runAs to record("regular file", 12, "notes.txt") + "\n__svwr_exit=0\n",
        )
        val h2 = harness(adb)
        val c2 = h2.connect(h2.start(), "claude-code")
        val r = c2.call("list_dir", "path" to "files", "package" to "com.example.notes").ok().obj
        assertEquals("notes.txt", r["entries"]!!.jsonArray.single().jsonObject["name"]!!.jsonPrimitive.content)
        assertTrue(adb.commands.last().startsWith(runAs))

        // `..` can't leave the app's folder, and a bad package is refused.
        for (bad in listOf("../other", "files/../../x", "..", "/data/data/com.other")) {
            c2.call("list_dir", "path" to bad, "package" to "com.example.notes").error()
        }
        c2.call("list_dir", "path" to "files", "package" to "com.x; reboot").error()
    }

    @Test
    fun pullSavesIntoTheAgentFolder(): Unit = runBlocking {
        val adb = FakeAgentAdb("stat -L -c '%F|%s' '/sdcard/Download/photo.jpg'" to stat("regular file", 3))
        adb.pullContents["/sdcard/Download/photo.jpg"] = byteArrayOf(1, 2, 3)
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("pull_file", "path" to "/sdcard/Download/photo.jpg").ok().obj
        val saved = downloads.resolve("photo.jpg")
        assertEquals(saved.toString(), r["path"]!!.jsonPrimitive.content)
        assertEquals(listOf(Triple("serial", "/sdcard/Download/photo.jpg", saved)), adb.pulls)
        assertTrue(Files.isDirectory(downloads), "the agent folder is created")
        assertEquals("serial · photo.jpg · 3 B", h.activity.events.value.last().summary)
    }

    @Test
    fun pullStaysInTheAgentFolder(): Unit = runBlocking {
        Files.createDirectories(downloads)
        downloads.resolve("notes.txt").writeText("taken")
        val quote = "it's \"here\".txt"
        val adb = FakeAgentAdb(
            "dumpsys package com.example.notes" to dump("com.example.notes", true),
            "run-as com.example.notes stat -L -c '%F|%s' './files/notes.txt'" to stat("regular file", 5),
            "stat -L -c '%F|%s' '/sdcard/../sdcard/a.txt'" to stat("regular file", 5),
            "stat -L -c '%F|%s' ${shellQuote("/sdcard/$quote")}" to stat("regular file", 5),
        )
        adb.binary[cat("./files/notes.txt")] = read("hello".toByteArray())
        adb.pullContents["/sdcard/../sdcard/a.txt"] = "a".toByteArray()
        adb.pullContents["/sdcard/$quote"] = "q".toByteArray()
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")

        // A clashing name gets a unique one; the existing file is kept.
        val app = client.call("pull_file", "path" to "files/notes.txt", "package" to "com.example.notes").ok().obj
        assertEquals(downloads.resolve("notes (1).txt").toString(), app["path"]!!.jsonPrimitive.content)
        assertEquals("hello", String(downloads.resolve("notes (1).txt").readBytes()))
        assertEquals("taken", String(downloads.resolve("notes.txt").readBytes()))

        // An absolute path may hold `..` (the phone resolves it); the file still lands by its last segment.
        val up = client.call("pull_file", "path" to "/sdcard/../sdcard/a.txt").ok().obj
        assertEquals(downloads.resolve("a.txt").toString(), up["path"]!!.jsonPrimitive.content)

        // A quote in the name stays one shell word, and the name on disk is the last segment.
        val q = client.call("pull_file", "path" to "/sdcard/$quote").ok().obj
        // Windows names can't hold `"`; hostFileName swaps it there, as the tool does.
        assertEquals(downloads.resolve(hostFileName(quote)).toString(), q["path"]!!.jsonPrimitive.content)

        // `..` in an app path, a newline, a NUL, a relative path without a package: refused before any shell.
        val before = adb.commands.size
        client.call("pull_file", "path" to "../../etc/passwd", "package" to "com.example.notes").error()
        client.call("pull_file", "path" to "/sdcard/a\n; reboot").error()
        client.call("pull_file", "path" to "/sdcard/a\u0000b").error()
        client.call("pull_file", "path" to "relative.txt").error()
        client.call("pull_file", "path" to "/sdcard/..").error()
        assertTrue(adb.commands.drop(before).none { "reboot" in it || "passwd" in it }, "${adb.commands.drop(before)}")
        assertTrue(adb.pulls.none { "reboot" in it.second })
        // Everything stays in the agent folder.
        downloads.parent.listDirectoryEntries().forEach { assertEquals("agent", it.name) }
        assertTrue(adb.pulls.all { it.third.parent == downloads })
    }

    @Test
    fun smallTextComesBackInline(): Unit = runBlocking {
        val adb = FakeAgentAdb(
            "dumpsys package com.example.notes" to dump("com.example.notes", true),
            "run-as com.example.notes stat" to stat("regular file", 11),
        )
        adb.binary[cat("./shared_prefs/a.xml")] = read("héllo world".toByteArray())
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val r = client.call("pull_file", "path" to "shared_prefs/a.xml", "package" to "com.example.notes").ok().obj
        assertEquals("héllo world", r["text"]!!.jsonPrimitive.content)
        assertEquals(12L, r["size"]!!.jsonPrimitive.long)
    }

    @Test
    fun binaryHasNoText(): Unit = runBlocking {
        val adb = FakeAgentAdb(
            "dumpsys package com.example.notes" to dump("com.example.notes", true),
            "run-as com.example.notes stat" to stat("regular file", 4),
        )
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        for (bytes in listOf(byteArrayOf(0x41, 0, 0x42), byteArrayOf(0xC3.toByte(), 0x28), ByteArray(64 * 1024 + 1) { 0x41 })) {
            adb.binary[cat("./files/blob")] = read(bytes)
            val r = client.call("pull_file", "path" to "files/blob", "package" to "com.example.notes").ok().obj
            assertNull(r["text"], "no text for ${bytes.size} bytes")
            assertEquals(bytes.size.toLong(), r["size"]!!.jsonPrimitive.long)
        }
    }

    @Test
    fun tooBigIsRefused(): Unit = runBlocking {
        val adb = FakeAgentAdb("stat -L -c" to stat("regular file", 200L * 1024 * 1024 + 1))
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val text = client.call("pull_file", "path" to "/sdcard/movie.mp4").error()
        assertEquals("/sdcard/movie.mp4 is 200.0 MB; pull_file copies files up to 200 MB.", text)
        assertTrue(adb.pulls.isEmpty())
        assertFalse(Files.exists(downloads.resolve("movie.mp4")))
    }

    @Test
    fun directoryIsBadArgs(): Unit = runBlocking {
        val adb = FakeAgentAdb("stat -L -c" to stat("directory", 4096))
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val text = client.call("pull_file", "path" to "/sdcard/DCIM").error()
        assertEquals("/sdcard/DCIM is a folder; pull_file copies one file. Call list_dir to see what's in it.", text)
        assertEquals("Bad arguments", h.activity.events.value.last().summary)
        assertTrue(adb.pulls.isEmpty())
    }

    @Test
    fun failedRunAsReadIsAnError(): Unit = runBlocking {
        val adb = FakeAgentAdb(
            "dumpsys package com.example.notes" to dump("com.example.notes", true),
            "run-as com.example.notes stat" to stat("regular file", 5),
        )
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        // A non-zero exit (the file went, or run-as refused), and an answer without the marker (adb cut off).
        for (answer in listOf(read(ByteArray(0), exit = 1), "partial".toByteArray())) {
            adb.binary[cat("./files/notes.txt")] = answer
            val text = client.call("pull_file", "path" to "files/notes.txt", "package" to "com.example.notes").error()
            assertTrue(text.startsWith("Couldn't copy ./files/notes.txt"), text)
            assertFalse(Files.exists(downloads) && downloads.listDirectoryEntries().isNotEmpty(), "no file is left")
        }
    }

    @Test
    fun failedPullLeavesNoFile(): Unit = runBlocking {
        val adb = FakeAgentAdb("stat -L -c" to stat("regular file", 3))
        adb.pullErrors["/sdcard/Download/photo.jpg"] = "adb: error: failed to copy"
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        val text = client.call("pull_file", "path" to "/sdcard/Download/photo.jpg").error()
        assertEquals("Couldn't copy /sdcard/Download/photo.jpg: adb: error: failed to copy", text)
        assertTrue(downloads.listDirectoryEntries().isEmpty(), "${downloads.listDirectoryEntries()}")
    }

    @Test
    fun appPathStartingWithADashIsNotAnOption(): Unit = runBlocking {
        val adb = FakeAgentAdb(
            "dumpsys package com.example.notes" to dump("com.example.notes", true),
            "run-as com.example.notes sh -c" to "__svwr_exit=0\n",
            "run-as com.example.notes stat" to stat("regular file", 2),
        )
        adb.binary[cat("./-rf")] = read("hi".toByteArray())
        val h = harness(adb)
        val client = h.connect(h.start(), "claude-code")
        client.call("list_dir", "path" to "-la", "package" to "com.example.notes").ok()
        assertTrue(adb.commands.last().startsWith("run-as com.example.notes sh -c " + shellQuote(listCommand("./-la"))), adb.commands.last())
        client.call("pull_file", "path" to "-rf", "package" to "com.example.notes").ok()
        assertEquals("run-as com.example.notes stat -L -c '%F|%s' './-rf' 2>&1; echo __svwr_exit=\$?", adb.commands[adb.commands.size - 2])
        assertEquals(cat("./-rf"), adb.commands.last())
        assertEquals("hi", String(downloads.resolve("-rf").readBytes()))
    }
}
