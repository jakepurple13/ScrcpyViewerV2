package com.programmersbox.scrcpyviewer.inspect

import com.programmersbox.scrcpyviewer.Os
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class UiAutomatorSourceTest {
    /** Runs the real dump command in a local `sh`, with a fake `uiautomator` that prints [say] and writes no file. */
    private fun shellWithFakeUiautomator(say: String): suspend (String, String) -> String {
        val bin = Files.createTempDirectory("fake-uia")
        val script = bin.resolve("uiautomator")
        Files.writeString(script, "#!/bin/sh\necho \"$say\"\n")
        Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwxr-xr-x"))
        val phoneTmp = Files.createTempDirectory("fake-tmp")
        return { _, cmd ->
            // The phone's /data/local/tmp, here.
            val p = ProcessBuilder("sh", "-c", cmd.replace("/data/local/tmp", phoneTmp.toString())).redirectErrorStream(true)
                .also { it.environment()["PATH"] = "$bin:" + System.getenv("PATH") }.start()
            p.inputStream.bufferedReader().readText().also { p.waitFor() }
        }
    }

    @Test
    fun dumpErrorLineIsTheReason() {
        if (Os.isWindows) return // no sh
        val line = "ERROR: null root node returned by UiTestAutomationBridge."
        val e = assertFailsWith<TreeReadException> {
            runBlocking { UiAutomatorSource(shellWithFakeUiautomator(line)).read("s") }
        }
        assertEquals(line, e.reason)
    }
}
