package com.programmersbox.scrcpyviewer.emulator

import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

data class AndroidSdk(val root: Path, val emulator: Path, val emulatorVersion: String?)

sealed interface SdkLookup {
    data class Found(val sdk: AndroidSdk) : SdkLookup

    /** The SDK folder exists but holds no emulator binary. */
    data class NoEmulator(val root: Path) : SdkLookup

    /**
     * No candidate folder exists; [defaultPath] is the platform default, as shown to the user. [root] is that folder, which
     * an install would make: null only on Windows without `LOCALAPPDATA`.
     */
    data class NotFound(val defaultPath: String, val root: Path? = null) : SdkLookup
}

private fun defaultDisplay(os: OpenPlatform) = when (os) {
    OpenPlatform.Mac -> "~/Library/Android/sdk"
    OpenPlatform.Windows -> "%LOCALAPPDATA%\\Android\\Sdk"
    OpenPlatform.Linux -> "~/Android/Sdk"
}

private fun defaultSdk(env: (String) -> String?, home: Path, os: OpenPlatform): Path? = when (os) {
    OpenPlatform.Mac -> home.resolve("Library").resolve("Android").resolve("sdk")
    OpenPlatform.Windows -> env("LOCALAPPDATA")?.let(::asPath)?.resolve("Android")?.resolve("Sdk")
    OpenPlatform.Linux -> home.resolve("Android").resolve("Sdk")
}

private fun asPath(s: String): Path? =
    s.takeIf { it.isNotBlank() }?.let { runCatching { Paths.get(it.trim()) }.getOrNull() }

/**
 * First existing folder of: [override] (the saved setting), `ANDROID_HOME`, `ANDROID_SDK_ROOT`, the platform default.
 * [env], [home] and [os] are injected so tests never read the real machine.
 */
internal fun findSdk(override: String?, env: (String) -> String?, home: Path, os: OpenPlatform): SdkLookup {
    val candidates = listOfNotNull(
        override?.let(::asPath),
        env("ANDROID_HOME")?.let(::asPath),
        env("ANDROID_SDK_ROOT")?.let(::asPath),
        defaultSdk(env, home, os),
    )
    val root = candidates.firstOrNull { Files.isDirectory(it) }
        ?: return SdkLookup.NotFound(defaultDisplay(os), defaultSdk(env, home, os))
    return sdkIn(root, os)?.let { SdkLookup.Found(it) } ?: SdkLookup.NoEmulator(root)
}

/** The SDK in [root], or null when it holds no emulator binary. */
internal fun sdkIn(root: Path, os: OpenPlatform): AndroidSdk? {
    val binary = root.resolve("emulator").resolve(if (os == OpenPlatform.Windows) "emulator.exe" else "emulator")
    return if (Files.isRegularFile(binary)) AndroidSdk(root, binary, emulatorVersion(root)) else null
}

/** `Pkg.Revision` from `<sdk>/emulator/source.properties`; no process is run. */
private fun emulatorVersion(root: Path): String? = runCatching {
    Files.readAllLines(root.resolve("emulator").resolve("source.properties"))
        .firstNotNullOfOrNull { line ->
            line.substringAfter('=', "").takeIf { line.substringBefore('=').trim() == "Pkg.Revision" }?.trim()
        }?.takeIf { it.isNotEmpty() }
}.getOrNull()

/** Where the app creates and lists emulators: the first of [avdHomes]. */
internal fun avdHome(env: (String) -> String?, home: Path): Path = avdHomes(env, home).first()

/**
 * Every folder that the user's emulators can be in, the app's own first. That is `ANDROID_AVD_HOME`, or else the one the
 * emulator takes: the first that is there of `avd` and `.android/avd` in `ANDROID_PREFS_ROOT`, then in `ANDROID_SDK_HOME`,
 * then `~/.android/avd`, or while none is there the first `.android/avd` named. The emulator doesn't know
 * `$ANDROID_USER_HOME/avd`, so that only goes before `~/.android/avd`.
 *
 * The others are where Android Studio, Gradle or an emulator started elsewhere can have some, whatever comes first for them.
 */
internal fun avdHomes(env: (String) -> String?, home: Path): List<Path> {
    fun named(variable: String): Path? = env(variable)?.let(::asPath)
    fun inDotAndroid(folder: Path): Path = folder.resolve(".android").resolve("avd")
    val avdHome = named("ANDROID_AVD_HOME")
    val roots = listOfNotNull(named("ANDROID_PREFS_ROOT"), named("ANDROID_SDK_HOME"))
    val inRoots = roots.flatMap { listOf(it.resolve("avd"), inDotAndroid(it)) }
    val userHome = named("ANDROID_USER_HOME")?.resolve("avd")
    val standard = inDotAndroid(home)
    val own = avdHome
        ?: inRoots.firstOrNull { Files.isDirectory(it) }
        ?: userHome
        ?: standard.takeIf { Files.isDirectory(it) }
        ?: roots.firstOrNull()?.let(::inDotAndroid)
        ?: standard
    val others = listOfNotNull(userHome, standard, named("ANDROID_EMULATOR_HOME")?.resolve("avd")) +
        listOf("HOME", "USER_HOME", "XDG_CONFIG_HOME").mapNotNull(::named).map(::inDotAndroid)
    return (listOf(own) + inRoots + others).distinct()
}
