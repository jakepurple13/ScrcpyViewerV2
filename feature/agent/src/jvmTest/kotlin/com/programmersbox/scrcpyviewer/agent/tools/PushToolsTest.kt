package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.mode
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.agent.AgentHarness
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.ChangeMode
import com.programmersbox.scrcpyviewer.agent.call
import com.programmersbox.scrcpyviewer.agent.error
import com.programmersbox.scrcpyviewer.agent.ok
import com.programmersbox.scrcpyviewer.agent.text
import com.programmersbox.scrcpyviewer.agent.withSwitch
import com.programmersbox.scrcpyviewer.files.shellQuote
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetConfirm
import io.modelcontextprotocol.kotlin.sdk.client.Client
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PushToolsTest {
    private var harness: AgentHarness? = null
    private val tmp: Path = Files.createTempDirectory("agent-push")
    private val cache: Path = tmp.resolve("cache")

    /** The user's own files on this computer, apart from the app's folders. */
    private val local: Path = Files.createDirectories(tmp.resolve("local"))

    @AfterTest
    fun tearDown() {
        harness?.close()
        tmp.toFile().deleteRecursively()
    }

    private val device = Device("serial", DeviceState.Device, "device", "Pixel", "p", 1, false)
    private val mirror = FakeAgentMirror(open = mutableSetOf("serial"), modelName = "Galaxy A15")

    private val h get() = harness!!

    private suspend fun client(
        adb: AgentAdb,
        mode: ChangeMode = ChangeMode.Allow,
        switchOn: Boolean = true,
    ): Client {
        val h = AgentHarness(
            PhoneDeps(adb, { listOf(device) }, null, { Path.of("") }, { cache }, { emptyList() }, LogcatBuffers { null }, mirror = mirror, home = { local }),
        ).also { harness = it }
        h.settings = h.settings.mode(mode).withSwitch(AgentSwitch.FilesPush, switchOn)
        val port = h.start()
        h.openWindow()
        return h.connect(port, "claude-code")
    }

    private fun dump(pkg: String, debuggable: Boolean) =
        "Packages:\n  Package [$pkg] (1a2b3c):\n    versionCode=3 minSdk=24 targetSdk=34\n" +
            "    flags=[ ${if (debuggable) "DEBUGGABLE " else ""}HAS_CODE ALLOW_BACKUP ]\n"

    private val missing = "stat: No such file or directory\n__svwr_exit=1\n"
    private val withExit = " 2>&1; echo __svwr_exit=\$?"

    /** Files left in the app's folders (none once a call ends): everything under [tmp] but the user's own files. */
    private fun leftovers(): List<Path> =
        tmp.toFile().walk().filter { it.isFile }.map { it.toPath() }.filterNot { it.startsWith(local) }.toList()

    @Test
    fun pushesContentToDownload(): Unit = runBlocking {
        val adb = FakeAgentAdb("stat " to missing)
        val r = client(adb).call("push_file", "name" to "notes.txt", "content" to "  hello\n").ok()
        val push = adb.pushes.single()
        assertEquals("/sdcard/Download/notes.txt", push.target)
        assertEquals("  hello\n", String(push.bytes), "whitespace is kept")
        // Checked before the gate, and again after it.
        assertEquals(List(2) { "stat -c %F '/sdcard/Download/notes.txt'$withExit" }, adb.commands)
        assertTrue("/sdcard/Download/notes.txt" in r.text && "8 B" in r.text, r.text)
        assertTrue(!r.text.startsWith("Replaced"), r.text)
        assertEquals(emptyList(), leftovers(), "the temp file is deleted")
    }

    @Test
    fun base64ContentIsDecoded(): Unit = runBlocking {
        val adb = FakeAgentAdb("stat " to missing)
        val bytes = byteArrayOf(0, 1, 2, -1, 0x50)
        val b64 = Base64.getEncoder().encodeToString(bytes)
        client(adb).call("push_file", "name" to "blob.bin", "content" to "${b64.take(4)}\n${b64.drop(4)}", "encoding" to "base64").ok()
        assertTrue(bytes.contentEquals(adb.pushes.single().bytes))
    }

    @Test
    fun replacingAnExistingFileSaysSo(): Unit = runBlocking {
        val adb = FakeAgentAdb("stat " to "regular file\n__svwr_exit=0\n")
        val r = client(adb).call("push_file", "name" to "notes.txt", "content" to "hi").ok()
        assertTrue(r.text.startsWith("Replaced /sdcard/Download/notes.txt"), r.text)
        assertEquals(1, adb.pushes.size)
    }

    @Test
    fun aFolderWithTheNameIsRefused(): Unit = runBlocking {
        val adb = FakeAgentAdb("stat " to "directory\n__svwr_exit=0\n")
        val e = client(adb).call("push_file", "name" to "Camera", "content" to "hi").error()
        assertTrue("folder" in e, e)
        assertTrue(adb.pushes.isEmpty())
    }

    @Test
    fun pushesALocalFile(): Unit = runBlocking {
        val photo = local.resolve("photo.jpg").also { it.writeBytes(ByteArray(2048) { 7 }) }
        val adb = FakeAgentAdb("stat " to missing)
        val r = client(adb).call("push_file", "name" to "photo.jpg", "path" to photo.toString()).ok()
        val push = adb.pushes.single()
        assertEquals(photo.toRealPath(), push.local)
        assertEquals("/sdcard/Download/photo.jpg", push.target)
        assertTrue("2.0 KB" in r.text, r.text)
        assertEquals("serial · ~/photo.jpg → photo.jpg · 2.0 KB", h.activity.events.value.last().summary)
        assertTrue(Files.exists(photo), "the user's own file is never deleted")
    }

    @Test
    fun secretFoldersAreRefused(): Unit = runBlocking {
        val ssh = Files.createDirectories(local.resolve(".ssh")).resolve("id_rsa").also { it.writeText("key") }
        val hidden = Files.createDirectories(local.resolve("a").resolve(".hidden")).resolve("x").also { it.writeText("x") }
        val outside = tmp.resolve("outside.txt").also { it.writeText("x") }
        // Library (macOS) and AppData (Windows) hold app secrets: refused in any case.
        val library = Files.createDirectories(local.resolve("library").resolve("Keychains")).resolve("login.db").also { it.writeText("x") }
        val appData = Files.createDirectories(local.resolve("AppData").resolve("Roaming")).resolve("token").also { it.writeText("x") }
        val adb = FakeAgentAdb()
        val c = client(adb, mode = ChangeMode.Ask)
        val msg = "push_file only copies files from your home folder, outside hidden folders. Ask the user to copy that " +
            "file somewhere in their home folder first."
        // `/etc/hosts` isn't absolute on Windows (no drive), so it only joins the list elsewhere.
        val system = listOfNotNull(Path.of("/etc/hosts").takeIf { it.isAbsolute })
        for (p in listOf(ssh, hidden, outside, library, appData) + system) {
            assertEquals(msg, c.call("push_file", "name" to "x.txt", "path" to p.toString()).error(), p.toString())
        }
        assertTrue(adb.pushes.isEmpty() && adb.commands.isEmpty(), "nothing reaches the phone")
        assertNull(h.controller.confirm, "refused before asking")
    }

    @Test
    fun promptShowsTheSourcePath(): Unit = runBlocking {
        val file = Files.createDirectories(local.resolve("Documents")).resolve("a.txt").also { it.writeText("hello") }
        val adb = FakeAgentAdb("stat " to missing)
        val c = client(adb, mode = ChangeMode.Ask)
        val call = h.bg().async { c.call("push_file", "name" to "b.txt", "path" to file.toString()) }
        h.until { h.controller.confirm is NetConfirm.AgentControl }
        assertEquals("copy ~/Documents/a.txt as b.txt to Download", h.onUi { (h.controller.confirm as NetConfirm.AgentControl).verb })
        h.onUi { h.controller.allowAgentControl(h.controller.confirm!!) }
        withTimeout(10_000) { call.await() }.ok()
        assertEquals("serial · ~/Documents/a.txt → b.txt · 5 B", h.activity.events.value.last().summary)
    }

    @Test
    fun fileSwappedWhileAskingIsRefused(): Unit = runBlocking {
        val file = local.resolve("a.txt").also { it.writeText("hello") }
        val secret = Files.createDirectories(local.resolve(".ssh")).resolve("id_rsa").also { it.writeText("key") }
        val adb = FakeAgentAdb("stat " to missing)
        val c = client(adb, mode = ChangeMode.Ask)
        val call = h.bg().async { c.call("push_file", "name" to "a.txt", "path" to file.toString()) }
        h.until { h.controller.confirm is NetConfirm.AgentControl }
        Files.delete(file)
        Files.createSymbolicLink(file, secret)
        h.onUi { h.controller.allowAgentControl(h.controller.confirm!!) }
        val e = withTimeout(10_000) { call.await() }.error()
        assertTrue("link" in e, e)
        assertTrue(adb.pushes.isEmpty())
    }

    @Test
    fun localPathMustBeARegularFile(): Unit = runBlocking {
        val real = local.resolve("real.txt").also { it.writeText("x") }
        val link = Files.createSymbolicLink(local.resolve("link.txt"), real)
        val dir = Files.createDirectories(local.resolve("folder"))
        val adb = FakeAgentAdb()
        val c = client(adb, mode = ChangeMode.Ask)
        for (p in listOf(link.toString(), dir.toString(), local.resolve("nope.txt").toString(), "relative/file.txt")) {
            val e = c.call("push_file", "name" to "x.txt", "path" to p).error()
            assertTrue("path" in e, "$p: $e")
        }
        assertTrue(adb.pushes.isEmpty() && adb.commands.isEmpty())
        assertNull(h.controller.confirm)
    }

    @Test
    fun appFolderViaRunAs(): Unit = runBlocking {
        val adb = FakeAgentAdb(
            "dumpsys package com.example.notes" to dump("com.example.notes", debuggable = true),
            "run-as com.example.notes stat " to missing,
            "chmod 644 " to "__svwr_exit=0\n",
            "run-as com.example.notes sh -c " to "__svwr_exit=0\n",
            "rm -f " to "__svwr_exit=0\n",
        )
        val r = client(adb).call("push_file", "name" to "seed.json", "content" to "{}", "package" to "com.example.notes").ok()
        val push = adb.pushes.single()
        val hop = push.target
        assertTrue(Regex("""/data/local/tmp/svwr_[0-9a-f]{16}""").matches(hop), hop)
        assertEquals(
            listOf(
                // Checked before the gate, and again after it.
                "dumpsys package com.example.notes",
                "run-as com.example.notes stat -c %F './files/seed.json'$withExit",
                "dumpsys package com.example.notes",
                "run-as com.example.notes stat -c %F './files/seed.json'$withExit",
                "chmod 644 '$hop'$withExit",
                "run-as com.example.notes sh -c " + shellQuote("mkdir -p files && cp '$hop' './files/seed.json'") + withExit,
                "rm -f '$hop'$withExit",
            ),
            adb.commands,
        )
        assertTrue("files/seed.json" in r.text && "com.example.notes" in r.text && "2 B" in r.text, r.text)
        assertEquals(emptyList(), leftovers())
    }

    @Test
    fun theHopIsRemovedWhenCopyFails(): Unit = runBlocking {
        val adb = FakeAgentAdb(
            "dumpsys package com.example.notes" to dump("com.example.notes", debuggable = true),
            "run-as com.example.notes stat " to missing,
            "chmod 644 " to "__svwr_exit=0\n",
            "run-as com.example.notes sh -c " to "cp: ./files/seed.json: No space left on device\n__svwr_exit=1\n",
            "rm -f " to "__svwr_exit=0\n",
        )
        val e = client(adb).call("push_file", "name" to "seed.json", "content" to "{}", "package" to "com.example.notes").error()
        assertTrue("No space left" in e, e)
        assertEquals("rm -f '${adb.pushes.single().target}'$withExit", adb.commands.last())
    }

    @Test
    fun theHopIsRemovedWhenThePushFails(): Unit = runBlocking {
        val adb = FakeAgentAdb(
            "dumpsys package com.example.notes" to dump("com.example.notes", debuggable = true),
            "run-as com.example.notes stat " to missing,
            "rm -f " to "__svwr_exit=0\n",
        )
        adb.pushErrors["/data/local/tmp/"] = "no space"
        val e = client(adb).call("push_file", "name" to "seed.json", "content" to "{}", "package" to "com.example.notes").error()
        assertTrue("no space" in e, e)
        assertEquals("rm -f '${adb.pushes.single().target}'$withExit", adb.commands.last())
    }

    @Test
    fun appFolderReplacingSaysSo(): Unit = runBlocking {
        val adb = FakeAgentAdb(
            "dumpsys package com.example.notes" to dump("com.example.notes", debuggable = true),
            "run-as com.example.notes stat " to "regular file\n__svwr_exit=0\n",
            "chmod 644 " to "__svwr_exit=0\n",
            "run-as com.example.notes sh -c " to "__svwr_exit=0\n",
            "rm -f " to "__svwr_exit=0\n",
        )
        val r = client(adb).call("push_file", "name" to "seed.json", "content" to "{}", "package" to "com.example.notes").ok()
        assertTrue(r.text.startsWith("Replaced files/seed.json"), r.text)
    }

    @Test
    fun appThatIsNotDebuggableIsRefused(): Unit = runBlocking {
        val adb = FakeAgentAdb("dumpsys package com.example.shop" to dump("com.example.shop", debuggable = false))
        val r = client(adb).call("push_file", "name" to "seed.json", "content" to "{}", "package" to "com.example.shop")
        assertTrue("debuggable" in r.text, r.text)
        assertTrue(adb.pushes.isEmpty())
    }

    @Test
    fun phoneChecksComeBeforeAsking(): Unit = runBlocking {
        // Not debuggable, or a folder with that name: refused without a prompt.
        val adb = FakeAgentAdb(
            "dumpsys package com.example.shop" to dump("com.example.shop", debuggable = false),
            "stat " to "directory\n__svwr_exit=0\n",
        )
        val c = client(adb, mode = ChangeMode.Ask)
        assertTrue("debuggable" in c.call("push_file", "name" to "seed.json", "content" to "{}", "package" to "com.example.shop").error())
        assertTrue("folder" in c.call("push_file", "name" to "Camera", "content" to "hi").error())
        assertNull(h.controller.confirm, "refused before asking")
        assertTrue(adb.pushes.isEmpty())
    }

    @Test
    fun pushStaysInAllowedFolders(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val c = client(adb, mode = ChangeMode.Ask)
        for (bad in listOf("../x", "a/b", "/etc/hosts", "..", ".", "a\\b", "a\u0000b", "a\nb", "a\rb", "", "x".repeat(256), "photo‮gpj.exe", "a​b.txt")) {
            val e = c.call("push_file", "name" to bad, "content" to "hi").error()
            assertTrue("name" in e, "${bad.take(20)}: $e")
            c.call("push_file", "name" to bad, "content" to "hi", "package" to "com.example.notes").error()
        }
        for (pkg in listOf("com.x; reboot", "notes", "../com.x")) {
            val e = c.call("push_file", "name" to "a.txt", "content" to "hi", "package" to pkg).error()
            assertTrue("package" in e, "$pkg: $e")
        }
        assertTrue(adb.pushes.isEmpty() && adb.commands.isEmpty(), "nothing reaches the phone")
        assertNull(h.controller.confirm, "bad arguments never ask")
    }

    @Test
    fun quotesInTheNameStayOneShellWord(): Unit = runBlocking {
        val name = "it's;reboot`id`\$(id) \"x\".txt"
        val adb = FakeAgentAdb(
            "stat " to missing,
            "dumpsys package com.example.notes" to dump("com.example.notes", debuggable = true),
            "run-as com.example.notes stat " to missing,
            "chmod 644 " to "__svwr_exit=0\n",
            "run-as com.example.notes sh -c " to "__svwr_exit=0\n",
            "rm -f " to "__svwr_exit=0\n",
        )
        val c = client(adb)
        c.call("push_file", "name" to name, "content" to "hi").ok()
        assertEquals("/sdcard/Download/$name", adb.pushes[0].target)
        assertEquals("stat -c %F ${shellQuote("/sdcard/Download/$name")}$withExit", adb.commands[0])
        c.call("push_file", "name" to name, "content" to "hi", "package" to "com.example.notes").ok()
        val hop = adb.pushes[1].target
        assertTrue(hop.startsWith("/data/local/tmp/svwr_"))
        assertTrue(
            "run-as com.example.notes sh -c " + shellQuote("mkdir -p files && cp '$hop' ${shellQuote("./files/$name")}") + withExit
                in adb.commands,
            adb.commands.joinToString("\n"),
        )
        assertTrue(adb.pushes.all { it.target.startsWith("/sdcard/Download/") || it.target.startsWith("/data/local/tmp/svwr_") })
    }

    @Test
    fun tooBigIsRefused(): Unit = runBlocking {
        // The 3 MB cap sits under MCP's 4 MiB message limit, but its base64 doesn't, so the cap is checked directly too.
        val cap = 3 * 1024 * 1024
        assertNull(decodeContent(Base64.getEncoder().encodeToString(ByteArray(cap + 1)), "base64"))
        assertNull(decodeContent("a".repeat(cap + 1), "text"))
        assertEquals(cap, decodeContent(Base64.getEncoder().encodeToString(ByteArray(cap)), "base64")!!.size)
        assertEquals(cap, decodeContent("a".repeat(cap), "text")!!.size)

        val adb = FakeAgentAdb()
        val huge = local.resolve("huge.bin")
        RandomAccessFile(huge.toFile(), "rw").use { it.setLength(200L * 1024 * 1024 + 1) }
        val r = client(adb, mode = ChangeMode.Ask).call("push_file", "name" to "huge.bin", "path" to huge.toString())
        assertTrue("200 MB" in r.text, r.text)
        assertTrue(adb.pushes.isEmpty() && adb.commands.isEmpty())
        assertNull(h.controller.confirm, "a refused size never asks")
        assertEquals(emptyList(), leftovers())
    }

    @Test
    fun badBase64IsBadArgs(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val c = client(adb)
        val e = c.call("push_file", "name" to "a.bin", "content" to "not base64!!", "encoding" to "base64").error()
        assertTrue("base64" in e, e)
        assertTrue("encoding" in c.call("push_file", "name" to "a.bin", "content" to "x", "encoding" to "hex").error())
        val file = local.resolve("a.bin").also { it.writeText("x") }
        assertTrue("encoding" in c.call("push_file", "name" to "a.bin", "path" to file.toString(), "encoding" to "hex").error())
        val both = c.call("push_file", "name" to "a.bin", "content" to "x", "path" to local.toString()).error()
        assertTrue("path" in both && "content" in both, both)
        val neither = c.call("push_file", "name" to "a.bin").error()
        assertTrue("path" in neither && "content" in neither, neither)
        assertTrue(adb.pushes.isEmpty() && adb.commands.isEmpty())
    }

    @Test
    fun switchOffRefuses(): Unit = runBlocking {
        val adb = FakeAgentAdb()
        val r = client(adb, switchOn = false).call("push_file", "name" to "a.txt", "content" to "x")
        assertEquals("\"Copy files to the phone\" is Off in Scrcpy Vwr Settings › AI › Phone. Ask the user to set it to Ask or Allow.", r.text)
        assertTrue(adb.pushes.isEmpty())
    }

    @Test
    fun noLeftoverWhenThePushThrows(): Unit = runBlocking {
        val adb = object : AgentAdb by FakeAgentAdb("stat " to missing) {
            override suspend fun push(serial: String, local: Path, target: String): String? = error("adb died")
        }
        client(adb).call("push_file", "name" to "a.txt", "content" to "x").error()
        assertEquals(emptyList(), leftovers())
    }
}
