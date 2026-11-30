package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.adb.ShellRunner
import com.programmersbox.scrcpyviewer.apps.AppListParser
import com.programmersbox.scrcpyviewer.apps.DeviceApps
import com.programmersbox.scrcpyviewer.database.SuStyle
import com.programmersbox.scrcpyviewer.files.shellQuote
import java.io.IOException

/**
 * One installed package: its uids (one per user it is installed for), whether it came with the system image, and
 * whether it is a debug build (`DEBUGGABLE` in `dumpsys package`'s pkgFlags; `run-as` reaches its data).
 */
data class InstalledPackage(val name: String, val uids: List<Int>, val system: Boolean, val debuggable: Boolean = false)

/**
 * The phone-side setup steps of capture (design 5.2, 5.3), as shell commands on one device: VPN consent, other-VPN
 * detection, launching the companion, and the root-only system CA install and removal.
 */
open class PhoneSetup(private val runner: ShellRunner, private val serial: String) {
    /**
     * The package of another app's active VPN, or null when there is none or the only one is ours. VPN networks in
     * `dumpsys connectivity` are matched by `OwnerUid`, because SDK 34 leaves the package out of `extra: VPN:<pkg>`.
     * An owner with no package shows as `uid <n>`.
     */
    open suspend fun otherVpn(): String? {
        val owners = vpnOwnerUids(runner.run("dumpsys connectivity", DUMPSYS_TIMEOUT_MS).output)
        if (owners.isEmpty()) return null
        val ours = parsePackageUids(runner.run("cmd package list packages -U $COMPANION_PACKAGE").output)
            .filterValues { COMPANION_PACKAGE in it }.keys.map(::appId).toSet()
        val other = owners.firstOrNull { appId(it) !in ours } ?: return null
        val packages = packageUids()
        return (packages[other] ?: packages.entries.firstOrNull { appId(it.key) == appId(other) }?.value)?.firstOrNull()
            ?: "uid $other"
    }

    /**
     * Every installed package by uid (`cmd package list packages -U`), including other users' uids when listed. A
     * shared uid (1000, a sharedUserId) maps to all of its packages, in the order the phone listed them.
     */
    open suspend fun packageUids(): Map<Int, List<String>> = parsePackageUids(runner.run("cmd package list packages -U").output)

    /**
     * Every installed package, launchable or not, with its uids; `system` from `cmd package list packages -s`,
     * `debuggable` from `dumpsys package` flags (none when that read fails). Throws when the phone lists none.
     */
    open suspend fun installedPackages(): List<InstalledPackage> {
        val all = parseInstalled(runner.run("cmd package list packages -U").output)
        if (all.isEmpty()) throw IOException("The phone listed no packages")
        val system = parsePackageNames(runner.run("cmd package list packages -s").output)
        val flags = try {
            AppListParser.versions(runner.run(DeviceApps.FLAGS_COMMAND, DUMPSYS_TIMEOUT_MS).output)
        } catch (_: IOException) {
            emptyMap()
        }
        return all.map { (name, uids) -> InstalledPackage(name, uids, name in system, flags[name]?.debuggable == true) }
    }

    /** Grants the companion VPN consent through app ops, so the phone shows no consent dialog. */
    suspend fun grantVpn() {
        val r = runner.run("appops set $COMPANION_PACKAGE ACTIVATE_VPN allow")
        if (r.exitCode != 0) throw IOException("Could not grant VPN permission: ${r.output.trim()}")
    }

    /**
     * Starts the companion's VPN service through its StartActivity. `am start-foreground-service` cannot: the
     * service is protected by BIND_VPN_SERVICE.
     */
    suspend fun launchCompanion() {
        val r = runner.run("am start -n $COMPANION_PACKAGE/.StartActivity")
        if (r.exitCode != 0 || "Error" in r.output) throw IOException("Could not start the capture app: ${r.output.trim()}")
    }

    suspend fun sdk(): Int = runner.run("getprop ro.build.version.sdk").output.trim().toIntOrNull() ?: 0

    /** Installs our CA as a system certificate until reboot. [su] null runs as the shell (adb root). */
    suspend fun installRootCa(pem: String, hashName: String, su: SuStyle?) {
        val script = rootCaScript(pem, hashName, sdk())
        val r = runner.run(asRoot(script, su), ROOT_TIMEOUT_MS)
        if (r.exitCode != 0) throw IOException("Could not install the certificate: ${r.output.trim().takeLast(300)}")
    }

    /** Undoes [installRootCa] everywhere it mounted; a no-op when it is not installed. */
    suspend fun removeRootCa(su: SuStyle?) {
        val r = runner.run(asRoot(removeScript(sdk()), su), ROOT_TIMEOUT_MS)
        if (r.exitCode != 0) throw IOException("Could not remove the certificate: ${r.output.trim().takeLast(300)}")
    }

