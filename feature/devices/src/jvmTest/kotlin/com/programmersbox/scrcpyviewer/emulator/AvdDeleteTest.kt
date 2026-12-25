package com.programmersbox.scrcpyviewer.emulator

import com.programmersbox.scrcpyviewer.Os
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import kotlin.io.path.name
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AvdDeleteTest {
    private val root: Path = Files.createTempDirectory("avd-delete")
    private val home: Path = Files.createDirectories(root.resolve("avd"))
    private val sdk: Path = Files.createDirectories(root.resolve("sdk"))
    private val sysdir34 = "system-images/android-34/google_apis/arm64-v8a/"

    /** An AVD that has booted, in [home] unless [folder] says otherwise. */
    private fun avd(id: String, sysdir: String = sysdir34, home: Path = this.home, folder: Path = home.resolve("$id.avd")): Path {
        Files.createDirectories(folder.resolve("snapshots").resolve("default_boot"))
        Files.writeString(folder.resolve("snapshots").resolve("default_boot").resolve("ram.bin"), "ram $id")
        Files.writeString(folder.resolve("config.ini"), "avd.ini.displayname=$id\nimage.sysdir.1=$sysdir\n")
        Files.writeString(folder.resolve("userdata-qemu.img"), "data $id")
        Files.writeString(folder.resolve(INSTANCE_LOCK), "")
        ini(id, folder, home)
        return folder
    }

    private fun ini(id: String, folder: Path, home: Path = this.home): Path =
        Files.writeString(home.resolve("$id.ini"), "avd.ini.encoding=UTF-8\npath=$folder\ntarget=android-34\n")

    private fun read(id: String): Avd = readAvds(home).first { it.id == id }

    private fun exists(p: Path) = Files.exists(p, LinkOption.NOFOLLOW_LINKS)

    /** Every path under [dir] with its content: equal snapshots mean nothing changed. */
    private fun snapshot(dir: Path): Map<String, String> = Files.walk(dir).use { s ->
        s.toList().associate { dir.relativize(it).toString() to if (Files.isRegularFile(it)) Files.readString(it) else "-" }
    }

    /** False where symbolic links need rights the test does not have (Windows without developer mode). */
    private fun symlink(link: Path, target: Path): Boolean = try {
        Files.createSymbolicLink(link, target)
        true
    } catch (_: UnsupportedOperationException) {
        false
    } catch (_: IOException) {
        false
    }

    /** [block] is refused with [reason], and nothing under [root] changes. */
    private fun refused(reason: String, block: () -> Unit) {
        val before = snapshot(root)
        val e = assertFailsWith<AvdRefused>(reason) { block() }
        assertTrue(reason in e.message.orEmpty(), "\"${e.message}\" says \"$reason\"")
        assertEquals(before, snapshot(root), "nothing deleted ($reason)")
    }

    private fun failingOn(name: String): (Path) -> Unit =
        { if (it.name == name) throw IOException("$name is in use") else Files.delete(it) }

    // The emulator's files

    @Test
    fun `delete removes the folder and the ini, and nothing else`() {
        avd("Pixel")
        val tablet = avd("Tablet")
        val tabletBefore = snapshot(tablet)
        val iniBefore = Files.readString(home.resolve("Tablet.ini"))
        deleteAvdFiles(read("Pixel"))
        assertEquals(setOf("Tablet.avd", "Tablet.ini"), Files.list(home).use { s -> s.map { it.name }.toList().toSet() })
        assertEquals(tabletBefore, snapshot(tablet))
        assertEquals(iniBefore, Files.readString(home.resolve("Tablet.ini")))
    }

    @Test
    fun `delete refuses a folder without config ini`() {
        val folder = avd("Pixel")
        Files.delete(folder.resolve("config.ini"))
        refused("its folder has no config.ini. Nothing was deleted") { deleteAvdFiles(read("Pixel")) }
        // A folder by that name is not the file.
        Files.createDirectory(folder.resolve("config.ini"))
        refused("its folder has no config.ini") { deleteAvdFiles(read("Pixel")) }
    }

    @Test
    fun `an empty folder left by a failed delete can be deleted`() {
        val folder = Files.createDirectory(home.resolve("Pixel.avd"))
        val ini = ini("Pixel", folder)
        deleteAvdFiles(read("Pixel"))
        assertFalse(exists(folder) || exists(ini))
    }

    @Test
    fun `delete refuses an avd whose ini changed since it was read`() {
        avd("Pixel")
        val moved = avd("Moved", home = Files.createDirectories(root.resolve("elsewhere")))
        val pixel = read("Pixel")
        val reason = "it changed on disk. Nothing was deleted"
        ini("Pixel", moved)
        refused(reason) { deleteAvdFiles(pixel) }
        ini("Pixel", root.resolve("nowhere"))
        refused(reason) { deleteAvdFiles(pixel) }
        Files.writeString(pixel.ini, "target=android-34\n")
        refused(reason) { deleteAvdFiles(pixel) }
        // Not a snapshot: it can't read this one either.
        Files.write(pixel.ini, "path=/avd/caf\u00e9.avd\n".toByteArray(Charsets.ISO_8859_1))
        assertEquals(reason, assertFailsWith<AvdRefused> { deleteAvdFiles(pixel) }.message)
        assertTrue(exists(pixel.dir.resolve("userdata-qemu.img")) && exists(moved.resolve("userdata-qemu.img")) && exists(pixel.ini))
    }

    @Test
    fun `an avd whose ini is gone can still be deleted`() {
        val folder = avd("Pixel")
        val pixel = read("Pixel")
        Files.delete(pixel.ini)
        deleteAvdFiles(pixel)
        assertFalse(exists(folder))
    }

    @Test
    fun `delete refuses while a lock is held`() {
        val folder = avd("Pixel")
        Files.writeString(folder.resolve(PID_LOCK), ProcessHandle.current().pid().toString())
        refused("it's running ($PID_LOCK is held)") { deleteAvdFiles(read("Pixel")) }
        Files.delete(folder.resolve(PID_LOCK))
        FileChannel.open(folder.resolve(INSTANCE_LOCK), StandardOpenOption.WRITE).use { channel ->
            channel.lock().use {
                // Not a snapshot of the whole folder: Windows won't read a locked file.
                val e = assertFailsWith<AvdRefused> { deleteAvdFiles(read("Pixel")) }
                assertEquals("it's running ($INSTANCE_LOCK is held)", e.message)
                assertTrue(exists(folder.resolve("userdata-qemu.img")) && exists(home.resolve("Pixel.ini")))
            }
        }
        deleteAvdFiles(read("Pixel"))
        assertFalse(exists(folder))
    }

    @Test
    fun `a folder that is gone is already gone, and its ini stays`() {
        val folder = avd("Pixel")
        val pixel = read("Pixel")
        folder.toFile().deleteRecursively()
        // It may be on a drive that isn't plugged in.
        refused("it's already gone") { deleteAvdFiles(pixel) }
    }

    @Test
    fun `a link inside the avd is removed, its target kept`() {
        val outside = Files.createDirectories(root.resolve("outside"))
        Files.writeString(outside.resolve("precious.img"), "keep")
        val folder = avd("Pixel")
        if (!symlink(folder.resolve("sdcard.img"), outside.resolve("precious.img"))) return
        assertTrue(symlink(folder.resolve("shared"), outside))
        assertTrue(symlink(folder.resolve("snapshots").resolve("deep"), outside))
        deleteAvdFiles(read("Pixel"))
        assertFalse(exists(folder))
        assertEquals("keep", Files.readString(outside.resolve("precious.img")))
    }

    @Test
    fun `a linked avd folder loses its content and the link`() {
        val real = Files.createDirectories(root.resolve("big-disk").resolve("Pixel"))
        val link = home.resolve("Pixel.avd")
        if (!symlink(link, real)) return
        avd("Pixel", folder = link)
        deleteAvdFiles(read("Pixel"))
        assertFalse(exists(link) || exists(home.resolve("Pixel.ini")))
        assertEquals(listOf(""), snapshot(real).keys.toList(), "the folder it pointed at stays, empty")
    }

    @Test
    fun `config ini and the ini go last`() {
        val folder = avd("Pixel")
        val pixel = read("Pixel")
        val order = mutableListOf<Path>()
        assertFailsWith<IOException> { deleteAvdFiles(pixel, delete = failingOn("userdata-qemu.img")) }
        assertEquals(listOf("Pixel"), readAvds(home).map { it.name })
        deleteAvdFiles(read("Pixel"), delete = { order.add(it); Files.delete(it) })
        assertEquals(listOf("config.ini", "Pixel.avd", "Pixel.ini"), order.takeLast(3).map { it.name })
        assertFalse(exists(folder) || exists(home.resolve("Pixel.ini")))
    }

    @Test
    fun `a delete that fails at any step can be run again`() {
        for (step in listOf("ram.bin", "snapshots", "userdata-qemu.img", INSTANCE_LOCK, "config.ini", "Pixel.avd", "Pixel.ini")) {
            val folder = avd("Pixel")
            assertFailsWith<IOException>(step) { deleteAvdFiles(read("Pixel"), delete = failingOn(step)) }
            assertEquals(listOf("Pixel"), readAvds(home).map { it.id }, "still listed after $step")
            deleteAvdFiles(read("Pixel"))
            assertFalse(exists(folder) || exists(home.resolve("Pixel.ini")), step)
        }
    }

    @Test
    fun `a corrupt ini never deletes a folder that holds more than the avd`() {
        avd("Tablet")
        Files.createDirectories(home.resolve("gradle-managed"))
        val images = Files.createDirectories(sdk.resolve("system-images"))
        val reason = "its .ini names a folder that holds more than this emulator. Nothing was deleted"
        for (folder in listOf(home, home.resolve("gradle-managed"), root, sdk, images)) {
            // Even with a config.ini, which is all that marks an AVD folder.
            Files.writeString(folder.resolve("config.ini"), "hw.lcd.width=1\n")
            ini("Pixel", folder)
            refused(reason) { deleteAvdFiles(read("Pixel"), keep = listOf(sdk, images)) }
            Files.delete(folder.resolve("config.ini"))
        }
        // An empty one is no exception.
        ini("Pixel", images)
        refused(reason) { deleteAvdFiles(read("Pixel"), keep = listOf(sdk, images)) }

        val link = root.resolve("link-to-home")
        if (!symlink(link, home)) return
        Files.writeString(home.resolve("config.ini"), "")
        ini("Pixel", link)
        refused(reason) { deleteAvdFiles(read("Pixel")) }
    }

    @Test
    fun `delete refuses a folder that holds another avd`() {
        val folder = avd("Pixel")
        ini("Copy", folder)
        refused("another emulator uses its folder. Nothing was deleted") { deleteAvdFiles(read("Pixel")) }
        Files.delete(home.resolve("Copy.ini"))
        avd("Managed", home = Files.createDirectories(home.resolve("gradle-managed")), folder = folder.resolve("nested"))
        refused("another emulator uses its folder") { deleteAvdFiles(read("Pixel")) }
    }

    /** `desktop.ini` as Windows writes it: plain text, or UTF-16, which is not valid UTF-8. */
    private val desktopInis = listOf("[.ShellClassInfo]\r\nIconIndex=0\r\n".toByteArray(), "[.ShellClassInfo]\r\nIconIndex=0\r\n".toByteArray(Charsets.UTF_16))

    @Test
    fun `an ini without a path is not an avd`() {
        for (bytes in desktopInis) {
            val folder = avd("Pixel")
            Files.write(home.resolve("desktop.ini"), bytes)
            assertEquals(ImageUse.OnlyThis, imageUse(read("Pixel"), android34, listOf(home)))
            deleteAvdFiles(read("Pixel"))
            assertFalse(exists(folder))
            assertTrue(exists(home.resolve("desktop.ini")))
        }
    }

    @Test
    fun `delete refuses when the other emulators cannot be checked`() {
        avd("Pixel")
        val managed = Files.writeString(home.resolve("gradle-managed"), "not a folder")
        refused("couldn't check the other emulators. Nothing was deleted") { deleteAvdFiles(read("Pixel")) }
        Files.delete(managed)
        val broken = Files.createDirectory(home.resolve("Broken.ini"))
        refused("couldn't read Broken.ini. Nothing was deleted") { deleteAvdFiles(read("Pixel")) }
        Files.delete(broken)
        // It names a folder, but not one we can make out.
        Files.write(home.resolve("Broken.ini"), "path=/avd/caf\u00e9.avd\n".toByteArray(Charsets.ISO_8859_1))
        val e = assertFailsWith<AvdRefused> { deleteAvdFiles(read("Pixel")) }
        assertEquals("couldn't read Broken.ini. Nothing was deleted", e.message)
        assertTrue(exists(home.resolve("Pixel.avd").resolve("userdata-qemu.img")))
    }

    /** Runs a delete in which [late] appears just before [step] is deleted, then one that nothing disturbs. */
    private fun appearsBefore(step: String, folder: Path, late: Path) {
        val config = Files.readString(folder.resolve("config.ini"))
        assertFailsWith<IOException>(step) {
            deleteAvdFiles(read("Pixel"), delete = { if (it.name == step) Files.writeString(late, "late"); Files.delete(it) })
        }
        assertEquals("late", Files.readString(late))
        assertEquals(config, Files.readString(folder.resolve("config.ini")), "still an AVD folder ($step)")
        assertEquals(listOf("Pixel"), readAvds(home).map { it.id }, step)
        deleteAvdFiles(read("Pixel"))
        assertFalse(exists(home.resolve("Pixel.avd")) || exists(home.resolve("Pixel.ini")), step)
    }

    @Test
    fun `a file that appears during a delete leaves it retryable`() {
        for (step in listOf("userdata-qemu.img", "config.ini", "Pixel.avd")) {
            val folder = avd("Pixel")
            appearsBefore(step, folder, folder.resolve("late.log"))
        }
    }

    @Test
    fun `a linked folder keeps its link while something is left in it`() {
        val real = Files.createDirectories(root.resolve("big-disk"))
        val link = home.resolve("Pixel.avd")
        for (step in listOf("userdata-qemu.img", "config.ini")) {
            if (!symlink(link, real)) return
            avd("Pixel", folder = link)
            appearsBefore(step, link, real.resolve("late.log"))
            assertEquals(listOf(""), snapshot(real).keys.toList())
        }
    }

    /** Only Windows has junctions, and they need no rights. */
    private fun junction(link: Path, target: Path) {
        val process = ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString()).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        assertEquals(0, process.waitFor(), output)
    }

    @Test
    fun `a junction inside the avd is removed, its target kept`() {
        if (!Os.isWindows) return
        val outside = Files.createDirectories(root.resolve("outside"))
        Files.writeString(outside.resolve("precious.img"), "keep")
        val folder = avd("Pixel")
        junction(folder.resolve("shared"), outside)
        junction(folder.resolve("snapshots").resolve("deep"), outside)
        deleteAvdFiles(read("Pixel"))
        assertFalse(exists(folder) || exists(home.resolve("Pixel.ini")))
        assertEquals("keep", Files.readString(outside.resolve("precious.img")))
    }

    @Test
    fun `an avd folder that is a junction loses its content and the junction`() {
        if (!Os.isWindows) return
        val disk = Files.createDirectories(root.resolve("big-disk"))
        Files.writeString(disk.resolve("precious.img"), "keep")
        val real = Files.createDirectories(disk.resolve("Pixel"))
        val link = home.resolve("Pixel.avd")
        junction(link, real)
        avd("Pixel", folder = link)
        junction(link.resolve("shared"), disk)
        deleteAvdFiles(read("Pixel"))
        assertFalse(exists(link) || exists(home.resolve("Pixel.ini")))
        assertEquals(listOf(""), snapshot(real).keys.toList(), "the folder it pointed at stays, empty")
        assertEquals("keep", Files.readString(disk.resolve("precious.img")))
    }

    // Who uses an image

    private val android34 by lazy { image("android-34") }

    @Test
    fun `image use is only this for a sole user`() {
        avd("Pixel")
        avd("Tablet", sysdir = "system-images/android-35/google_apis/arm64-v8a/")
        assertEquals(ImageUse.OnlyThis, imageUse(read("Pixel"), android34, listOf(home)))
        // What Gradle keeps beside its devices is not an AVD.
        val managed = Files.createDirectories(home.resolve("gradle-managed"))
        Files.writeString(managed.resolve("dev34_Pixel_6.lock"), "")
        Files.writeString(managed.resolve("active_gradle_devices"), "x")
        assertEquals(ImageUse.OnlyThis, imageUse(read("Pixel"), android34, listOf(home)))
    }

    @Test
    fun `image use is shared however the other avd writes it`() {
        avd("Pixel")
        val pixel = read("Pixel")
        for (
            sysdir in listOf(
                sysdir34,
                "system-images/android-34/google_apis/arm64-v8a",
                "system-images\\android-34\\google_apis\\arm64-v8a\\",
                "/system-images//android-34/google_apis/arm64-v8a/",
                "System-Images/Android-34/google_apis/arm64-v8a/",
                "$sdk/$sysdir34",
            )
        ) {
            avd("Tablet", sysdir)
            assertEquals(ImageUse.Shared, imageUse(pixel, android34, listOf(home)), sysdir)
        }
        // The emulator looks for its images in this one too.
        avd("Tablet", "system-images/android-35/google_apis/arm64-v8a/\nimage.sysdir.2=$sysdir34")
        assertEquals(ImageUse.Shared, imageUse(pixel, android34, listOf(home)))
    }

    @Test
    fun `image use sees a path after a byte order mark`() {
        avd("Pixel")
        val tablet = avd("Tablet")
        Files.writeString(home.resolve("Tablet.ini"), "\uFEFFpath=$tablet\n")
        assertEquals(ImageUse.Shared, imageUse(read("Pixel"), android34, listOf(home)))
    }

    @Test
    fun `image use counts gradle managed devices`() {
        avd("Pixel")
        avd("dev34_Pixel_6", home = Files.createDirectories(home.resolve("gradle-managed")))
        assertEquals(ImageUse.Shared, imageUse(read("Pixel"), android34, listOf(home)))
    }

    @Test
    fun `image use is unknown when any avd cannot be read`() {
        avd("Pixel")
        val pixel = read("Pixel")
        val managed = Files.createDirectories(home.resolve("gradle-managed"))
        for (where in listOf(home, managed)) {
            fun unknown(why: String) {
                assertEquals(ImageUse.Unknown, imageUse(pixel, android34, listOf(home)), "$why in ${where.name}")
            }

            val other = avd("Other", "system-images/android-35/google_apis/arm64-v8a/", where)
            assertEquals(ImageUse.OnlyThis, imageUse(pixel, android34, listOf(home)))
            Files.write(other.resolve("config.ini"), byteArrayOf(0x61, 0xFF.toByte(), 0xFE.toByte()))
            unknown("a config.ini that is not text")
            Files.writeString(other.resolve("config.ini"), "avd.ini.displayname=Other\n")
            unknown("no sysdir")
            Files.writeString(other.resolve("config.ini"), "image.sysdir.1=system-images/x/../android-34/google_apis/arm64-v8a\n")
            // Windows leaves out "x\.." without looking for x, so there it is android-34. Either way that is kept.
            assertNotEquals(ImageUse.OnlyThis, imageUse(pixel, android34, listOf(home)), "a sysdir with .. in ${where.name}")
            Files.delete(other.resolve("config.ini"))
            unknown("no config.ini")
            other.toFile().deleteRecursively()
            unknown("no folder")
            Files.delete(where.resolve("Other.ini"))
            // A folder by that name fails to read on every OS.
            Files.createDirectory(where.resolve("Other.ini"))
            unknown("an .ini that can't be read")
            Files.delete(where.resolve("Other.ini"))
        }
        assertEquals(ImageUse.OnlyThis, imageUse(pixel, android34, listOf(home)))
        assertEquals(ImageUse.Unknown, imageUse(pixel, android34, listOf(root.resolve("no such home"))))
    }

    @Test
    fun `image users are the names of the avds on it, however they write it`() {
        val image = image("android-34")
        avd("b")
        avd("C", sysdir = "$sdk\\${sysdir34.uppercase().replace('/', '\\')}")
        avd("other", sysdir = "system-images/android-35/google_apis/arm64-v8a/\nimage.sysdir.2=$sysdir34")
        avd("Tablet", sysdir = "system-images/android-35/google_apis/arm64-v8a/")
        // A second one with the same name, and one without any.
        Files.writeString(avd("b2").resolve("config.ini"), "avd.ini.displayname=b\nimage.sysdir.1=$sysdir34\n")
        Files.writeString(avd("a_id").resolve("config.ini"), "image.sysdir.1=$sysdir34\n")
        assertEquals(listOf("a_id", "b", "C", "other"), imageUsers(image, listOf(home)))
        assertEquals(emptyList(), imageUsers(image("android-36"), listOf(home)))
    }

    @Test
    fun `image users count gradle managed devices`() {
        avd("dev34_Pixel_6", home = Files.createDirectories(home.resolve("gradle-managed")))
        assertEquals(listOf("dev34_Pixel_6"), imageUsers(image("android-34"), listOf(home)))
    }

    @Test
    fun `image users are unknown when any avd cannot be read`() {
        val image = image("android-34")
        avd("Pixel")
        val managed = Files.createDirectories(home.resolve("gradle-managed"))
        for (where in listOf(home, managed)) {
            ini("Broken", root.resolve("nowhere"), where)
            assertEquals(null, imageUsers(image, listOf(home)), where.name)
            Files.delete(where.resolve("Broken.ini"))
        }
        assertEquals(listOf("Pixel"), imageUsers(image, listOf(home)))
        assertEquals(null, imageUsers(image, listOf(root.resolve("no such home"))))
    }

    @Test
    fun `an avd in another home counts, and a home that isn't there changes nothing`() {
        val other = Files.createDirectories(root.resolve("studio").resolve("avd"))
        val homes = listOf(home, root.resolve("no such home"), other)
        avd("Pixel")
        assertEquals(ImageUse.OnlyThis, imageUse(read("Pixel"), android34, homes))
        assertEquals(listOf("Pixel"), imageUsers(android34, homes))
        avd("Studio", home = other)
        assertEquals(ImageUse.Shared, imageUse(read("Pixel"), android34, homes))
        assertEquals(listOf("Pixel", "Studio"), imageUsers(android34, homes))
        // The app's own is the first.
        assertEquals(null, imageUsers(android34, listOf(root.resolve("no such home"), home)))
    }

    @Test
    fun `another home that can't be read leaves it unknown`() {
        avd("Pixel")
        // Fails to be listed on every OS.
        val file = Files.writeString(root.resolve("a file"), "")
        assertEquals(ImageUse.Unknown, imageUse(read("Pixel"), android34, listOf(home, file)))
        assertEquals(null, imageUsers(android34, listOf(home, file)))
        val other = Files.createDirectories(root.resolve("studio"))
        ini("Broken", root.resolve("nowhere"), other)
        assertEquals(null, imageUsers(android34, listOf(home, other)))
        // As one on a disk that isn't there now.
        val gone = root.resolve("gone")
        if (symlink(gone, root.resolve("unplugged"))) assertEquals(null, imageUsers(android34, listOf(home, gone)))
    }

    @Test
    fun `a home reached twice counts once`() {
        avd("Pixel")
        val again = home.resolve("..").resolve(home.name)
        assertEquals(ImageUse.OnlyThis, imageUse(read("Pixel"), android34, listOf(home, again)))
        val linked = root.resolve("linked")
        if (!symlink(linked, home)) return
        assertEquals(ImageUse.OnlyThis, imageUse(read("Pixel"), android34, listOf(home, linked)))
        assertEquals(listOf("Pixel"), imageUsers(android34, listOf(linked, home)))
    }

    @Test
    fun `a sysdir that isn't a version's folder could be any`() {
        val images = sdk.resolve("system-images")
        for (
            sysdir in listOf(
                "platforms/android-34/images/", "android-34/google_apis/arm64-v8a/", "system-images/android-34/", "$images",
                "system-images/android-34/google_apis/arm64-v8a/data/", "/elsewhere/images/",
            )
        ) {
            avd("Pixel", sysdir)
            assertEquals(null, imageUsers(android34, listOf(home)), sysdir)
        }
    }

    @Test
    fun `a sysdir that reaches a version through a link uses it`() {
        val android35 = image("android-35")
        val images = sdk.resolve("system-images")
        val outside = root.resolve("Images")
        if (!symlink(outside, images)) return
        assertTrue(symlink(images.resolve("android-90"), images.resolve("android-34")))
        assertTrue(symlink(android34.dir.resolveSibling("linked"), android34.dir))
        assertTrue(symlink(root.resolve("direct"), android34.dir))
        for (
            sysdir in listOf(
                "$outside/android-34/google_apis/arm64-v8a/", "system-images/android-90/google_apis/arm64-v8a/",
                "system-images\\android-34\\google_apis\\linked\\", "${root.resolve("direct")}",
            )
        ) {
            avd("Pixel", sysdir)
            assertEquals(listOf("Pixel"), imageUsers(android34, listOf(home)), sysdir)
            avd("Tablet", sysdir34)
            assertEquals(ImageUse.Shared, imageUse(read("Tablet"), android34, listOf(home)), sysdir)
            Files.delete(home.resolve("Tablet.ini"))
        }
        // One that names a version by link uses no other.
        avd("Pixel", "system-images/android-90/google_apis/arm64-v8a/")
        assertEquals(emptyList(), imageUsers(android35, listOf(home)))
    }

    // The Android version

    private fun image(folder: String, tag: String = "google_apis", sdk: Path = this.sdk): SystemImage {
        val dir = Files.createDirectories(sdk.resolve("system-images").resolve(folder).resolve(tag).resolve("arm64-v8a"))
        fill(dir)
        return SystemImage(ApiLevel(34), tag, "Google APIs", "arm64-v8a", dir)
    }

    private fun fill(dir: Path) {
        Files.createDirectories(dir.resolve("data"))
        listOf("system.img", "source.properties", "package.xml", "data/x").forEach { Files.writeString(dir.resolve(it), it) }
    }

    @Test
    fun `deleting an image takes the folders it leaves empty`() {
        val images = sdk.resolve("system-images")
        val a = image("android-34")
        val b = image("android-34", tag = "google_apis_playstore")
        val c = image("android-35")
        deleteSystemImage(a, sdk)
        assertFalse(exists(a.dir.parent), "the empty tag folder goes")
        assertTrue(exists(b.dir.resolve("system.img")), "the other image of that version stays")
        deleteSystemImage(b, sdk)
        assertFalse(exists(images.resolve("android-34")))
        deleteSystemImage(c, sdk)
        assertEquals(listOf(""), snapshot(images).keys.toList(), "system-images itself stays")
    }

    @Test
    fun `a half deleted image is no longer listed`() {
        val image = image("android-34")
        assertFailsWith<IOException> { deleteSystemImage(image, sdk, delete = failingOn("system.img")) }
        assertTrue(exists(image.dir.resolve("system.img")))
        assertFalse(exists(image.dir.resolve("package.xml")), "nor by Android Studio")
        assertEquals(emptyList(), installedImages(sdk, listOf("arm64-v8a")))
    }

    @Test
    fun `only a system image folder can be deleted`() {
        val good = image("android-34")
        val images = sdk.resolve("system-images")
        val elsewhere = image("android-34", sdk = root.resolve("other-sdk"))
        val reason = "it isn't an Android version of this SDK"
        fill(sdk)
        val deeper = Files.createDirectories(good.dir.resolve("a"))
        val beside = Files.createDirectories(sdk.resolve("platforms/android-34/google_apis/arm64-v8a"))
        for (
            dir in listOf(
                elsewhere.dir, beside, sdk, root, images, images.resolve("android-34"), good.dir.parent, deeper,
                images.resolve("android-34/google_apis/.."), images.resolve("../system-images/android-34/google_apis"),
                images.resolve("android-34/../.."), images.resolve("android-34/google_apis/missing"),
                Path.of("system-images/android-34/google_apis/arm64-v8a"),
            )
        ) {
            refused(reason) { deleteSystemImage(good.copy(dir = dir), sdk) }
        }
        // Something that must stay is inside it.
        refused(reason) { deleteSystemImage(good, sdk, keep = listOf(deeper)) }
    }

    @Test
    fun `an image reached through a link is refused, a linked sdk is fine`() {
        val real = image("android-34")
        val images = sdk.resolve("system-images")
        val reason = "it isn't an Android version of this SDK"
        if (!symlink(images.resolve("android-35"), images.resolve("android-34"))) return
        refused(reason) { deleteSystemImage(real.copy(dir = images.resolve("android-35/google_apis/arm64-v8a")), sdk) }
        assertTrue(symlink(real.dir.resolveSibling("linked"), real.dir))
        refused(reason) { deleteSystemImage(real.copy(dir = real.dir.resolveSibling("linked")), sdk) }
        val sdk2 = Files.createDirectories(root.resolve("sdk2"))
        assertTrue(symlink(sdk2.resolve("system-images"), images))
        refused(reason) {
            deleteSystemImage(real.copy(dir = sdk2.resolve("system-images/android-34/google_apis/arm64-v8a")), sdk2)
        }

        val linkedSdk = root.resolve("linked-sdk")
        assertTrue(symlink(linkedSdk, sdk))
        deleteSystemImage(installedImages(linkedSdk, listOf("arm64-v8a")).first { "android-34" in it.sysdir }, linkedSdk)
        assertFalse(exists(real.dir))
    }

    @Test
    fun `a link inside an image is removed, its target kept`() {
        val image = image("android-34")
        val outside = Files.createDirectories(root.resolve("outside"))
        Files.writeString(outside.resolve("precious.img"), "keep")
        if (!symlink(image.dir.resolve("linked"), outside)) return
        deleteSystemImage(image, sdk)
        assertFalse(exists(image.dir))
        assertEquals("keep", Files.readString(outside.resolve("precious.img")))
    }
}
