package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.adb.ShellResult
import com.programmersbox.scrcpyviewer.database.SuStyle
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhoneSetupTest {
    private val pem = "-----BEGIN CERTIFICATE-----\nMIIB\n-----END CERTIFICATE-----\n"
    private val hash = "1a2b3c4d.0"

    /** `cmd package list packages -U` on the emulator, plus the companion and a WireGuard client. */
    private val allPackages = """
        package:com.android.settings uid:1000
        package:org.chromium.webview_shell uid:10097
        package:com.programmersbox.scrcpyviewer.capture uid:10142
        package:com.wireguard.android uid:10155
        package:com.android.chrome uid:10243,1010243
    """.trimIndent()

    private fun setup(dumpsys: String, log: CommandLog = CommandLog()) = PhoneSetup(
        FakeShell(log) { cmd ->
            when {
                cmd == "dumpsys connectivity" -> ok(dumpsys)
                cmd == "cmd package list packages -U com.programmersbox.scrcpyviewer.capture" ->
                    ok(allPackages.lines().filter { "scrcpyviewer.capture" in it }.joinToString("\n"))
                cmd == "cmd package list packages -U" -> ok(allPackages)
                cmd == "getprop ro.build.version.sdk" -> ok("34")
                else -> null
            }
        },
        "emulator-5554",
    )

    @Test
    fun otherVpnNamesItsPackageByOwnerUid() = runBlocking {
        // Constructed fixture: the spike had no second VPN; same format as SDK 34 (no package after "extra:").
        assertEquals("com.wireguard.android", setup(fixture("connectivity-other-sdk34.txt")).otherVpn())
    }

    @Test
    fun ourVpnOnSdk34IsNotAnotherVpn() = runBlocking {
        assertNull(setup(fixture("connectivity-ours-sdk34.txt")).otherVpn())
    }

    @Test
    fun ourVpnOnSdk36IsNotAnotherVpn() = runBlocking {
        val log = CommandLog()
        val setup = PhoneSetup(
            FakeShell(log) { cmd ->
                when {
                    cmd == "dumpsys connectivity" -> ok(fixture("connectivity-ours-sdk36.txt"))
                    cmd.startsWith("cmd package list packages -U") ->
                        ok("package:com.programmersbox.scrcpyviewer.capture uid:10338")
                    else -> null
                }
            },
            "R5CX12GDWPZ",
        )
        assertNull(setup.otherVpn())
    }

    @Test
    fun noVpnIsNull() = runBlocking {
        assertNull(setup(fixture("connectivity-other-sdk34.txt").lines().filterNot { "VPN CONNECTED" in it }.joinToString("\n")).otherVpn())
    }

    @Test
    fun unknownOwnerUidStillReportsAVpn() = runBlocking {
        val text = fixture("connectivity-other-sdk34.txt").replace("OwnerUid: 10155", "OwnerUid: 10999")
        assertEquals("uid 10999", setup(text).otherVpn())
    }

    @Test
    fun packageUidsMapsEveryUid() = runBlocking {
        val uids = setup("").packageUids()
        assertEquals("org.chromium.webview_shell", uids[10097])
        assertEquals("com.android.chrome", uids[10243])
        assertEquals("com.android.chrome", uids[1010243])
        assertEquals("com.programmersbox.scrcpyviewer.capture", uids[10142])
    }

    @Test
    fun grantVpnSetsTheAppop() = runBlocking {
        val log = CommandLog()
        setup("", log).grantVpn()
        assertEquals(listOf("shell: appops set com.programmersbox.scrcpyviewer.capture ACTIVATE_VPN allow"), log.lines)
    }

    @Test
    fun grantVpnFailureThrows() {
        val setup = PhoneSetup(FakeShell { ShellResult("Unknown package", 255, 0) }, "s")
        assertFailsWith<java.io.IOException> { runBlocking { setup.grantVpn() } }
    }

    @Test
    fun launchStartsTheStartActivity() = runBlocking {
        val log = CommandLog()
        setup("", log).launchCompanion()
        assertEquals(listOf("shell: am start -n com.programmersbox.scrcpyviewer.capture/.StartActivity"), log.lines)
    }

    @Test
    fun api33ScriptMountsOnlyTheSystemFolder() {
        val script = setup("").rootCaScript(pem, hash, sdk = 33)
        assertTrue("mount -t tmpfs tmpfs /system/etc/security/cacerts" in script, script)
        assertTrue(pem.trim() in script, script)
        assertTrue("/system/etc/security/cacerts/$hash" in script, script)
        assertFalse("/apex" in script, script)
        assertFalse("nsenter" in script, script)
    }

    @Test
    fun api34ScriptAlsoBindsConscryptInEveryNamespace() {
        val script = setup("").rootCaScript(pem, hash, sdk = 34)
        assertTrue("mount -t tmpfs tmpfs /system/etc/security/cacerts" in script, script)
        assertTrue("/apex/com.android.conscrypt/cacerts" in script, script)
        assertTrue("pidof zygote" in script && "pidof zygote64" in script, script)
        assertTrue("nsenter --mount=/proc/\$" in script, script)
        assertTrue("mount --bind /system/etc/security/cacerts /apex/com.android.conscrypt/cacerts" in script, script)
        // Children of zygote, not only zygote itself.
        assertTrue("-P" in script, script)
    }

    @Test
    fun scriptsAreIdempotent() {
        val setup = setup("")
        for (sdk in listOf(33, 34)) {
            val install = setup.rootCaScript(pem, hash, sdk)
            // A second install finds the tmpfs and refreshes it rather than stacking another mount.
            assertTrue("grep -q ' /system/etc/security/cacerts tmpfs ' /proc/mounts" in install, install)
            val remove = setup.removeScript(sdk)
            assertTrue("umount /system/etc/security/cacerts" in remove, remove)
            assertTrue("grep -q ' /system/etc/security/cacerts tmpfs ' /proc/mounts" in remove, remove)
        }
        val remove34 = setup.removeScript(34)
        assertTrue("umount /apex/com.android.conscrypt/cacerts" in remove34, remove34)
        assertTrue("nsenter --mount=/proc/\$" in remove34, remove34)
        assertFalse("/apex" in setup.removeScript(33))
    }

    @Test
    fun installRootCaThroughSu() = runBlocking {
        val log = CommandLog()
        setup("", log).installRootCa(pem, hash, SuStyle.DashC)
        assertEquals("shell: getprop ro.build.version.sdk", log.lines[0])
        assertTrue(log.lines[1].startsWith("shell: su -c '"), log.lines[1])
        assertTrue("/apex/com.android.conscrypt/cacerts" in log.lines[1])
    }

    @Test
    fun installRootCaAsAdbRootRunsTheScriptDirectly() = runBlocking {
        val log = CommandLog()
        setup("", log).installRootCa(pem, hash, su = null)
        assertTrue(log.lines[1].startsWith("shell: mkdir"), log.lines[1])
    }

    @Test
    fun removeRootCaWithZeroStyle() = runBlocking {
        val log = CommandLog()
        setup("", log).removeRootCa(SuStyle.Zero)
        assertTrue(log.lines[1].startsWith("shell: su 0 sh -c '"), log.lines[1])
    }

    @Test
    fun failedRootScriptThrows() {
        val setup = PhoneSetup(
            FakeShell { if (it.startsWith("getprop")) ok("34") else ShellResult("mount: Permission denied", 1, 0) },
            "s",
        )
        assertFailsWith<java.io.IOException> { runBlocking { setup.installRootCa(pem, hash, SuStyle.DashC) } }
    }
}
