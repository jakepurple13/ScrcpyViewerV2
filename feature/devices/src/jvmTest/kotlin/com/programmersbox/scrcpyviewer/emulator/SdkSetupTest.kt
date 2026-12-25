package com.programmersbox.scrcpyviewer.emulator

import com.programmersbox.scrcpyviewer.emulator.packages.EMULATOR
import com.programmersbox.scrcpyviewer.emulator.packages.License
import com.programmersbox.scrcpyviewer.emulator.packages.PLATFORM_TOOLS
import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.emulator.packages.Revision
import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SdkSetupTest {
    private val tmp: Path = Files.createTempDirectory("sdk-setup").toRealPath()

    private fun folder(name: String): Path = Files.createDirectories(tmp.resolve(name))

    private fun at(root: Path?) = installFolder(SdkLookup.NotFound("the default", root))

    private fun tree(): List<String> = Files.walk(tmp).use { s -> s.map { tmp.relativize(it).toString() }.sorted().toList() }

    /** Runs [block] with [dir] under [permissions]. Does nothing where the OS can't take them away. */
    private fun withPermissions(dir: Path, permissions: String, block: () -> Unit) {
        if ("posix" !in dir.fileSystem.supportedFileAttributeViews()) return
        val before = Files.getPosixFilePermissions(dir)
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString(permissions))
        try {
            // Root writes and lists whatever the permissions say.
            val ignored = Files.isWritable(dir) && Files.isReadable(dir)
            if (!ignored) block()
        } finally {
            Files.setPosixFilePermissions(dir, before)
        }
    }

    @Test
    fun `one known folder makes an SDK`() {
        val names = listOf(
            "platform-tools", "platforms", "build-tools", "system-images", "cmdline-tools", "tools", "emulator", "licenses",
            ".scrcpy-vwr",
        )
        for (name in names) {
            val root = folder("with-$name")
            Files.createDirectories(root.resolve(name))
            Files.createFile(root.resolve("notes.txt"))
            assertEquals(InstallFolder.Ready(root), at(root), name)
        }
    }

    @Test
    fun `a folder with other things in it is not an SDK`() {
        val documents = folder("Documents")
        Files.createDirectories(documents.resolve("taxes"))
        // A file isn't the SDK's folder of that name, and neither is another spelling.
        Files.createFile(documents.resolve("tools"))
        Files.createDirectories(documents.resolve("Platforms"))
        val before = tree()
        assertEquals(InstallFolder.NotAnSdk(documents), at(documents))
        assertEquals(InstallFolder.NotAnSdk(documents), installFolder(SdkLookup.NoEmulator(documents)))
        assertEquals(before, tree())
    }

    @Test
    fun `an empty folder is ready, whatever the desktop left in it`() {
        val root = folder("empty")
        assertEquals(InstallFolder.Ready(root), at(root))
        for (name in listOf(".DS_Store", "desktop.ini", "Thumbs.db")) Files.createFile(root.resolve(name))
        assertEquals(InstallFolder.Ready(root), at(root))
        Files.createFile(root.resolve(".hidden"))
        assertEquals(InstallFolder.NotAnSdk(root), at(root))
    }

    @Test
    fun `a missing folder is ready and is not made`() {
        val root = tmp.resolve("Android").resolve("Sdk")
        val before = tree()
        assertEquals(InstallFolder.Ready(root), at(root))
        assertEquals(before, tree())
    }

    @Test
    fun `no folder at all is None`() {
        assertEquals(InstallFolder.None, at(null))
    }

    @Test
    fun `a file in the way can't be written`() {
        val file = Files.createFile(tmp.resolve("file"))
        assertEquals(InstallFolder.ReadOnly(file), at(file))
        val under = file.resolve("Android").resolve("Sdk")
        assertEquals(InstallFolder.ReadOnly(under), at(under))
    }

    @Test
    fun `a found SDK is checked for writing`() {
        val root = folder("found")
        val binary = Files.createFile(folder("found/emulator").resolve("emulator"))
        val found = SdkLookup.Found(AndroidSdk(root, binary, null))
        assertEquals(InstallFolder.Ready(root), installFolder(found))
        withPermissions(root, "r-x------") { assertEquals(InstallFolder.ReadOnly(root), installFolder(found)) }
    }

    @Test
    fun `a missing folder under one that can't be written is ReadOnly`() {
        val parent = folder("locked")
        val root = parent.resolve("Android").resolve("Sdk")
        withPermissions(parent, "r-x------") { assertEquals(InstallFolder.ReadOnly(root), at(root)) }
    }

    @Test
    fun `a folder that can't be listed is ReadOnly`() {
        val root = folder("unlisted")
        withPermissions(root, "-wx------") { assertEquals(InstallFolder.ReadOnly(root), at(root)) }
    }

    @Test
    fun `a linked SDK is ready at its real path, and a wrong one is named as chosen`() {
        val sdk = folder("real-sdk")
        Files.createDirectories(sdk.resolve("platforms"))
        val link = runCatching { Files.createSymbolicLink(tmp.resolve("link"), sdk) }.getOrNull() ?: return
        assertEquals(InstallFolder.Ready(sdk), at(link))
        Files.createFile(folder("other").resolve("letter"))
        val wrong = Files.createSymbolicLink(tmp.resolve("wrong-link"), tmp.resolve("other"))
        assertEquals(InstallFolder.NotAnSdk(wrong), at(wrong))
    }

    @Test
    fun `a broken link can't be written`() {
        val link = runCatching { Files.createSymbolicLink(tmp.resolve("broken"), tmp.resolve("gone")) }.getOrNull() ?: return
        assertEquals(InstallFolder.ReadOnly(link), at(link))
        assertTrue(Files.notExists(tmp.resolve("gone")))
    }

    private fun remote(path: String, revision: Revision = Revision(37, 3, 10)) = RemotePackage(
        path, revision, path, License("android-sdk-license", "text"), "https://dl.google.com/$path.zip", 1, "0".repeat(40),
        null, "",
    )

    private val emulator = remote(EMULATOR)
    private val platformTools = remote(PLATFORM_TOOLS, Revision(37))
    private val both = listOf(emulator, platformTools)

    private var sdks = 0

    /** An SDK with platform-tools and an emulator of these revisions, each left out when null. */
    private fun sdk(emulator: String? = "36.0", tools: String? = "36.0", os: OpenPlatform = OpenPlatform.Mac): Path {
        val root = folder("sdk-${sdks++}")
        for ((tool, program, revision) in listOf(Triple(EMULATOR, "emulator", emulator), Triple(PLATFORM_TOOLS, "adb", tools))) {
            if (revision == null) continue
            val dir = Files.createDirectories(root.resolve(tool))
            Files.writeString(dir.resolve(if (os == OpenPlatform.Windows) "$program.exe" else program), "x")
            Files.writeString(dir.resolve("source.properties"), "Pkg.Revision=$revision\n")
        }
        return root
    }

    private fun missing(root: Path, needed: Revision? = null, remote: List<RemotePackage> = both) =
        missingTools(root, remote, needed, OpenPlatform.Mac)

    @Test
    fun `an SDK with both tools needs nothing`() {
        assertEquals(emptyList(), missing(sdk()))
        assertEquals(emptyList(), missing(sdk(), needed = Revision(36)))
        // Never updated for its own sake.
        assertEquals(emptyList(), missing(sdk(emulator = "1.0", tools = "1.0")))
        for (os in OpenPlatform.entries) assertEquals(emptyList(), missingTools(sdk(os = os), both, null, os))
    }

    @Test
    fun `what is missing is added, platform-tools first`() {
        assertEquals(listOf(platformTools), missing(sdk(tools = null)))
        assertEquals(listOf(emulator), missing(sdk(emulator = null)))
        assertEquals(listOf(platformTools, emulator), missing(tmp.resolve("no-sdk-yet")))
        assertEquals(listOf(platformTools, emulator), missing(folder("bare"), needed = Revision(37)))
    }

    @Test
    fun `an incomplete tool is missing`() {
        val root = sdk()
        Files.writeString(root.resolve(EMULATOR).resolve("emulator"), "")
        Files.delete(root.resolve(PLATFORM_TOOLS).resolve("source.properties"))
        assertEquals(listOf(platformTools, emulator), missing(root))
    }

    @Test
    fun `an emulator too old for the version is updated`() {
        assertEquals(listOf(emulator), missing(sdk(), needed = Revision(36, 1)))
        assertEquals(listOf(emulator), missing(sdk(), needed = Revision(37, 3, 10)))
    }

    @Test
    fun `an emulator without a readable revision is old only when one is needed`() {
        val root = sdk(emulator = "new")
        assertEquals(emptyList(), missing(root))
        assertEquals(listOf(emulator), missing(root, needed = Revision(1)))
    }

    @Test
    fun `Google's list has nothing that fits`() {
        assertNull(missing(sdk(), needed = Revision(38)))
        assertNull(missing(sdk(emulator = null), needed = Revision(38)))
        assertNull(missing(sdk(emulator = null), remote = listOf(platformTools)))
        assertNull(missing(sdk(tools = null), remote = listOf(emulator)))
        // What isn't needed isn't looked for.
        assertEquals(listOf(platformTools), missing(sdk(tools = null), needed = Revision(36), remote = listOf(platformTools)))
    }

    @Test
    fun offline() {
        assertEquals(emptyList(), missing(sdk(), remote = emptyList()))
        assertNull(missing(sdk(emulator = null), remote = emptyList()))
        assertNull(missing(sdk(), needed = Revision(37), remote = emptyList()))
    }
}
