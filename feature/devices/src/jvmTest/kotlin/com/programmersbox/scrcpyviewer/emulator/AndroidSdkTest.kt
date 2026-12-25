package com.programmersbox.scrcpyviewer.emulator

import com.programmersbox.scrcpyviewer.ui.common.OpenPlatform
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class AndroidSdkTest {
    private val tmp: Path = Files.createTempDirectory("sdk-test")

    private fun sdk(name: String, withEmulator: Boolean = true, os: OpenPlatform = OpenPlatform.Mac): Path {
        val root = tmp.resolve(name)
        Files.createDirectories(root)
        if (withEmulator) {
            val dir = Files.createDirectories(root.resolve("emulator"))
            Files.createFile(dir.resolve(if (os == OpenPlatform.Windows) "emulator.exe" else "emulator"))
        }
        return root
    }

    private fun env(vararg pairs: Pair<String, String>): (String) -> String? = mapOf(*pairs)::get

    private fun found(r: SdkLookup) = assertIs<SdkLookup.Found>(r).sdk.root

    @Test
    fun `override wins over env`() {
        val a = sdk("a")
        val b = sdk("b")
        val r = findSdk(a.toString(), env("ANDROID_HOME" to b.toString()), tmp, OpenPlatform.Mac)
        assertEquals(a, found(r))
    }

    @Test
    fun `ANDROID_HOME before ANDROID_SDK_ROOT before the platform default`() {
        val home = tmp.resolve("home")
        val def = sdk("home/Library/Android/sdk")
        val h = sdk("h")
        val r = sdk("r")
        val both = env("ANDROID_HOME" to h.toString(), "ANDROID_SDK_ROOT" to r.toString())
        assertEquals(h, found(findSdk(null, both, home, OpenPlatform.Mac)))
        assertEquals(r, found(findSdk(null, env("ANDROID_SDK_ROOT" to r.toString()), home, OpenPlatform.Mac)))
        assertEquals(def, found(findSdk(null, env(), home, OpenPlatform.Mac)))
        // A missing folder is skipped.
        val missing = env("ANDROID_HOME" to tmp.resolve("nope").toString(), "ANDROID_SDK_ROOT" to r.toString())
        assertEquals(r, found(findSdk(null, missing, home, OpenPlatform.Mac)))
        // A blank override is ignored.
        assertEquals(h, found(findSdk("  ", both, home, OpenPlatform.Mac)))
    }

    @Test
    fun `platform defaults per os`() {
        val home = tmp.resolve("h2")
        val linux = sdk("h2/Android/Sdk", os = OpenPlatform.Linux)
        assertEquals(linux, found(findSdk(null, env(), home, OpenPlatform.Linux)))
        val local = tmp.resolve("local")
        val win = sdk("local/Android/Sdk", os = OpenPlatform.Windows)
        val r = findSdk(null, env("LOCALAPPDATA" to local.toString()), home, OpenPlatform.Windows)
        val found = assertIs<SdkLookup.Found>(r).sdk
        assertEquals(win, found.root)
        assertEquals(win.resolve("emulator").resolve("emulator.exe"), found.emulator)
    }

    @Test
    fun `nothing found reports the default path`() {
        val home = tmp.resolve("empty-home")
        assertEquals(
            SdkLookup.NotFound("~/Library/Android/sdk", home.resolve("Library").resolve("Android").resolve("sdk")),
            findSdk(null, env(), home, OpenPlatform.Mac),
        )
        assertEquals(
            SdkLookup.NotFound("~/Android/Sdk", home.resolve("Android").resolve("Sdk")),
            findSdk(null, env(), home, OpenPlatform.Linux),
        )
        val local = tmp.resolve("no-local")
        assertEquals(
            SdkLookup.NotFound("%LOCALAPPDATA%\\Android\\Sdk", local.resolve("Android").resolve("Sdk")),
            findSdk(null, env("LOCALAPPDATA" to local.toString()), home, OpenPlatform.Windows),
        )
        // Without LOCALAPPDATA there is nowhere to install.
        assertEquals(
            SdkLookup.NotFound("%LOCALAPPDATA%\\Android\\Sdk", null),
            findSdk(null, env(), home, OpenPlatform.Windows),
        )
    }

    @Test
    fun `sdk without emulator folder is NoEmulator`() {
        val root = sdk("bare", withEmulator = false)
        val r = findSdk(root.toString(), env(), tmp, OpenPlatform.Mac)
        assertEquals(SdkLookup.NoEmulator(root), r)
    }

    @Test
    fun `emulator version from source properties`() {
        val root = sdk("versioned")
        Files.writeString(
            root.resolve("emulator").resolve("source.properties"),
            "Pkg.Desc=Android Emulator\nPkg.UserSrc=false\nPkg.Revision=37.3.9\n",
        )
        val withVersion = assertIs<SdkLookup.Found>(findSdk(root.toString(), env(), tmp, OpenPlatform.Mac))
        assertEquals("37.3.9", withVersion.sdk.emulatorVersion)
        val plain = sdk("unversioned")
        val without = assertIs<SdkLookup.Found>(findSdk(plain.toString(), env(), tmp, OpenPlatform.Mac))
        assertNull(without.sdk.emulatorVersion)
    }

    @Test
    fun `avd home from env or default`() {
        val home = tmp.resolve("userhome")
        val avds = tmp.resolve("avds")
        assertEquals(avds, avdHome(env("ANDROID_AVD_HOME" to avds.toString(), "ANDROID_USER_HOME" to "x"), home))
        val user = tmp.resolve("user")
        assertEquals(user.resolve("avd"), avdHome(env("ANDROID_USER_HOME" to user.toString()), home))
        assertEquals(home.resolve(".android").resolve("avd"), avdHome(env(), home))
    }

    @Test
    fun `the avd home is where the emulator looks when older variables are set`() {
        val home = tmp.resolve("userhome")
        val standard = home.resolve(".android").resolve("avd")
        val prefs = tmp.resolve("prefs")
        val sdkHome = tmp.resolve("sdk-home")
        val inPrefs = prefs.resolve(".android").resolve("avd")
        val inSdkHome = sdkHome.resolve(".android").resolve("avd")
        val both = arrayOf("ANDROID_PREFS_ROOT" to "$prefs", "ANDROID_SDK_HOME" to "$sdkHome")
        // While no folder is there, the first one named.
        assertEquals(inPrefs, avdHome(env(*both), home))
        assertEquals(inSdkHome, avdHome(env("ANDROID_SDK_HOME" to "$sdkHome"), home))
        // Otherwise the first that is there, the standard one last.
        Files.createDirectories(standard)
        assertEquals(standard, avdHome(env(*both), home))
        Files.createDirectories(inSdkHome)
        assertEquals(inSdkHome, avdHome(env(*both), home))
        Files.createDirectories(inPrefs)
        assertEquals(inPrefs, avdHome(env(*both), home))
        // The emulator also takes one without ".android" in between, and that one first.
        val direct = Files.createDirectories(prefs.resolve("avd"))
        assertEquals(direct, avdHome(env(*both), home))
        // It doesn't know ANDROID_USER_HOME, and ANDROID_AVD_HOME goes before all of them.
        val user = tmp.resolve("user")
        assertEquals(direct, avdHome(env(*both, "ANDROID_USER_HOME" to "$user"), home))
        assertEquals(tmp.resolve("avds"), avdHome(env(*both, "ANDROID_AVD_HOME" to "${tmp.resolve("avds")}"), home))
        assertEquals(user.resolve("avd"), avdHome(env("ANDROID_USER_HOME" to "$user"), home))
    }

    @Test
    fun `avd homes are all that a variable names and the standard one, the app's own first`() {
        val home = tmp.resolve("userhome")
        val names = listOf(
            "ANDROID_AVD_HOME", "ANDROID_PREFS_ROOT", "ANDROID_SDK_HOME", "ANDROID_USER_HOME", "ANDROID_EMULATOR_HOME", "HOME", "USER_HOME",
            "XDG_CONFIG_HOME",
        )
        val homes = avdHomes(env(*names.map { it to "${tmp.resolve(it)}" }.toTypedArray()), home)
        fun dot(name: String) = tmp.resolve(name).resolve(".android").resolve("avd")
        assertEquals(tmp.resolve("ANDROID_AVD_HOME"), homes.first())
        assertEquals(
            setOf(
                tmp.resolve("ANDROID_AVD_HOME"),
                tmp.resolve("ANDROID_PREFS_ROOT").resolve("avd"), dot("ANDROID_PREFS_ROOT"),
                tmp.resolve("ANDROID_SDK_HOME").resolve("avd"), dot("ANDROID_SDK_HOME"),
                tmp.resolve("ANDROID_USER_HOME").resolve("avd"), tmp.resolve("ANDROID_EMULATOR_HOME").resolve("avd"),
                dot("HOME"), dot("USER_HOME"), dot("XDG_CONFIG_HOME"), home.resolve(".android").resolve("avd"),
            ),
            homes.toSet(),
        )
        assertEquals(homes.distinct(), homes)
        assertEquals(listOf(home.resolve(".android").resolve("avd")), avdHomes(env("ANDROID_USER_HOME" to " "), home))
    }

    @Test
    fun `the SDK in a folder is there once its emulator is`() {
        val root = sdk("later", withEmulator = false)
        assertNull(sdkIn(root, OpenPlatform.Mac))
        sdk("later")
        assertEquals(AndroidSdk(root, root.resolve("emulator").resolve("emulator"), null), sdkIn(root, OpenPlatform.Mac))
    }
}
