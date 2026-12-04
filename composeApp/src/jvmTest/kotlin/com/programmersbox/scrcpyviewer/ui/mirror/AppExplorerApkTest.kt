package com.programmersbox.scrcpyviewer.ui.mirror

import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.apps.ApkInfo
import com.programmersbox.scrcpyviewer.apps.ApkProgress
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.apps.DeviceApps
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

private val MAPS = DeviceApp("com.google.android.apps.maps", "Maps", false, "11.140", 1140)

/** Reports [info] and "pulls" by writing [target] once [gate] completes, reporting half the bytes first. */
private class ApkDevice(
    val info: ApkInfo = ApkInfo(listOf("/data/app/x/base.apk"), listOf(1000)),
    var fail: String? = null,
) : DeviceApps(object : AdbClient(adbPath = { error("no adb") }) {}, "SER", { null }, "5.0") {
    val gate = CompletableDeferred<Unit>()
    val targets = mutableListOf<Path>()
    var infoReads = 0

    override suspend fun list(): List<DeviceApp> = listOf(MAPS)

    override suspend fun apkInfo(packageName: String): ApkInfo {
        infoReads++
        return info
    }

    override suspend fun pullApk(info: ApkInfo, target: Path, onProgress: (Long) -> Unit) {
        targets.add(target)
        onProgress(info.totalBytes / 2)
        gate.await()
        fail?.let { throw IOException(it) }
        Files.writeString(target, "apk")
        onProgress(info.totalBytes)
    }
}

class AppExplorerApkTest {
    private val downloads: Path = Files.createTempDirectory("apk-downloads")
    private val picked: Path = Files.createTempDirectory("apk-picked")

    @AfterTest
    fun cleanUp() {
        downloads.toFile().deleteRecursively()
        picked.toFile().deleteRecursively()
    }

    private suspend fun until(what: String, check: () -> Boolean) {
        withTimeout(5_000) { while (!check()) delay(5) }
        assertTrue(check(), what)
    }

    private fun explorer(scope: CoroutineScope, device: DeviceApps, messages: MutableList<String>, folder: Path? = picked) =
        AppExplorer(device, null, scope, notify = { messages += it }, chooseFolder = { folder }, downloads = { downloads })

    @Test
    fun `the card's line keeps one fade key while the count changes`() {
        val info = ApkInfo(listOf("/x/base.apk"), listOf(1000))
        val a = apkLineKey(MAPS, info, ApkSave.Saving(ApkProgress(100, 1000)), null)
        val b = apkLineKey(MAPS, info, ApkSave.Saving(ApkProgress(900, 1000)), null)
        assertEquals(a, b)
        assertTrue(apkLineKey(MAPS, info, null, null) != a, "the name line differs")
        assertEquals("Saving… 1.0 MB of 2.0 MB", savingLine(1_048_576, 2_097_152))
        assertEquals("Saving…", savingLine(0, 0))
    }

    @Test
    fun `the sheet reads the APK size once`() = runBlocking {
        val device = ApkDevice()
        val ex = explorer(this, device, mutableListOf())
        ex.onEvent(AppsEvent.NeedApk(MAPS))
        until("info read") { ex.uiState.apks[MAPS.packageName] != null }
        ex.onEvent(AppsEvent.NeedApk(MAPS))
        delay(20)
        assertEquals(1, device.infoReads)
    }

    @Test
    fun `saving to Downloads shows progress, then the saved file and a message`() = runBlocking {
        val device = ApkDevice()
        val messages = mutableListOf<String>()
        val ex = explorer(this, device, messages)
        ex.onEvent(AppsEvent.SaveApk(MAPS))
        until("half way") { (ex.uiState.apkSaves[MAPS.packageName] as? ApkSave.Saving)?.progress == ApkProgress(500, 1000) }
        // A second click while it runs does nothing.
        ex.onEvent(AppsEvent.SaveApk(MAPS))
        device.gate.complete(Unit)
        until("saved") { ex.uiState.apkSaves[MAPS.packageName] is ApkSave.Saved }
        val saved = assertIs<ApkSave.Saved>(ex.uiState.apkSaves[MAPS.packageName])
        assertEquals(downloads.resolve("Maps 11.140.apk"), saved.path)
        assertEquals(listOf(downloads.resolve("Maps 11.140.apk")), device.targets)
        assertEquals(listOf("Saved Maps 11.140.apk to Downloads"), messages)
    }

    @Test
    fun `a second save of a split app gets a numbered folder`() = runBlocking {
        val device = ApkDevice(ApkInfo(listOf("/x/base.apk", "/x/split_a.apk"), listOf(1, 2)))
        Files.createDirectories(downloads.resolve("Maps 11.140"))
        val ex = explorer(this, device, mutableListOf())
        device.gate.complete(Unit)
        ex.onEvent(AppsEvent.SaveApk(MAPS))
        until("pulled") { device.targets.isNotEmpty() }
        assertEquals(downloads.resolve("Maps 11.140 (2)"), device.targets.single())
    }

    @Test
    fun `Save to saves into the picked folder, and a cancelled pick saves nothing`() = runBlocking {
        val device = ApkDevice()
        device.gate.complete(Unit)
        val messages = mutableListOf<String>()
        val cancelled = explorer(this, device, messages, folder = null)
        cancelled.onEvent(AppsEvent.SaveApk(MAPS, chooseFolder = true))
        delay(20)
        assertNull(cancelled.uiState.apkSaves[MAPS.packageName])
        assertTrue(device.targets.isEmpty())

        val ex = explorer(this, device, messages)
        ex.onEvent(AppsEvent.SaveApk(MAPS, chooseFolder = true))
        until("saved") { ex.uiState.apkSaves[MAPS.packageName] is ApkSave.Saved }
        assertEquals(picked.resolve("Maps 11.140.apk"), device.targets.single())
        assertEquals(listOf("Saved Maps 11.140.apk to $picked"), messages)
    }

    @Test
    fun `a failed save clears its progress and says why`() = runBlocking {
        val device = ApkDevice(fail = "device offline")
        device.gate.complete(Unit)
        val messages = mutableListOf<String>()
        val ex = explorer(this, device, messages)
        ex.onEvent(AppsEvent.SaveApk(MAPS))
        until("message") { messages.isNotEmpty() }
        assertNull(ex.uiState.apkSaves[MAPS.packageName])
        assertEquals(listOf("Could not save the APK of Maps: device offline"), messages)
    }
}
