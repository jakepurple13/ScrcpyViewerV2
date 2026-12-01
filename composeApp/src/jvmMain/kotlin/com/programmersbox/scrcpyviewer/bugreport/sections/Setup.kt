package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.Section

/**
 * One user on the phone. [name] is its role only ("Owner", "Guest", "Work profile"), null for any other user: the
 * name a person gave a user is never kept. [flags] are the UserInfo flag names ("ADMIN|FULL|PRIMARY"), null when the
 * report doesn't say; [running] is null when the report has no user state.
 */
data class UserEntry(val id: Int, val name: String?, val flags: String?, val running: Boolean?)

/**
 * How the phone is set up and managed. [accountTypes] counts accounts per type (account names are never read);
 * [deviceOwner], [profileOwners] and [admins] are packages; [launchers] and [keyboards] the launcher and input method
 * packages device policy allows; [changedSettings] the most changed `global/`, `secure/` and `system/` settings with
 * their change counts, most first. [hasPolicy] and [hasAccounts] are false when the report lacks `dumpsys
 * device_policy` or `dumpsys account`, so an empty owner or account list isn't read as "none".
 */
data class SetupData(
    val users: List<UserEntry>,
    val accountTypes: Map<String, Int>,
    val deviceOwner: String?,
    val profileOwners: List<String>,
    val admins: List<String>,
    val launchers: List<String>,
    val keyboards: List<String>,
    val changedSettings: List<Pair<String, Int>>,
    val hasPolicy: Boolean = true,
    val hasAccounts: Boolean = true,
)

/** How many changed settings the section keeps. */
private const val TopSettings = 10

// `  UserInfo{0:null:c13} serialNo=0 isPrimary=true` (dumpsys user); `User UserInfo{0:Owner:4c13}:` (dumpsys account).
// The name between the colons is never kept.
private val userInfo = Regex("^\\s*(?:User )?UserInfo\\{(\\d+):.*:([0-9a-fA-F]+)\\}")
private val userType = Regex("^\\s+Type: (\\S+)")
private val userFlags = Regex("^\\s+Flags: \\d+ \\(([A-Z_|]+)\\)")
private val userState = Regex("^\\s+State: (\\S+)")
private val activityUsers = Regex("^ACTIVITY MANAGER USERS")
private val startedUser = Regex("^\\s+User #(\\d+): state=(\\w+)")

private val accountsHeader = Regex("^\\s*Accounts: \\d+")
// Only the type is captured; the account's name stays unread.
private val accountLine = Regex("^\\s+Account \\{name=.*, type=([^,{}\\s]+)\\}\\s*$")

private val deviceOwnerHeader = Regex("^\\s*Device Owner:")
private val profileOwnerHeader = Regex("^\\s*Profile Owner \\(User \\d+\\):")
private val ownerAdmin = Regex("^\\s+admin=ComponentInfo\\{([^/}]+)/")
private val adminsHeader = Regex("^(\\s*)Enabled Device Admins \\(User \\d+")
private val adminLine = Regex("^(\\s+)([\\w.]+)/[\\w.$]+:\\s*$")
private val launchersHeader = Regex("^(\\s*)launcher packages: ")
private val keyboardsHeader = Regex("^(\\s*)input method packages: ")
private val listItem = Regex("^(\\s+)\\d+: (\\S+)\\s*$")

private val settingsHeader = Regex("^(CONFIG|GLOBAL|SECURE|SYSTEM) SETTINGS \\(user \\d+\\)")
// Android 12: `2026-11-30 21:22:04 update stay_on_while_plugged_in` under `Historical operations`.
private val oldHistory = Regex("^\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d (\\w+) (\\S+)\\s*$")
// Android 13+: `  History (adb_wifi_enabled)` then `    time:11-13 08:01:32.609 mode:update …`.
private val historyHeader = Regex("^\\s+History \\((.+)\\)\\s*$")
private val historyEntry = Regex("^\\s+time:\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d\\.\\d+ mode:(\\w+)")

/** The history operations that are a change of value: a setting's first insert and the persist lines are not. */
private val changeModes = setOf("update", "delete", "reset")

/** UserInfo flag bits, by name. */
private val flagBits = listOf(
    "PRIMARY" to 0x1, "ADMIN" to 0x2, "GUEST" to 0x4, "RESTRICTED" to 0x8, "INITIALIZED" to 0x10,
    "MANAGED_PROFILE" to 0x20, "DISABLED" to 0x40, "QUIET_MODE" to 0x80, "EPHEMERAL" to 0x100, "DEMO" to 0x200,
    "FULL" to 0x400, "SYSTEM" to 0x800, "PROFILE" to 0x1000, "MAIN" to 0x4000,
)

/**
 * The report's Device setup section from `dumpsys user` (else the users `dumpsys account` lists), the user states in
 * `dumpsys activity`'s `ACTIVITY MANAGER USERS`, `dumpsys account` (account types only), `dumpsys device_policy` and
 * `dumpsys settings`'s change history. A service dumped at several priorities is read from the last block that has
 * the fact. Null when the report has none of them.
 */
