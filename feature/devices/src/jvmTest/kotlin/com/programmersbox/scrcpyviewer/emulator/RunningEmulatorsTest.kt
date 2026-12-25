package com.programmersbox.scrcpyviewer.emulator

import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RunningEmulatorsTest {
    private val temp = Files.createTempDirectory("running").toRealPath()
    private val sdk = temp.resolve("sdk")

    private fun file(vararg names: String): Path {
        val file = names.fold(temp) { dir, name -> dir.resolve(name) }
        Files.createDirectories(file.parent)
        return Files.writeString(file, "x")
    }

    private fun running(vararg processes: Path, root: Path = sdk) = emulatorsRunningFrom(root) { processes.toList() }

    @Test
    fun `any program inside the emulator folder counts`() {
        val launcher = file("sdk", "emulator", "emulator")
        val engine = file("sdk", "emulator", "qemu", "darwin-aarch64", "qemu-system-aarch64")
        val shell = file("bin", "sh")
        assertTrue(running(launcher))
        assertTrue(running(shell, engine))
        assertFalse(running())
    }

    @Test
    fun `programs elsewhere don't`() {
        file("sdk", "emulator", "emulator")
        assertFalse(running(file("sdk", "platform-tools", "adb")))
        assertFalse(running(file("sdk", "emulator-old", "emulator")))
        assertFalse(running(file("other", "emulator", "emulator")))
        // Its file is gone, so nothing says where it was.
        assertFalse(running(temp.resolve("gone").resolve("emulator")))
    }

    @Test
    fun `an emulator started by a path that isn't whole counts, to be safe`() {
        file("sdk", "emulator", "emulator")
        assertTrue(running(Path.of(".", "emulator")))
        assertTrue(running(Path.of("qemu", "qemu-system-aarch64")))
        assertFalse(running(Path.of(".", "gradlew")))
    }

    @Test
    fun `an SDK without an emulator runs none`() {
        assertFalse(running(file("bin", "sh")))
        assertFalse(running(file("bin", "sh"), root = temp.resolve("missing")))
    }

    @Test
    fun `links are followed on both sides`() {
        val launcher = file("sdk", "emulator", "emulator")
        // Windows without the right to make links.
        val link = runCatching { Files.createSymbolicLink(temp.resolve("link"), sdk) }.getOrNull() ?: return
        assertTrue(running(launcher, root = link))
        assertTrue(running(link.resolve("emulator").resolve("emulator")))
    }

    @Test
    fun `this computer's processes are listed`() {
        val own = Path.of(ProcessHandle.current().info().command().get())
        assertTrue(own in processPaths())
    }
}
