package com.programmersbox.scrcpyviewer.emulator

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SystemImagesTest {
    private val sdk: Path = Files.createTempDirectory("sdk-images")

    private fun image(
        folder: String,
        tag: String = "google_apis",
        abi: String = "arm64-v8a",
        systemImg: Boolean = true,
        properties: String? = "SystemImage.TagId=$tag\nSystemImage.TagDisplay=Google APIs\n",
    ): Path {
        val dir = Files.createDirectories(sdk.resolve("system-images").resolve(folder).resolve(tag).resolve(abi))
        if (systemImg) Files.write(dir.resolve("system.img"), ByteArray(1))
        if (properties != null) Files.writeString(dir.resolve("source.properties"), properties)
        return dir
    }

    @Test
    fun `api folders`() {
        assertEquals(ApiLevel(37, 2), parseApiFolder("android-37.2"))
        assertEquals(ApiLevel(37), parseApiFolder("android-37.0"))
        assertEquals(ApiLevel(36, extension = 19), parseApiFolder("android-36-ext19"))
        listOf("android-38.0-beta2", "android-CANARY", "android-canary-20261209", "android-Baklava", "junk")
            .forEach { assertNull(parseApiFolder(it), it) }
        assertEquals(
            listOf("37.2", "36.1", "36", "9"),
            listOf(ApiLevel(9), ApiLevel(36), ApiLevel(37, 2), ApiLevel(36, 1)).sortedDescending().map { it.label },
        )
    }

    @Test
    fun `api labels and folder names`() {
        assertEquals("36 ext 19", ApiLevel(36, extension = 19).label)
        assertEquals("android-36", ApiLevel(36).folder)
        assertEquals("android-36.1", ApiLevel(36, 1).folder)
        assertEquals("android-36-ext19", ApiLevel(36, extension = 19).folder)
        assertTrue(ApiLevel(36, extension = 19) > ApiLevel(36))
    }

    @Test
    fun `images are listed newest first and only for this abi`() {
        image("android-34")
        image("android-36.1")
        image("android-37.0")
        image("android-36")
        image("android-35", abi = "x86_64")
        image("android-38.0-beta2")
        val images = installedImages(sdk, "arm64-v8a")
        assertEquals(listOf("37", "36.1", "36", "34"), images.map { it.api.label })
        val newest = images.first()
        assertEquals("system-images/android-37.0/google_apis/arm64-v8a/", newest.sysdir)
        assertEquals("google_apis", newest.tag)
        assertEquals("Google APIs", newest.tagDisplay)
        assertEquals("arm64-v8a", newest.abi)
        assertEquals(sdk.resolve("system-images/android-37.0/google_apis/arm64-v8a"), newest.dir)
        assertEquals(listOf("35"), installedImages(sdk, "x86_64").map { it.api.label })
    }

    @Test
    fun `a folder without system img or source properties is skipped`() {
        image("android-34")
        image("android-35", systemImg = false)
        image("android-36", properties = null)
        assertEquals(listOf("34"), installedImages(sdk, "arm64-v8a").map { it.api.label })
    }

    @Test
    fun `a missing system-images folder lists nothing`() {
        assertEquals(emptyList(), installedImages(sdk, "arm64-v8a"))
    }

    @Test
    fun `titles`() {
        fun title(folder: String, tag: String, display: String = "x") =
            SystemImage(parseApiFolder(folder)!!, tag, display, "arm64-v8a", sdk).title
        assertEquals("Android 14", title("android-34", "google_apis"))
        assertEquals("Android 16", title("android-36.1", "google_apis_playstore"))
        assertEquals("API 99", title("android-99", "google_apis"))
        assertEquals("Wear OS 5", title("android-34", "android-wear", "Wear OS 5"))
        assertEquals("Wear OS", title("android-30", "android-wear", "Android Wear"))
        assertEquals("Android TV 14", title("android-34", "android-tv"))
    }

    @Test
    fun `host abi`() {
        assertEquals("arm64-v8a", hostAbi("aarch64"))
        assertEquals("arm64-v8a", hostAbi("arm64"))
        assertEquals("x86_64", hostAbi("amd64"))
        assertEquals("x86_64", hostAbi("x86_64"))
    }
}