fun readSetup(file: BugReportFile): SetupData? {
    val accountBlocks = file.dumpsysAll("account")
    val policyBlocks = file.dumpsysAll("device_policy")
    val settingsBlocks = file.dumpsysAll("settings")

    var users = file.dumpsysAll("user").map { users(file, it) }.lastOrNull { it.isNotEmpty() }
        ?: accountBlocks.map { users(file, it) }.lastOrNull { it.isNotEmpty() }.orEmpty()
    if (users.isEmpty() || users.any { it.running == null }) {
        val states = file.dumpsysAll("activity").map { startedUsers(file, it) }.lastOrNull { it.isNotEmpty() }.orEmpty()
        users = if (users.isEmpty()) {
            states.map { (id, running) -> UserEntry(id, roleOf(id, null, null), null, running) }
        } else {
            users.map { u -> if (u.running == null && u.id in states) u.copy(running = states[u.id]) else u }
        }
    }
    val accounts = accountBlocks.map { accountTypes(file, it) }.lastOrNull { it.isNotEmpty() }.orEmpty()
    val policy = policyBlocks.map { policy(file, it) }
    val settings = settingsBlocks.map { changedSettings(file, it) }.lastOrNull { it.isNotEmpty() }.orEmpty()

    if (users.isEmpty() && accountBlocks.isEmpty() && policyBlocks.isEmpty() && settings.isEmpty()) return null
    return SetupData(
        users = users,
        accountTypes = accounts,
        deviceOwner = policy.lastOrNull { it.deviceOwner != null }?.deviceOwner,
        profileOwners = policy.lastOrNull { it.profileOwners.isNotEmpty() }?.profileOwners.orEmpty(),
        admins = policy.lastOrNull { it.admins.isNotEmpty() }?.admins.orEmpty(),
        launchers = policy.lastOrNull { it.launchers.isNotEmpty() }?.launchers.orEmpty(),
        keyboards = policy.lastOrNull { it.keyboards.isNotEmpty() }?.keyboards.orEmpty(),
        changedSettings = settings,
        hasPolicy = policyBlocks.isNotEmpty(),
        hasAccounts = accountBlocks.isNotEmpty(),
    )
}

/** The user's role from its id, [flags] bits and [type] (`android.os.usertype.…`); null for any other user. */
private fun roleOf(id: Int, flags: Int?, type: String?): String? = when {
    type?.endsWith(".GUEST") == true || (flags != null && flags and 0x4 != 0) -> "Guest"
    type?.endsWith("profile.MANAGED") == true || (flags != null && flags and 0x20 != 0) -> "Work profile"
    flags != null && flags and (0x1 or 0x4000) != 0 -> "Owner"
    flags == null && type == null && id == 0 -> "Owner"
    else -> null
}

/** [flags] as names, A to Z: "ADMIN|FULL|INITIALIZED|PRIMARY|SYSTEM". */
private fun flagNames(flags: Int): String? =
    flagBits.filter { flags and it.second != 0 }.map { it.first }.sorted().joinToString("|").ifEmpty { null }

/** The users [s] lists (each id once), with the Type, Flags and State lines under each when the block has them. */
private fun users(file: BugReportFile, s: Section): List<UserEntry> = file.useLines(s) { lines ->
    class Building(val id: Int, val bits: Int?) {
        var type: String? = null
        var flags: String? = null
        var state: String? = null
    }
    val out = LinkedHashMap<Int, Building>()
    var current: Building? = null
    for (line in lines) {
        val m = userInfo.find(line)
        if (m != null) {
            val id = m.groupValues[1].toInt()
            current = if (id in out) null else Building(id, m.groupValues[2].toIntOrNull(16)).also { out[id] = it }
            continue
        }
        val c = current ?: continue
        if (line.isNotEmpty() && !line[0].isWhitespace()) {
            current = null
            continue
        }
        userType.find(line)?.let { if (c.type == null) c.type = it.groupValues[1] }
        userFlags.find(line)?.let { if (c.flags == null) c.flags = it.groupValues[1] }
        userState.find(line)?.let { if (c.state == null) c.state = it.groupValues[1] }
    }
    out.values.map { b ->
        UserEntry(
            id = b.id,
            name = roleOf(b.id, b.bits, b.type),
            flags = b.flags?.split('|')?.sorted()?.joinToString("|") ?: b.bits?.let(::flagNames),
            running = b.state?.let { it.startsWith("RUNNING") },
        )
    }
}

/** Each started user's id and whether it is running, from the `ACTIVITY MANAGER USERS` part of [s]. */
private fun startedUsers(file: BugReportFile, s: Section): Map<Int, Boolean> = file.useLines(s) { lines ->
    val out = LinkedHashMap<Int, Boolean>()
    var inside = false
    for (line in lines) {
        if (!inside) {
            inside = activityUsers.containsMatchIn(line)
            continue
        }
        if (line.startsWith("-----")) break
        startedUser.find(line)?.let { out[it.groupValues[1].toInt()] = it.groupValues[2].startsWith("RUNNING") }
    }
    out
}

