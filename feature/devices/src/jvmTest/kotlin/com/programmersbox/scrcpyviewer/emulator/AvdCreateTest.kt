package com.programmersbox.scrcpyviewer.emulator

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.name
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class AvdCreateTest {
    private val root: Path = Files.createTempDirectory("avd-create")
    private val home: Path = Files.createDirectories(root.resolve("avd"))

    private fun device(id: String) = deviceProfiles.single { it.id == id }

    private fun image(folder: String = "android-37.0", tag: String = "google_apis", abi: String = "arm64-v8a") =
        SystemImage(
            parseApiFolder(folder)!!, tag, "Google APIs", abi,
            root.resolve("sdk").resolve("system-images").resolve(folder).resolve(tag).resolve(abi),
        )

    private fun new(name: String = "X", deviceId: String = "pixel_9", image: SystemImage = image()) =
        NewAvd(name, device(deviceId), image)

    private fun names(dir: Path): List<String> = Files.list(dir).use { s -> s.map { it.name }.toList() }.sorted()

    @Test
    fun `ids are safe and unique`() {
        assertEquals("Pixel_9_Android_17", avdIdFor("Pixel 9 Android 17", emptySet()))
        assertEquals("Pixel_9_2", avdIdFor("Pixel 9", setOf("pixel_9")))
        assertEquals("Pixel_9_3", avdIdFor("Pixel 9", setOf("Pixel_9", "PIXEL_9_2")))
        assertEquals("Emulator", avdIdFor("テスト", emptySet()))
        assertEquals("Emulator", avdIdFor("///", emptySet()))
        assertEquals("CON_2", avdIdFor("CON", emptySet()))
        assertEquals("nul_backup", avdIdFor("nul.backup", emptySet()))
        assertEquals("Emulator", avdIdFor("..", emptySet()))
    }

    @Test
    fun `a very long name still gets a usable id`() {
        val name = "x".repeat(300)
        val created = createAvd(new(name), home)
        assertEquals("x".repeat(64), created.id)
        assertEquals(name, created.name)
    }

    @Test
    fun `a created emulator keeps its device's kind`() {
        deviceProfiles.filter { it.kind == AvdKind.Phone || it.kind == AvdKind.Tablet }
            .forEach { assertEquals(it.kind, createAvd(new(it.id, it.id), home).kind, it.id) }
    }

    @Test
    fun `only a round device gets a boot prop`() {
        for (device in deviceProfiles) {
            val prop = createAvd(new(device.id, device.id), home).dir.resolve("boot.prop")
            if (device.id in setOf("wearos_large_round", "wearos_small_round")) {
                assertEquals("ro.emulator.circular=true\n", Files.readString(prop), device.id)
            } else {
                assertFalse(Files.exists(prop), device.id)
            }
        }
    }

    @Test
    fun `the ini comes after everything else`() {
        val written = mutableListOf<String>()
        createAvd(new(deviceId = "wearos_large_round"), home) { file, text -> written += file.name; Files.writeString(file, text) }
        assertEquals(listOf("config.ini", "boot.prop", "X.ini"), written)
    }

    @Test
    fun `an avd on an x86 image is x86`() {
        val image = image("android-30", "android-wear", "x86")
        val created = createAvd(new(deviceId = "wearos_large_round", image = image), home)
        val config = parseIni(Files.readString(created.dir.resolve("config.ini")))
        assertEquals("x86", config["abi.type"])
        assertEquals("x86", config["hw.cpu.arch"])
        assertEquals("system-images/android-30/android-wear/x86/", created.sysdir)
    }

    @Test
    fun `a created avd reads back through readAvds`() {
        val image = image("android-36.1", "google_apis_playstore")
        val created = createAvd(new("テスト", "pixel_tablet", image), home, cores = 8)

        assertEquals(listOf(created), readAvds(home))
        assertEquals("Emulator", created.id)
        assertEquals("テスト", created.name)
        assertEquals(AvdKind.Tablet, created.kind)
        assertEquals(36, created.api)
        assertEquals("36.1", created.apiLabel)
        assertEquals("system-images/android-36.1/google_apis_playstore/arm64-v8a/", created.sysdir)
        assertEquals(
            mapOf(
                "avd.ini.encoding" to "UTF-8",
                "path" to home.resolve("Emulator.avd").toAbsolutePath().toString(),
                "path.rel" to "avd/Emulator.avd",
                "target" to "android-36.1",
            ),
            parseIni(Files.readString(home.resolve("Emulator.ini"))),
        )
    }

    @Test
    fun `the target is the image's own folder name`() {
        createAvd(new(image = image("android-37.0")), home)
        assertEquals("android-37.0", parseIni(Files.readString(home.resolve("X.ini")))["target"])
    }

    @Test
    fun `create makes a missing avd home`() {
        val missing = root.resolve("user").resolve("avd")
        createAvd(new(), missing)
        assertEquals(listOf("X.avd", "X.ini"), names(missing))
    }

    @Test
    fun `an existing avd folder is never overwritten`() {
        val leftover = Files.createDirectories(home.resolve("x.avd"))
        Files.writeString(leftover.resolve("config.ini"), "keep=me")

        assertEquals("X_2", createAvd(new(), home).id)

        assertEquals("keep=me", Files.readString(leftover.resolve("config.ini")))
        assertEquals(listOf("config.ini"), names(leftover))
    }

    @Test
    fun `an ini without a folder keeps its id`() {
        Files.writeString(home.resolve("X.ini"), "keep=me")
        assertEquals("X_2", createAvd(new(), home).id)
        assertEquals("keep=me", Files.readString(home.resolve("X.ini")))
    }

    @Test
    fun `a name with a line break is one line in config`() {
        val created = createAvd(new("My\r\nphone\nhw.ramSize=1"), home)
        assertEquals("My phone hw.ramSize=1", created.name)
        assertEquals("2048", parseIni(Files.readString(created.dir.resolve("config.ini")))["hw.ramSize"])
    }

    @Test
    fun `a failed create leaves nothing behind`() {
        assertFailsWith<IOException> {
            createAvd(new(), home) { file, text ->
                if (file.name == "X.ini") throw IOException("disk full")
                Files.writeString(file, text)
            }
        }
        assertEquals(emptyList(), names(home))
    }

    @Test
    fun `a failed create leaves an ini that appeared meanwhile`() {
        assertFailsWith<IOException> {
            createAvd(new(), home) { file, text ->
                Files.writeString(file, text)
                if (file.name == "config.ini") Files.writeString(home.resolve("X.ini"), "keep=me")
            }
        }
        assertEquals(listOf("X.ini"), names(home))
        assertEquals("keep=me", Files.readString(home.resolve("X.ini")))
    }

    @Test
    fun `every kind has a device and ids are unique`() {
        assertEquals(AvdKind.entries.toSet(), deviceProfiles.map { it.kind }.toSet())
        assertEquals(deviceProfiles.size, deviceProfiles.map { it.id }.toSet().size)
    }

    @Test
    fun `config matches the table for pixel_9`() {
        assertEquals(
            """
            AvdId=My_phone
            PlayStore.enabled=false
            abi.type=arm64-v8a
            avd.ini.displayname=My phone
            avd.ini.encoding=UTF-8
            disk.dataPartition.size=6G
            hw.accelerometer=yes
            hw.audioInput=yes
            hw.battery=yes
            hw.cpu.arch=arm64
            hw.cpu.ncore=4
            hw.dPad=no
            hw.device.manufacturer=Google
            hw.device.name=pixel_9
            hw.gps=yes
            hw.gpu.enabled=yes
            hw.gpu.mode=auto
            hw.keyboard=yes
            hw.lcd.density=420
            hw.lcd.height=2424
            hw.lcd.width=1080
            hw.mainKeys=no
            hw.ramSize=2048
            hw.sdCard=no
            image.sysdir.1=system-images/android-37.0/google_apis/arm64-v8a/
            tag.display=Google APIs
            tag.id=google_apis
            vm.heapSize=228
            """.trimIndent() + "\n",
            avdConfig(new("My phone"), "My_phone", cores = 12),
        )
    }

    @Test
    fun `config matches the table for tv_4k`() {
        val image = image("android-34", "google_apis_playstore", "x86_64")
        val config = parseIni(
            avdConfig(NewAvd("TV", device("tv_4k"), image, storageGb = 8, memoryMb = 3072), "TV", cores = 2),
        )
        assertEquals("true", config["PlayStore.enabled"])
        assertEquals("x86_64", config["abi.type"])
        assertEquals("x86_64", config["hw.cpu.arch"])
        assertEquals("2", config["hw.cpu.ncore"])
        assertEquals("8G", config["disk.dataPartition.size"])
        assertEquals("3072", config["hw.ramSize"])
        assertEquals("yes", config["hw.dPad"])
        assertEquals("yes", config["hw.mainKeys"])
        assertEquals("Google", config["hw.device.manufacturer"])
        assertEquals("3840", config["hw.lcd.width"])
        assertEquals("2160", config["hw.lcd.height"])
        assertEquals("640", config["hw.lcd.density"])
        assertEquals("512", config["vm.heapSize"])
        assertFalse(config.values.any { it.isBlank() })
    }
}
