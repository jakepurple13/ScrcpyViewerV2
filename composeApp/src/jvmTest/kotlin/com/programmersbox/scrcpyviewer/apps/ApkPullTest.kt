package com.programmersbox.scrcpyviewer.apps

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.ui.mirror.apkFilesToShare
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ApkPullTest {
    private val dir: Path = Files.createTempDirectory("apk-pull-test")

    @AfterTest
    fun cleanUp() {
        dir.toFile().deleteRecursively()
    }

    private fun app(label: String, version: String? = "3.12.0") = DeviceApp("com.gabb.messenger", label, false, version, 312)

    @Test
    fun `pm path lists base first and each path once`() {
        val out = """
            package:/data/app/~~a/com.foo-1/split_config.arm64_v8a.apk
            package:/data/app/~~a/com.foo-1/base.apk
            package:/data/app/~~a/com.foo-1/split_config.en.apk
            package:/data/app/~~a/com.foo-1/base.apk
            WARNING: linker noise
        """.trimIndent()
        assertEquals(
            listOf(
                "/data/app/~~a/com.foo-1/base.apk",
                "/data/app/~~a/com.foo-1/split_config.arm64_v8a.apk",
                "/data/app/~~a/com.foo-1/split_config.en.apk",
            ),
            ApkPaths.parse(out),
        )
    }

    @Test
    fun `stat sizes line up with the paths, 0 where missing`() {
        assertEquals(listOf(100L, 0L, 0L), ApkPaths.sizes("100\nnope\n", 3))
    }

    @Test
    fun `the name is the app's label and version`() {
        assertEquals("Gabb Messenger 3.12.0.apk", apkSaveName(app("Gabb Messenger"), split = false))
        assertEquals("Gabb Messenger 3.12.0", apkSaveName(app("Gabb Messenger"), split = true))
        assertEquals("Maps.apk", apkSaveName(app("Maps", version = null), split = false))
    }

    @Test
    fun `characters a file name can't hold become underscores`() {
        assertEquals("A_B_ C_.apk", apkSaveName(app("A/B: C?", version = null), split = false))
        assertEquals("com.gabb.messenger 1.0_beta", apkSaveName(app("", version = "1.0/beta"), split = true))
    }

    @Test
    fun `a taken name gets a number before the apk, or at the end of a folder`() {
        assertEquals(dir.resolve("Maps 1.0.apk"), freeApkTarget(dir, "Maps 1.0.apk"))
        dir.resolve("Maps 1.0.apk").writeText("x")
        assertEquals(dir.resolve("Maps 1.0 (2).apk"), freeApkTarget(dir, "Maps 1.0.apk"))
        dir.resolve("Maps 1.0").createDirectories()
        dir.resolve("Maps 1.0 (2).part").createDirectories()
        assertEquals(dir.resolve("Maps 1.0 (3)"), freeApkTarget(dir, "Maps 1.0"))
    }

    @Test
    fun `a split folder shares base first`() {
        val folder = dir.resolve("Maps").createDirectories()
        listOf("split_b.apk", "base.apk", "split_a.apk", "notes.txt").forEach { folder.resolve(it).writeText(it) }
        assertEquals(listOf("base.apk", "split_a.apk", "split_b.apk"), apkFilesToShare(folder).map { it.name })
        val single = dir.resolve("one.apk").also { it.writeText("x") }
        assertEquals(listOf(single), apkFilesToShare(single))
    }

    /** `adb pull` that writes the file itself, then runs a real process that exits [exit] (0, or 1 to fail). */
    private class PullAdb(private val failOn: String? = null) : AdbClient(adbPath = { error("no adb") }) {
        val pulled = mutableListOf<String>()

        override fun startProcess(output: Path, vararg args: String): Process {
            val (src, dest) = args.takeLast(2)
            pulled += src
            val fail = src == failOn
            if (!fail) Paths.get(dest).writeText("bytes of $src")
            output.writeText(if (fail) "adb: error: failed to stat remote object '$src'" else "")
            val java = Paths.get(System.getProperty("java.home"), "bin", "java").toString()
            return ProcessBuilder(if (fail) listOf(java, "-no-such-flag") else listOf(java, "-version"))
                .redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
        }
    }

    private fun device(adb: AdbClient) = DeviceApps(adb, "SER", { null }, "5.0")

    @Test
    fun `a single apk lands as the file, with no part left`() = runBlocking {
        val adb = PullAdb()
        val target = dir.resolve("Maps 1.0.apk")
        val seen = mutableListOf<Long>()
        device(adb).pullApk(ApkInfo(listOf("/data/app/x/base.apk"), listOf(15)), target) { seen += it }
        assertEquals("bytes of /data/app/x/base.apk", target.readText())
        assertFalse(dir.resolve("Maps 1.0.apk.part").exists())
        assertEquals(15L, seen.last())
    }

    @Test
    fun `a split app lands as a folder of its files under their device names`() = runBlocking {
        val adb = PullAdb()
        val target = dir.resolve("Maps 1.0")
        val info = ApkInfo(listOf("/data/app/x/base.apk", "/data/app/x/split_config.en.apk"), listOf(10, 5))
        device(adb).pullApk(info, target) {}
        assertEquals(setOf("base.apk", "split_config.en.apk"), target.listDirectoryEntries().map { it.name }.toSet())
        assertFalse(dir.resolve("Maps 1.0.part").exists())
    }

    @Test
    fun `a failed pull says why and leaves nothing behind`() = runBlocking {
        val adb = PullAdb(failOn = "/data/app/x/split_config.en.apk")
        val target = dir.resolve("Maps 1.0")
        val info = ApkInfo(listOf("/data/app/x/base.apk", "/data/app/x/split_config.en.apk"), listOf(10, 5))
        val e = assertFailsWith<IOException> { device(adb).pullApk(info, target) {} }
        assertTrue("failed to stat" in e.message.orEmpty(), e.message)
        assertFalse(target.exists())
        assertFalse(dir.resolve("Maps 1.0.part").exists())
    }
}
