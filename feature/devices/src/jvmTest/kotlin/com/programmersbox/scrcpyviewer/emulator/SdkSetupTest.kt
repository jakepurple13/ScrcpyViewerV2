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

    private fun at(root: Path?) = installFolder(SdkLookup.NotFound("the default", root), OpenPlatform.Mac)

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

    private fun write(root: Path, path: String, text: String = "x") {
        val file = path.split('/').fold(root) { dir, name -> dir.resolve(name) }
        Files.createDirectories(file.parent)
        Files.writeString(file, text)
    }

    @Test
    fun `one folder of Google's makes an SDK`() {
        val revision = "Pkg.Revision=36.0\n"
        val packageXml = """<ns2:repository><localPackage xmlns:a="b" path="%s" obsolete="false"/></ns2:repository>"""
        val proofs = listOf(
            listOf("emulator/source.properties" to revision),
            listOf("emulator/package.xml" to packageXml.format("emulator")),
            // Unpacked by hand, or half deleted.
            listOf("emulator/emulator" to "x", "emulator/emulator-check" to "x"),
            listOf("platform-tools/source.properties" to revision),
            listOf("platform-tools/adb" to "x", "platform-tools/fastboot" to "x"),
            listOf("platforms/android-36/source.properties" to revision),
            listOf("platforms/android-36/android.jar" to "x"),
            listOf("build-tools/36.0.0/source.properties" to revision),
            listOf("cmdline-tools/latest/source.properties" to revision),
            // Where Google's zip puts them.
            listOf("cmdline-tools/source.properties" to revision),
            listOf("tools/source.properties" to revision),
            listOf("system-images/android-36/google_apis/x86_64/system.img" to "x"),
            listOf("licenses/android-sdk-license" to "\n24333f8a63b6825ea9c5514f83c2829b004d1fee"),
            listOf(".scrcpy-vwr/lock" to ""),
        )
        for ((i, files) in proofs.withIndex()) {
            val root = folder("with-$i")
            for ((path, text) in files) write(root, path, text)
            write(root, "notes.txt")
            assertEquals(InstallFolder.Ready(root), at(root), "$files")
        }
    }

    @Test
    fun `a folder of the user's own with one of the names makes no SDK`() {
        val projects = listOf(
            listOf("emulator/src/main.c"),
            listOf("emulator/emulator", "emulator/README.md"),
            listOf("emulator/emulator.exe", "emulator/emulator.c"),
            listOf("emulator/source.properties"),
            // ROS and others have one too.
            listOf("emulator/package.xml"),
            listOf("platform-tools/adb", "platform-tools/flash.sh"),
            listOf("platforms/android/build.gradle", "platforms/ios/App.xcodeproj/project"),
            listOf("build-tools/make.sh"),
            listOf("cmdline-tools/main.py"),
            listOf("tools/lint.sh"),
            listOf("system-images/disk/a/b/notes.txt"),
            listOf("licenses/apache-license", "licenses/MIT.txt"),
        )
        for ((i, files) in projects.withIndex()) {
            val root = folder("code-$i")
            for (path in files) write(root, path, "color=red\n")
            val before = tree()
            assertEquals(InstallFolder.NotAnSdk(root), at(root), "$files")
            assertEquals(before, tree())
        }
    }

    @Test
    fun `a tool's folder with other files in it is named, unless the tool is there`() {
        for ((tool, program) in listOf(EMULATOR to "emulator", PLATFORM_TOOLS to "adb")) {
            val root = sdk().also { Files.walk(it.resolve(tool)).use { s -> s.toList() }.asReversed().forEach(Files::delete) }
            assertEquals(InstallFolder.Ready(root), at(root))
            Files.createDirectories(root.resolve(tool))
            write(root, "$tool/.DS_Store")
            assertEquals(InstallFolder.Ready(root), at(root), "as good as empty")
            write(root, "$tool/main.c")
            assertEquals(InstallFolder.NotAnSdk(root.resolve(tool)), at(root))
            assertNull(missing(root))
            write(root, "$tool/$program")
            assertEquals(InstallFolder.Ready(root), at(root), "nothing has to be installed there")
        }
    }

    @Test
    fun `an emulator that can't be told for Google's is not updated`() {
        val root = sdk()
        Files.delete(root.resolve(EMULATOR).resolve("source.properties"))
        write(root, "emulator/main.c")
        assertNull(missing(root, needed = Revision(37)))
    }

    @Test
    fun `a linked emulator is not updated`() {
        val root = sdk(emulator = null)
        val link = runCatching { Files.createSymbolicLink(root.resolve(EMULATOR), sdk().resolve(EMULATOR)) }
        if (link.isFailure) return
        assertEquals(emptyList(), missing(root, needed = Revision(36)))
        assertNull(missing(root, needed = Revision(37)))
    }

    @Test
    fun `a broken link where a tool goes can't be written`() {
        val root = sdk(emulator = null)
        val link = runCatching { Files.createSymbolicLink(root.resolve(EMULATOR), tmp.resolve("gone")) }.getOrNull() ?: return
        assertEquals(InstallFolder.ReadOnly(link), at(root))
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
        assertEquals(InstallFolder.NotAnSdk(documents), installFolder(SdkLookup.NoEmulator(documents), OpenPlatform.Mac))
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
        val binary = folder("found/emulator").resolve("emulator")
        write(root, "emulator/emulator")
        write(root, "emulator/source.properties", "Pkg.Revision=36.0\n")
        val found = SdkLookup.Found(AndroidSdk(root, binary, null))
        assertEquals(InstallFolder.Ready(root), installFolder(found, OpenPlatform.Mac))
        withPermissions(root, "r-x------") { assertEquals(InstallFolder.ReadOnly(root), installFolder(found, OpenPlatform.Mac)) }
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
        write(sdk, "tools/source.properties", "Pkg.Revision=26\n")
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
        assertEquals(listOf(emulator), missing(root), "starting only takes the program")
        Files.writeString(root.resolve(PLATFORM_TOOLS).resolve("adb"), "")
        write(root, "platform-tools/fastboot")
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
        Files.delete(root.resolve(EMULATOR).resolve("source.properties"))
        write(root, "emulator/emulator-check")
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