    /**
     * A tmpfs copy of the system CA folder with [pem] added, mounted over `/system/etc/security/cacerts`. On API 34+
     * Conscrypt reads `/apex/com.android.conscrypt/cacerts` instead, which is bound to the tmpfs in zygote's and
     * zygote64's mount namespaces and in each running app's (their children). Running it twice refreshes the
     * certificate without stacking mounts. The technique HTTP Toolkit documents.
     */
    fun rootCaScript(pem: String, hashName: String, sdk: Int): String = buildString {
        val source = if (sdk >= 34) APEX else SYSTEM
        appendLine("mkdir -p -m 700 $STAGE")
        appendLine("cat > $STAGE/$hashName <<'$PEM_END'")
        appendLine(pem.trim())
        appendLine(PEM_END)
        appendLine("if ! $SYSTEM_MOUNTED; then")
        appendLine("  rm -rf $STAGE/copy && mkdir -p -m 700 $STAGE/copy")
        appendLine("  cp $source/* $STAGE/copy/")
        appendLine("  mount -t tmpfs tmpfs $SYSTEM || exit 1")
        appendLine("  cp $STAGE/copy/* $SYSTEM/")
        appendLine("  rm -rf $STAGE/copy")
        appendLine("fi")
        appendLine("cp $STAGE/$hashName $SYSTEM/$hashName")
        appendLine("chown root:root $SYSTEM/*")
        appendLine("chmod 644 $SYSTEM/*")
        appendLine("chcon u:object_r:system_file:s0 $SYSTEM/*")
        if (sdk >= 34) {
            appendLine("bind_ca() {")
            appendLine("  nsenter --mount=/proc/\$1/ns/mnt -- grep -q ' $APEX tmpfs ' /proc/self/mounts ||")
            appendLine("    nsenter --mount=/proc/\$1/ns/mnt -- mount --bind $SYSTEM $APEX")
            appendLine("}")
            appendNamespaceLoop("bind_ca")
        }
        append("[ -f $SYSTEM/$hashName ]")
    }

    /** Unmounts what [rootCaScript] mounted, namespaces first, and deletes the staged copy. */
    fun removeScript(sdk: Int): String = buildString {
        if (sdk >= 34) {
            appendLine("unbind_ca() {")
            appendLine("  if nsenter --mount=/proc/\$1/ns/mnt -- grep -q ' $APEX tmpfs ' /proc/self/mounts; then")
            appendLine("    nsenter --mount=/proc/\$1/ns/mnt -- umount $APEX")
            appendLine("  fi")
            appendLine("}")
            appendNamespaceLoop("unbind_ca")
        }
        appendLine("if $SYSTEM_MOUNTED; then umount $SYSTEM || exit 1; fi")
        append("rm -rf $STAGE")
    }

    /** Runs [fn] for zygote, zygote64 and every child of theirs (each app process), in parallel. */
    private fun StringBuilder.appendNamespaceLoop(fn: String) {
        appendLine("ZYGOTES=\"$(pidof zygote) $(pidof zygote64)\"")
        appendLine("for Z in \$ZYGOTES; do")
        appendLine("  $fn \$Z")
        appendLine("  for P in $(ps -o PID -P \$Z | grep -v PID); do $fn \$P & done")
        appendLine("done")
        appendLine("wait")
    }

    private fun asRoot(script: String, su: SuStyle?): String = when (su) {
        null -> script
        SuStyle.DashC -> "su -c ${shellQuote(script)}"
        SuStyle.Zero -> "su 0 sh -c ${shellQuote(script)}"
    }

    companion object {
        private const val SYSTEM = "/system/etc/security/cacerts"
        private const val APEX = "/apex/com.android.conscrypt/cacerts"
        private const val STAGE = "/data/local/tmp/scrcpyvwr-ca"
        private const val PEM_END = "SCRCPYVWR_PEM"
        private const val SYSTEM_MOUNTED = "grep -q ' $SYSTEM tmpfs ' /proc/mounts"
        private const val ROOT_TIMEOUT_MS = 60_000L
        private const val DUMPSYS_TIMEOUT_MS = 30_000L
        private val OWNER_UID = Regex("""OwnerUid: (\d+)""")
        private val PACKAGE_UID = Regex("""^package:(\S+)\s+uid:([\d,]+)""")
        private val PACKAGE_NAME = Regex("""^package:(\S+)""")

        /** A uid without its user: user 10's 1010243 is app 10243. */
        private fun appId(uid: Int) = uid % 100_000

        /** Owner uids of the connected VPN networks in `dumpsys connectivity` text. */
        internal fun vpnOwnerUids(dumpsys: String): List<Int> =
            dumpsys.split("NetworkAgentInfo{").drop(1)
                .filter { "ni{VPN CONNECTED" in it }
                .mapNotNull { OWNER_UID.find(it)?.groupValues?.get(1)?.toIntOrNull() }
                .distinct()

        internal fun parsePackageUids(text: String): Map<Int, List<String>> {
            val byUid = LinkedHashMap<Int, MutableList<String>>()
            for ((name, uids) in parseInstalled(text)) uids.forEach { byUid.getOrPut(it) { mutableListOf() } += name }
            return byUid
        }

        /** `package:<name> uid:<uid>[,<uid>…]` lines as name to uids, in order. */
        private fun parseInstalled(text: String): List<Pair<String, List<Int>>> = text.lines().mapNotNull { line ->
            val m = PACKAGE_UID.find(line.trim()) ?: return@mapNotNull null
            m.groupValues[1] to m.groupValues[2].split(',').mapNotNull { it.toIntOrNull() }
        }

        /** The names in `package:<name>` lines. */
        private fun parsePackageNames(text: String): Set<String> =
            text.lines().mapNotNullTo(HashSet()) { PACKAGE_NAME.find(it.trim())?.groupValues?.get(1) }
    }
}
