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
     *
     * It fails, leaving nothing mounted, when it can't copy the system certificates (a full `/data`, an SELinux
     * denial): a tmpfs holding only our CA would make every app on the phone reject every real server. On API 34+ it
     * also fails, undoing the binds, when a zygote's namespace didn't get the folder.
     *
     * Our tmpfs is mounted with the source name [MOUNT_TAG], which `/proc/mounts` shows for it and for every bind of
     * it, so [removeScript] can tell it from another tool's tmpfs over the same folder and leave that one alone.
     */
    fun rootCaScript(pem: String, hashName: String, sdk: Int, paths: CaPaths = CaPaths()): String = buildString {
        val system = paths.system
        val stage = paths.stage
        val source = if (sdk >= 34) paths.apex else system
        val undo = "{ umount $system; exit 1; }"
        appendLine("mkdir -p -m 700 $stage")
        appendLine("cat > $stage/$hashName <<'$PEM_END'")
        appendLine(pem.trim())
        appendLine(PEM_END)
        appendLine("if ! ${mountedCheck(system, paths.mounts)}; then")
        appendLine("  rm -rf $stage/copy && mkdir -p -m 700 $stage/copy")
        appendLine("  cp $source/* $stage/copy/ || exit 1")
        appendLine("  [ -n \"$(ls $stage/copy)\" ] || exit 1")
        appendLine("  mount -t tmpfs $MOUNT_TAG $system || exit 1")
        appendLine("  cp $stage/copy/* $system/ || $undo")
        appendLine("  rm -rf $stage/copy")
        appendLine("fi")
        appendLine("cp $stage/$hashName $system/$hashName || $undo")
        appendLine("chown root:root $system/*")
        appendLine("chmod 644 $system/*")
        appendLine("chcon u:object_r:system_file:s0 $system/*")
        // Our CA and the system's: anything less would leave the phone trusting only ours.
        appendLine("[ \"$(ls $system | wc -l)\" -gt 1 ] || $undo")
        if (sdk >= 34) {
            appendLine("bind_ca() {")
            appendLine("  nsenter --mount=/proc/\$1/ns/mnt -- grep -q '^$MOUNT_TAG ${paths.apex} ' /proc/self/mounts ||")
            appendLine("    nsenter --mount=/proc/\$1/ns/mnt -- mount --bind $system ${paths.apex}")
            appendLine("}")
            appendUnbind(paths.apex, stage)
            // Every zygote must get it (apps start from them); a running app that doesn't keeps the old store.
            appendLine("BOUND=0")
            appendLine("FAILED=0")
            appendLine("ZYGOTES=\"$(pidof zygote) $(pidof zygote64)\"")
            appendLine("for Z in \$ZYGOTES; do")
            appendLine("  if bind_ca \$Z; then BOUND=$((BOUND + 1)); else FAILED=1; fi")
            appendLine("  for P in $(ps -o PID -P \$Z | grep -v PID); do bind_ca \$P & done")
            appendLine("done")
            appendLine("wait")
            appendLine("if [ \$FAILED = 1 ] || [ \$BOUND = 0 ]; then")
            appendNamespaceLoop("unbind_ca")
            appendLine("  umount $system")
            appendLine("  exit 1")
            appendLine("fi")
        }
        append("[ -f $system/$hashName ]")
    }

    /**
     * Unmounts what [rootCaScript] mounted, namespaces first, and deletes the staged copy. Mounts tagged [MOUNT_TAG]
     * are ours. So is an untagged tmpfs (from a build before the tag) whose CA file is byte-equal (`cmp`) to one
     * staged in [CaPaths.stage]. Another tool's tmpfs over the folder stays mounted.
     *
     * It exits [CA_MAY_REMAIN_EXIT] (keeping the stage) when a tmpfs over the folder still holds a file named like a
     * staged CA after that: a mount we can't prove is ours or not may still make the phone trust our CA, so the
     * caller must not report it removed.
     */
    fun removeScript(sdk: Int, paths: CaPaths = CaPaths()): String = buildString {
        val system = paths.system
        val stage = paths.stage
        val untagged = "grep -q ' $system tmpfs ' ${paths.mounts}"
        if (sdk >= 34) {
            appendUnbind(paths.apex, stage)
            appendNamespaceLoop("unbind_ca")
        }
        appendLine("if ${mountedCheck(system, paths.mounts)}; then umount $system || exit 1; fi")
        // A pre-tag mount of ours: the CA in it is the one we staged.
        appendLine("legacy_ca() {")
        appendLine("  for F in $stage/*.0; do")
        appendLine("    [ -f \"\$F\" ] && cmp -s \"$system/\${F##*/}\" \"\$F\" && return 0")
        appendLine("  done")
        appendLine("  return 1")
        appendLine("}")
        appendLine("if $untagged && legacy_ca; then umount $system || exit 1; fi")
        appendLine("for F in $stage/*.0; do")
        appendLine("  if [ -f \"\$F\" ] && $untagged && [ -f \"$system/\${F##*/}\" ]; then exit $CA_MAY_REMAIN_EXIT; fi")
        appendLine("done")
        append("rm -rf $stage")
    }

    /**
     * Defines `unbind_ca <pid>`: unmounts our bind over [apex] in that process's mount namespace, if there: tagged,
     * or an untagged tmpfs whose CA file equals one staged in [stage] (a bind made before the tag).
     */
    private fun StringBuilder.appendUnbind(apex: String, stage: String) {
        val ns = "nsenter --mount=/proc/\$1/ns/mnt --"
        appendLine("unbind_ca() {")
        appendLine("  if $ns grep -q '^$MOUNT_TAG $apex ' /proc/self/mounts; then")
        appendLine("    $ns umount $apex")
        appendLine("    return")
        appendLine("  fi")
        appendLine("  $ns grep -q ' $apex tmpfs ' /proc/self/mounts || return")
        appendLine("  for F in $stage/*.0; do")
        appendLine("    if [ -f \"\$F\" ] && $ns cmp -s \"$apex/\${F##*/}\" \"\$F\"; then")
        appendLine("      $ns umount $apex")
        appendLine("      return")
        appendLine("    fi")
        appendLine("  done")
        appendLine("}")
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

    /** Where the scripts work: the phone's folders and mount table, or a test's. */
    data class CaPaths(
        val system: String = SYSTEM,
        val apex: String = APEX,
        val stage: String = STAGE,
        val mounts: String = "/proc/mounts",
    )

    companion object {
        private const val SYSTEM = "/system/etc/security/cacerts"
        private const val APEX = "/apex/com.android.conscrypt/cacerts"
        private const val STAGE = "/data/local/tmp/scrcpyvwr-ca"
        private const val PEM_END = "SCRCPYVWR_PEM"

        /** The source name our tmpfs is mounted with: how the scripts tell our mounts from another tool's. */
        internal const val MOUNT_TAG = "scrcpyvwr"

        /** [removeScript]'s exit code when a mount that may hold our CA is still there. */
        internal const val CA_MAY_REMAIN_EXIT = 3

        private fun mountedCheck(system: String, mounts: String) = "grep -q '^$MOUNT_TAG $system tmpfs ' $mounts"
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
