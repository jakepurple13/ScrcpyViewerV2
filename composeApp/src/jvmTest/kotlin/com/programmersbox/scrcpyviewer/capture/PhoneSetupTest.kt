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
                cmd == "cmd package list packages -s" -> ok("package:com.android.settings\npackage:com.android.chrome")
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
        assertEquals(listOf("org.chromium.webview_shell"), uids[10097])
        assertEquals(listOf("com.android.chrome"), uids[10243])
        assertEquals(listOf("com.android.chrome"), uids[1010243])
        assertEquals(listOf("com.programmersbox.scrcpyviewer.capture"), uids[10142])
    }

    /** `cmd package list packages -U` lines from the Galaxy A15 (SM-A156U1): uid 1000 and 10056 are shared. */
    private val samsungPackages = """
        package:com.samsung.oda.service uid:1000
        package:com.android.providers.blockednumber uid:10056
        package:com.programmersbox.mangaworld.debug uid:10330
        package:com.samsung.android.providers.contacts uid:10056
        package:com.google.android.gms uid:10233
        package:com.programmersbox.scrcpyviewer.capture uid:10346
        package:android uid:1000
        package:com.android.chrome uid:10243
        package:com.android.calllogbackup uid:10056
        package:com.android.keychain uid:1000
    """.trimIndent()

    /** `dumpsys package packages | grep -E '^  Package \\[|pkgFlags='` on the same phone; Chrome and GMS are listed twice. */
    private val samsungFlags = """
  Package [com.samsung.oda.service] (1694039):
    pkgFlags=[ SYSTEM HAS_CODE ALLOW_CLEAR_USER_DATA ]
  Package [com.android.providers.blockednumber] (4791496):
    pkgFlags=[ SYSTEM HAS_CODE ALLOW_CLEAR_USER_DATA ALLOW_BACKUP ]
  Package [com.samsung.android.providers.contacts] (7175a58):
    pkgFlags=[ SYSTEM HAS_CODE ALLOW_CLEAR_USER_DATA LARGE_HEAP ]
  Package [com.programmersbox.mangaworld.debug] (b7b124c):
    pkgFlags=[ DEBUGGABLE HAS_CODE ALLOW_CLEAR_USER_DATA ALLOW_BACKUP KILL_AFTER_RESTORE ]
  Package [com.google.android.gms] (875a7e9):
    pkgFlags=[ SYSTEM HAS_CODE ALLOW_CLEAR_USER_DATA UPDATED_SYSTEM_APP ALLOW_BACKUP RESTORE_ANY_VERSION ]
  Package [com.programmersbox.scrcpyviewer.capture] (89e2965):
    pkgFlags=[ HAS_CODE ALLOW_CLEAR_USER_DATA ]
  Package [android] (f9cc507):
    pkgFlags=[ SYSTEM PERSISTENT ALLOW_BACKUP ]
  Package [com.android.chrome] (63ab022):
    pkgFlags=[ SYSTEM HAS_CODE ALLOW_CLEAR_USER_DATA UPDATED_SYSTEM_APP ALLOW_BACKUP KILL_AFTER_RESTORE RESTORE_ANY_VERSION ]
  Package [com.android.calllogbackup] (a8877b1):
    pkgFlags=[ SYSTEM HAS_CODE ALLOW_CLEAR_USER_DATA ALLOW_BACKUP KILL_AFTER_RESTORE ]
  Package [com.android.keychain] (297d57a):
    pkgFlags=[ SYSTEM HAS_CODE ALLOW_CLEAR_USER_DATA ]
  Package [com.google.android.gms] (5a2094d):
    pkgFlags=[ SYSTEM HAS_CODE ALLOW_CLEAR_USER_DATA ALLOW_BACKUP RESTORE_ANY_VERSION ]
  Package [com.android.chrome] (690daf9):
    pkgFlags=[ SYSTEM HAS_CODE ALLOW_CLEAR_USER_DATA ALLOW_BACKUP KILL_AFTER_RESTORE RESTORE_ANY_VERSION ]
"""

    /** `cmd package list packages -s` on the same phone, for the packages above. */
    private val samsungSystem = """
        package:com.samsung.oda.service
        package:com.android.providers.blockednumber
        package:com.samsung.android.providers.contacts
        package:com.google.android.gms
        package:android
        package:com.android.chrome
        package:com.android.calllogbackup
        package:com.android.keychain
    """.trimIndent()

    private fun samsung(log: CommandLog = CommandLog()) = PhoneSetup(
        FakeShell(log) { cmd ->
            when (cmd) {
                "cmd package list packages -U" -> ok(samsungPackages)
                "cmd package list packages -s" -> ok(samsungSystem)
                com.programmersbox.scrcpyviewer.apps.DeviceApps.FLAGS_COMMAND -> ok(samsungFlags)
                else -> null
            }
        },
        "R5CX12GDWPZ",
    )

    @Test
    fun packageUidsKeepsEveryPackageOfASharedUid() = runBlocking {
        val uids = samsung().packageUids()
        assertEquals(listOf("com.samsung.oda.service", "android", "com.android.keychain"), uids[1000])
        assertEquals(
            listOf("com.android.providers.blockednumber", "com.samsung.android.providers.contacts", "com.android.calllogbackup"),
            uids[10056],
        )
        assertEquals(listOf("com.google.android.gms"), uids[10233])
    }

    @Test
    fun installedPackagesListsEveryPackageWithItsUidsAndSystemFlag() = runBlocking {
        val installed = samsung().installedPackages().associateBy { it.name }
        assertEquals(10, installed.size)
        assertEquals(InstalledPackage("com.google.android.gms", listOf(10233), system = true), installed["com.google.android.gms"])
        assertEquals(
            InstalledPackage("com.programmersbox.mangaworld.debug", listOf(10330), system = false, debuggable = true),
            installed["com.programmersbox.mangaworld.debug"],
        )
        assertEquals(InstalledPackage("android", listOf(1000), system = true), installed["android"])
    }

    @Test
    fun installedPackagesMarksDebugBuildsFromPkgFlags() = runBlocking {
        val installed = samsung().installedPackages()
        assertEquals(listOf("com.programmersbox.mangaworld.debug"), installed.filter { it.debuggable }.map { it.name })
    }

    @Test
    fun installedPackagesWithoutFlagsMarksNoneDebuggable() = runBlocking {
        // A phone whose dumpsys answers nothing still lists its packages.
        assertTrue(setup("").installedPackages().none { it.debuggable })
    }

    @Test
    fun installedPackagesKeepsEveryUserUid() = runBlocking {
        val installed = setup("").installedPackages().associateBy { it.name }
        assertEquals(listOf(10243, 1010243), installed.getValue("com.android.chrome").uids)
    }

    @Test
    fun installedPackagesFailsWhenThePhoneListsNone() {
        val setup = PhoneSetup(FakeShell { ShellResult("", 0, 0) }, "s")
        assertFailsWith<java.io.IOException> { runBlocking { setup.installedPackages() } }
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
        assertTrue("mount -t tmpfs scrcpyvwr /system/etc/security/cacerts" in script, script)
        assertTrue(pem.trim() in script, script)
        assertTrue("/system/etc/security/cacerts/$hash" in script, script)
        assertFalse("/apex" in script, script)
        assertFalse("nsenter" in script, script)
    }

    @Test
    fun api34ScriptAlsoBindsConscryptInEveryNamespace() {
        val script = setup("").rootCaScript(pem, hash, sdk = 34)
        assertTrue("mount -t tmpfs scrcpyvwr /system/etc/security/cacerts" in script, script)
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
            assertTrue("grep -q '^scrcpyvwr /system/etc/security/cacerts tmpfs ' /proc/mounts" in install, install)
            val remove = setup.removeScript(sdk)
            assertTrue("umount /system/etc/security/cacerts" in remove, remove)
            assertTrue("grep -q '^scrcpyvwr /system/etc/security/cacerts tmpfs ' /proc/mounts" in remove, remove)
        }
        val remove34 = setup.removeScript(34)
        assertTrue("umount /apex/com.android.conscrypt/cacerts" in remove34, remove34)
        assertTrue("nsenter --mount=/proc/\$" in remove34, remove34)
        assertFalse("/apex" in setup.removeScript(33))
    }

    // ---- the install script, run for real in sh with mount, nsenter and friends stubbed (review I1) ----

    private class ScriptRun(val exit: Int, val log: List<String>, val system: java.io.File)

    /**
     * Runs [PhoneSetup.rootCaScript] in `sh` against folders under a temp dir. [sourceCerts] system certificates are in
     * the source folder; `nsenter` fails when [nsenterWorks] is false; [systemWritable] false makes copying into the
     * mounted folder fail.
     */
    private fun runInstall(sdk: Int, sourceCerts: Int, nsenterWorks: Boolean = true, systemWritable: Boolean = true): ScriptRun {
        org.junit.Assume.assumeTrue("needs a POSIX sh", java.io.File("/bin/sh").canExecute())
        val root = java.nio.file.Files.createTempDirectory("ca-script").toFile()
        val bin = java.io.File(root, "bin").apply { mkdirs() }
        val log = java.io.File(root, "log.txt")
        fun stub(name: String, body: String) = java.io.File(bin, name).apply {
            writeText("#!/bin/sh\necho \"$name \$*\" >> ${log.path}\n$body\n")
            setExecutable(true)
        }
        stub("mount", "exit 0")
        stub("umount", "exit 0")
        stub("chown", "exit 0")
        stub("chcon", "exit 0")
        // Its "already bound?" grep finds nothing; the bind itself works or not.
        stub("nsenter", "case \"\$*\" in *grep*) exit 1;; esac\n" + if (nsenterWorks) "exit 0" else "exit 1")
        stub("pidof", "echo 100")
        stub("ps", "echo PID")
        val system = java.io.File(root, "system").apply { mkdirs() }
        val apex = java.io.File(root, "apex").apply { mkdirs() }
        val source = if (sdk >= 34) apex else system
        repeat(sourceCerts) { java.io.File(source, "cert$it.0").writeText("cert $it") }
        if (!systemWritable) system.setWritable(false)
        val paths = PhoneSetup.CaPaths(system = system.path, apex = apex.path, stage = java.io.File(root, "stage").path)
        val script = setup("").rootCaScript(pem, hash, sdk, paths)
        val process = ProcessBuilder("/bin/sh", "-c", script).redirectErrorStream(true)
            .also { it.environment()["PATH"] = bin.path + ":" + System.getenv("PATH") }.start()
        process.inputStream.readAllBytes()
        val exit = process.waitFor()
        system.setWritable(true)
        return ScriptRun(exit, if (log.exists()) log.readLines() else emptyList(), system)
    }

    @Test
    fun installCopiesTheSystemCertsThenAddsOurs() {
        val run = runInstall(sdk = 33, sourceCerts = 3)
        assertEquals(0, run.exit, run.log.toString())
        assertEquals(4, run.system.list()!!.size)
        assertTrue(java.io.File(run.system, hash).isFile)
    }

    @Test
    fun aFailedCopyOfTheSystemCertsMountsNothing() {
        // With nothing to copy (full /data, an SELinux denial), mounting would leave the phone trusting only our CA.
        val run = runInstall(sdk = 33, sourceCerts = 0)
        assertTrue(run.exit != 0, "fails")
        assertTrue(run.log.none { it.startsWith("mount ") }, run.log.toString())
    }

    @Test
    fun aFailedCopyIntoTheMountUnmountsIt() {
        val run = runInstall(sdk = 33, sourceCerts = 3, systemWritable = false)
        assertTrue(run.exit != 0, "fails")
        assertTrue(run.log.any { it.startsWith("umount ") && it.endsWith(run.system.path) }, run.log.toString())
    }

    @Test
    fun api34FailsAndUndoesWhenZygoteDidNotGetTheCa() {
        val run = runInstall(sdk = 34, sourceCerts = 3, nsenterWorks = false)
        assertTrue(run.exit != 0, "fails: ${run.log}")
        assertTrue(run.log.any { it.startsWith("umount ") && it.endsWith(run.system.path) }, run.log.toString())
    }

    @Test
    fun api34SucceedsWhenTheBindsWork() {
        val run = runInstall(sdk = 34, sourceCerts = 3)
        assertEquals(0, run.exit, run.log.toString())
        assertTrue(run.log.any { it.startsWith("nsenter ") && "mount --bind" in it }, run.log.toString())
    }

    private class RemoveRun(val exit: Int, val unmounted: List<String>, val stageKept: Boolean)

    /**
     * Runs [PhoneSetup.removeScript] (API 33) in `sh` against a fake mount table [mounts] (top mount last) and a
     * system folder holding [mounted] files. `umount` drops the top mount's line. [staged] files are in the stage.
     */
    private fun runRemove(
        mounts: String,
        mounted: Map<String, String> = emptyMap(),
        staged: Map<String, String> = emptyMap(),
        under: Map<String, String> = emptyMap(),
    ): RemoveRun {
        org.junit.Assume.assumeTrue("needs a POSIX sh", java.io.File("/bin/sh").canExecute())
        val root = java.nio.file.Files.createTempDirectory("ca-remove").toFile()
        val bin = java.io.File(root, "bin").apply { mkdirs() }
        val log = java.io.File(root, "log.txt")
        val system = java.io.File(root, "system").apply { mkdirs() }
        val table = java.io.File(root, "mounts").apply { writeText(mounts.replace(" SYS ", " ${system.path} ")) }
        mounted.forEach { (name, text) -> java.io.File(system, name).writeText(text) }
        val stage = java.io.File(root, "stage").apply { mkdirs() }
        staged.forEach { (name, text) -> java.io.File(stage, name).writeText(text) }
        val below = java.io.File(root, "below").apply { mkdirs() }
        under.forEach { (name, text) -> java.io.File(below, name).writeText(text) }
        java.io.File(bin, "umount").apply {
            writeText(
                "#!/bin/sh\necho \"umount \$*\" >> ${log.path}\n" +
                    "n=\$(grep -n \" \$1 \" ${table.path} | tail -1 | cut -d: -f1)\n" +
                    "[ -n \"\$n\" ] && sed -i.bak \"\${n}d\" ${table.path}\n" +
                    // Unmounting the top tmpfs uncovers the folder under it: [under]'s files, then an empty one.
                    "rm -f ${system.path}/*\nmv ${below.path}/* ${system.path}/ 2>/dev/null\nexit 0\n",
            )
            setExecutable(true)
        }
        val paths = PhoneSetup.CaPaths(system = system.path, stage = stage.path, mounts = table.path)
        val process = ProcessBuilder("/bin/sh", "-c", setup("").removeScript(33, paths)).redirectErrorStream(true)
            .also { it.environment()["PATH"] = bin.path + ":" + System.getenv("PATH") }.start()
        process.inputStream.readAllBytes()
        val exit = process.waitFor()
        val unmounted = if (log.exists()) log.readLines().map { it.replace(system.path, "SYS") } else emptyList()
        return RemoveRun(exit, unmounted, stage.exists())
    }

    private fun tmpfs(source: String) = "$source SYS tmpfs rw,relatime 0 0\n"

    @Test
    fun removeLeavesAnotherToolsTmpfsMounted() {
        // HTTP Toolkit, a Magisk module: their tmpfs over cacerts is theirs to remove (M18).
        val run = runRemove(tmpfs("tmpfs"), mounted = mapOf("a1b2c3d4.0" to "their CA"), staged = mapOf(hash to "our CA"))
        assertEquals(0, run.exit)
        assertEquals(emptyList(), run.unmounted)
    }

    @Test
    fun removeUnmountsOurTaggedTmpfs() {
        val run = runRemove(tmpfs(PhoneSetup.MOUNT_TAG), mounted = mapOf(hash to "our CA"), staged = mapOf(hash to "our CA"))
        assertEquals(0, run.exit)
        assertEquals(listOf("umount SYS"), run.unmounted)
        assertFalse(run.stageKept)
    }

    @Test
    fun removeUnmountsAnUntaggedTmpfsHoldingOurStagedCa() {
        // A mount from a build before the tag: its CA file is byte-equal to the staged one, so it is ours.
        val run = runRemove(tmpfs("tmpfs"), mounted = mapOf(hash to "our CA", "x.0" to "system"), staged = mapOf(hash to "our CA"))
        assertEquals(0, run.exit)
        assertEquals(listOf("umount SYS"), run.unmounted)
    }

    @Test
    fun removeUnmountsOursThenAnOlderUntaggedOneUnderIt() {
        // After an upgrade, Start mounts a tagged tmpfs over the pre-tag one; Stop takes both.
        val table = tmpfs("tmpfs") + tmpfs(PhoneSetup.MOUNT_TAG)
        val run = runRemove(table, mounted = mapOf(hash to "our CA"), staged = mapOf(hash to "our CA"), under = mapOf(hash to "our CA"))
        assertEquals(listOf("umount SYS", "umount SYS"), run.unmounted)
        assertEquals(0, run.exit)
    }

    @Test
    fun aMountWeCantProveIsOursSaysTheCaMayRemain() {
        // Same file name as our CA, different bytes: maybe an older CA of ours. Never report it removed.
        val run = runRemove(tmpfs("tmpfs"), mounted = mapOf(hash to "an older CA"), staged = mapOf(hash to "our CA"))
        assertEquals(PhoneSetup.CA_MAY_REMAIN_EXIT, run.exit)
        assertEquals(emptyList(), run.unmounted)
        assertTrue(run.stageKept, "the stage stays for the next try")
    }

    @Test
    fun removeRootCaThrowsWhenTheCaMayRemain() {
        val setup = PhoneSetup(
            FakeShell { if (it.startsWith("getprop")) ok("34") else ShellResult("", PhoneSetup.CA_MAY_REMAIN_EXIT, 0) },
            "s",
        )
        assertFailsWith<java.io.IOException> { runBlocking { setup.removeRootCa(SuStyle.DashC) } }
    }

    @Test
    fun api34UnbindAlsoTakesAnUntaggedBindHoldingOurStagedCa() {
        val script = setup("").removeScript(34)
        assertTrue("nsenter --mount=/proc/\$1/ns/mnt -- grep -q ' /apex/com.android.conscrypt/cacerts tmpfs ' /proc/self/mounts" in script, script)
        assertTrue("nsenter --mount=/proc/\$1/ns/mnt -- cmp -s \"/apex/com.android.conscrypt/cacerts/\${F##*/}\"" in script, script)
    }

    @Test
    fun api34BindChecksLookForOurTagOnly() {
        val setup = setup("")
        val tagged = "grep -q '^${PhoneSetup.MOUNT_TAG} /apex/com.android.conscrypt/cacerts ' /proc/self/mounts"
        assertTrue(tagged in setup.rootCaScript(pem, hash, 34))
        assertTrue(tagged in setup.removeScript(34))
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