/**
 * Accounts per type from the `Accounts: N` lists in [s]: only the `Account {name=…, type=…}` lines right under each
 * list's heading count; history, visibility and `Account Session {…}` lines don't.
 */
private fun accountTypes(file: BugReportFile, s: Section): Map<String, Int> = file.useLines(s) { lines ->
    val out = LinkedHashMap<String, Int>()
    var inList = false
    for (line in lines) {
        if (accountsHeader.containsMatchIn(line)) {
            inList = true
            continue
        }
        if (!inList) continue
        val m = accountLine.find(line)
        if (m == null) {
            inList = false
            continue
        }
        val type = m.groupValues[1]
        out[type] = (out[type] ?: 0) + 1
    }
    out
}

private class Policy(
    val deviceOwner: String?,
    val profileOwners: List<String>,
    val admins: List<String>,
    val launchers: List<String>,
    val keyboards: List<String>,
)

/** [s]'s device and profile owners, enabled admins, and allowed launcher and input method packages. */
private fun policy(file: BugReportFile, s: Section): Policy = file.useLines(s) { lines ->
    var deviceOwner: String? = null
    val profileOwners = LinkedHashSet<String>()
    val admins = LinkedHashSet<String>()
    val launchers = mutableListOf<String>()
    val keyboards = mutableListOf<String>()
    // What the next `admin=` line names: "device", "profile", or null.
    var owner: String? = null
    // The list being read (its heading's indent), or null.
    var list: MutableCollection<String>? = null
    var listIndent = 0
    var adminIndent = -1
    for (line in lines) {
        val indent = line.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) Int.MAX_VALUE else it }
        // Enabled admins are `pkg/cls:` lines one step under their heading; the heading's other lines (the NUU keeps
        // PersonalAppsSuspensionHelper under it) are read as usual.
        if (adminIndent >= 0 && line.isNotBlank()) {
            if (indent <= adminIndent) {
                adminIndent = -1
            } else {
                val a = adminLine.find(line)
                if (a != null && a.groupValues[1].length == adminIndent + 2) {
                    admins += a.groupValues[2]
                    continue
                }
            }
        }
        if (list != null) {
            val item = listItem.find(line)
            if (item != null && item.groupValues[1].length > listIndent) {
                list += item.groupValues[2]
                continue
            }
            list = null
        }
        when {
            deviceOwnerHeader.containsMatchIn(line) -> owner = "device"
            profileOwnerHeader.containsMatchIn(line) -> owner = "profile"
            owner != null && ownerAdmin.containsMatchIn(line) -> {
                val pkg = ownerAdmin.find(line)!!.groupValues[1]
                if (owner == "device") deviceOwner = deviceOwner ?: pkg else profileOwners += pkg
                owner = null
            }
            adminsHeader.containsMatchIn(line) -> adminIndent = adminsHeader.find(line)!!.groupValues[1].length
            launchersHeader.containsMatchIn(line) && launchers.isEmpty() -> {
                list = launchers
                listIndent = launchersHeader.find(line)!!.groupValues[1].length
            }
            keyboardsHeader.containsMatchIn(line) && keyboards.isEmpty() -> {
                list = keyboards
                listIndent = keyboardsHeader.find(line)!!.groupValues[1].length
            }
            // An owner heading's admin line comes right under it; another heading ends the wait.
            owner != null && indent <= 2 && line.isNotBlank() -> owner = null
        }
    }
    Policy(deviceOwner, profileOwners.toList(), admins.toList(), launchers, keyboards)
}

/**
 * The [TopSettings] `global/`, `secure/` and `system/` settings with the most changes in [s]'s history (Android 12's
 * `Historical operations` lines, or Android 13+'s `History (key)` entries), most first, then by name. Inserts and
 * persists aren't changes; CONFIG (device_config flags) is left out.
 */
private fun changedSettings(file: BugReportFile, s: Section): List<Pair<String, Int>> = file.useLines(s) { lines ->
    val counts = HashMap<String, Int>()
    var namespace: String? = null
    var key: String? = null
    for (line in lines) {
        val h = settingsHeader.find(line)
        if (h != null) {
            namespace = h.groupValues[1].lowercase().takeIf { it != "config" }
            key = null
            continue
        }
        val ns = namespace ?: continue
        historyHeader.find(line)?.let {
            key = it.groupValues[1]
            continue
        }
        val changed = historyEntry.find(line)?.let { m -> key?.let { m.groupValues[1] to it } }
            ?: oldHistory.find(line)?.let { it.groupValues[1] to it.groupValues[2] }
            ?: continue
        if (changed.first !in changeModes) continue
        val name = "$ns/${changed.second}"
        counts[name] = (counts[name] ?: 0) + 1
    }
    counts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .take(TopSettings).map { it.key to it.value }
}
