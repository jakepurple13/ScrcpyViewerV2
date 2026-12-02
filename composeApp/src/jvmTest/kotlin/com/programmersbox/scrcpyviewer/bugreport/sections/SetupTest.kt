package com.programmersbox.scrcpyviewer.bugreport.sections

import com.programmersbox.scrcpyviewer.bugreport.BugReportFile
import com.programmersbox.scrcpyviewer.bugreport.writeFixtureZip
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SetupTest {
    private val dir: Path = createTempDirectory("setup-test")

    // Each read gets its own zip: the cache is keyed by path and modified time, which two quick writes can share.
    private var reads = 0

    /** [services] in the plain DUMPSYS section; [critical], when given, in a DUMPSYS CRITICAL section after it. */
    private fun read(services: String, critical: String? = null): SetupData? {
        val text = "== dumpstate: 2026-12-01 04:06:31\n\n" +
            "------ DUMPSYS (/system/bin/dumpsys) ------\n" + services +
            "------ 0.5s was the duration of 'DUMPSYS' ------\n" +
            (critical?.let {
                "------ DUMPSYS CRITICAL (/system/bin/dumpsys) ------\n" + it +
                    "------ 0.1s was the duration of 'DUMPSYS CRITICAL' ------\n"
            } ?: "")
        val zip = writeFixtureZip(dir.resolve("r${reads++}.zip"), "main_entry.txt" to "m.txt", "m.txt" to text)
        var data: SetupData? = null
        runTest { BugReportFile.open(zip, dir.resolve("cache")).use { data = readSetup(it) } }
        return data
    }

    private fun service(name: String, body: String) =
        "-------------------------------------------------------------------------------\n" +
            "DUMP OF SERVICE $name:\n" + body +
            "--------- 0.003s was the duration of dumpsys $name, ending at: 2026-12-01 04:08:15\n"

    // An account name that must never come out of the parser.
    private val secret = "someone.private@example.com"

    // The NUU report's dumpsys user (shortened): Android 12, the name field is null.
    private val nuuUser = service(
        "user",
        "Current user: 0\n\nUsers:\n" +
            "  UserInfo{0:null:c13} serialNo=0 isPrimary=true\n" +
            "    Type: android.os.usertype.full.SYSTEM\n" +
            "    Flags: 3091 (ADMIN|FULL|INITIALIZED|PRIMARY|SYSTEM)\n" +
            "    State: RUNNING_UNLOCKED\n" +
            "    Has profile owner: false\n\n" +
            "Device properties:\n  Device owner id:-10000\n  Owner name: Owner\n",
    )

    // The NUU report's account block (shortened): one account, then history rows.
    private val nuuAccount = service(
        "account",
        "User UserInfo{0:Owner:c13}:\n" +
            "  Accounts: 1\n" +
            "    Account {name=$secret, type=com.gabb.account.type}\n" +
            "  \n" +
            "  AccountId, Action_Type, timestamp, UID, TableName, Key\n" +
            "  Accounts History\n" +
            "  45,action_account_add,2026-06-23 07:12:27,10291,accounts,52\n",
    )

    // The NUU report's device_policy (shortened): no owner, no admins, PersonalAppsSuspensionHelper lists.
    private val nuuPolicy = service(
        "device_policy",
        "Current Device Policy Manager state:\n" +
            "  Immutable state:\n    mHasFeature=true\n  \n" +
            "  Enabled Device Admins (User 0, provisioningState: 0):\n" +
            "  \n" +
            "    mPasswordOwner=-1\n" +
            "    mUserSetupComplete=true\n  \n" +
            "    PersonalAppsSuspensionHelper\n" +
            "      critical packages: 1 app\n" +
            "        0: com.google.android.apps.wellbeing\n" +
            "      launcher packages: 2 apps\n" +
            "        0: com.gabb.launcherphone\n" +
            "        1: com.android.settings\n" +
            "      accessibility services: empty\n" +
            "      input method packages: 6 apps\n" +
            "        0: com.android.inputmethod.latin\n" +
            "        1: com.gabb.gabbwatchkeyboard\n" +
            "        2: com.nuance.swype.trial\n" +
            "        3: com.google.android.inputmethod.latin\n" +
            "        4: dev.montb.basickeyboard\n" +
            "        5: com.android.xwkeyboard\n" +
            "      SMS package: com.gabb.messenger.android.app\n" +
            "      Packages subject to suspension: 2 apps\n" +
            "        0: com.example.one\n" +
            "        1: com.example.two\n",
    )

    // The NUU report's settings history (Android 12): `Historical operations` per namespace.
    private val nuuSettings = service(
        "settings",
        "Unknown argument: -a; use -h for help\n" +
            "CONFIG SETTINGS (user 0)\n" +
            "_id:0 name:location/ignore_settings_allowlist pkg:android value:com.mediatek.ims\n" +
            "Historical operations\n" +
            "1970-01-01 21:22:04 update location/ignore_settings_allowlist\n\n" +
            "GLOBAL SETTINGS (user 0)\n" +
            "_id:10 name:window_animation_scale pkg:android value:1.0 default:1.0 defaultSystemSet:true\n" +
            "Historical operations\n" +
            "1970-01-01 21:22:04 persist\n" +
            "1970-01-01 21:22:04 update stay_on_while_plugged_in\n" +
            "1970-01-01 21:20:09 persist\n" +
            "1970-01-01 21:20:09 update stay_on_while_plugged_in\n" +
            "1970-01-01 21:08:10 update ota_update_status\n" +
            "1970-01-01 21:08:10 insert brand_new_setting\n\n" +
            "SECURE SETTINGS (user 0)\n" +
            "Historical operations\n" +
            "1970-01-01 21:22:04 update accessibility_enabled\n" +
            "1970-01-01 21:22:05 update accessibility_enabled\n" +
            "1970-01-01 21:22:06 update accessibility_enabled\n\n" +
            "SYSTEM SETTINGS (user 0)\n" +
            "Historical operations\n" +
            "1970-01-01 21:22:04 update screen_brightness\n",
    )

    // The Galaxy A15's account block (shortened): Android 16 user line, then Account Session history lines.
    private val a15Account = service(
        "account",
        "Service host process PID: 1886\n" +
            "User UserInfo{0:Owner:4c13}:\n" +
            "  Accounts: 1\n" +
            "    Account {name=$secret, type=com.google.work}\n" +
            "  \n" +
            "  Accounts History\n" +
            "  1,action_account_add,2026-09-10 14:03:27,10233,accounts,0\n" +
            "  \n  Active Sessions: 0\n  \n" +
            "  Account visibility:\n" +
            "    $secret\n" +
            "      com.google.android.googlequicksearchbox, 2\n  \n" +
            "Account event dump: \n" +
            "  description=Account Session {Session: expectLaunch false, connected false, stats (1/0/0), " +
            "lifetime 0.195, getAuthToken, Account {name=$secret, type=com.google.work}, authTokenType oauth2}\n" +
            "  description=Account Session {Session: expectLaunch false, connected false, stats (1/0/0), " +
            "lifetime 0.313, getAuthToken, Account {name=other.private@example.com, type=com.other}, authTokenType x}\n",
    )

    // The Galaxy A15's device_policy (shortened): a Knox device owner, enabled admins, PersonalAppsSuspensionHelper.
    private val a15Policy = service(
        "device_policy",
        "Current Device Policy Manager state:\n" +
            "  Immutable state:\n    mHasFeature=true\n" +
            "  Device Owner: \n" +
            "    admin=ComponentInfo{com.sds.emm.cloud.knox.samsung/com.sds.emm.emmagent.core.event.receiver.DeviceAdminPolicyReceiver}\n" +
            "    package=com.sds.emm.cloud.knox.samsung\n" +
            "    isOrganizationOwnedDevice=true\n" +
            "    User ID: 0\n  \n" +
            "  Admin Services:\n    User: 0\n      Package: com.sds.emm.cloud.knox.samsung\n  \n" +
            "  Enabled Device Admins (User 0, provisioningState: 3):\n" +
            "    com.sds.emm.cloud.knox.samsung/com.sds.emm.emmagent.core.event.receiver.DeviceAdminPolicyReceiver:\n" +
            "      uid=10291\n      testOnlyAdmin=false\n      policies:\n" +
            "        name=com.sds.emm.emmagent.core.event.receiver.DeviceAdminPolicyReceiver\n" +
            "    com.samsung.android.kgclient/.agent.KGDeviceAdminReceiver:\n" +
            "      uid=1000\n" +
            "    mPasswordOwner=-1\n" +
            "  Constants:\n    DAS_DIED_SERVICE_RECONNECT_BACKOFF_SEC: 3600\n\n" +
            "Device state cache:\n  Device provisioned: true\n  Device Owner Type: 0\n  Has PO:\n\n" +
            "PersonalAppsSuspensionHelper\n" +
            "  critical packages: 1 app\n    0: com.google.android.apps.wellbeing\n" +
            "  launcher packages: 2 apps\n    0: com.sec.android.app.launcher\n    1: com.android.settings\n" +
            "  accessibility services: empty\n" +
            "  input method packages: 2 apps\n    0: com.samsung.android.honeyboard\n    1: com.google.android.tts\n" +
            "  SMS package: com.google.android.apps.messaging\n",
    )

    // The Galaxy A15 has no dumpsys user: users come from the account block, states from dumpsys activity.
    private val a15Activity = service(
        "activity",
        "ACTIVITY MANAGER SETTINGS (dumpsys activity settings)\n  mForceBackgroundCheck=false\n" +
            "-------------------------------------------------------------------------------\n" +
            "ACTIVITY MANAGER USERS (dumpsys activity users)\n" +
            "  mStartedUsers:\n" +
            "    User #0: state=RUNNING_UNLOCKED\n" +
            "  mStartedUserArray: [0]\n  mCurrentUserId:0\n\n" +
            "-------------------------------------------------------------------------------\n" +
            "MULTI TASKING DUMPSYS (dumpsys activity multitasking)\n    User #5: state=RUNNING_LOCKED\n",
    )

    // The Galaxy A15's settings history (Android 16): `History (key)` entries, five at most per key.
    private val a15Settings = service(
        "settings",
        "CONFIG SETTINGS (user 0)\nversion: -1\n" +
            "_id:3793 name:adservices/flag pkg:com.google.android.gms value:x\n" +
            "  History (adservices/flag)\n" +
            "    time:11-18 15:08:45.061 mode:update oldValue:a newValue:b package:com.google.android.gms\n\n" +
            "GLOBAL SETTINGS (user 0)\nversion: 231\n" +
            "_id:457 name:carrier_app_names pkg:com.google.android.gms value:x\n" +
            "  History (carrier_app_names)\n" +
            "    time:09-10 07:47:08.347 mode:insert oldValue:null newValue:x package:com.google.android.gms\n" +
            "    time:09-10 07:47:16.269 mode:update oldValue:x newValue:x package:com.google.android.gms\n\n" +
            "_id:1598 name:adb_wifi_enabled pkg:com.android.settings value:0\n" +
            "  History (adb_wifi_enabled)\n" +
            "    time:11-13 08:01:32.609 mode:update oldValue:0 newValue:1 package:com.android.settings\n" +
            "    time:11-13 08:05:32.609 mode:update oldValue:1 newValue:0 package:com.android.settings\n\n" +
            "SYSTEM SETTINGS (user 0)\n" +
            "_id:7 name:font_scale pkg:android value:1.0\n" +
            "  History (font_scale)\n" +
            "    time:11-13 08:01:32.609 mode:update oldValue:1.0 newValue:1.1 package:android\n" +
            "    time:11-13 08:02:32.609 mode:update oldValue:1.1 newValue:1.0 package:android\n" +
            "    time:11-13 08:03:32.609 mode:delete oldValue:1.0 newValue:null package:android\n",
    )

    @Test
    fun nuu() {
        val d = assertNotNull(read(nuuUser + nuuAccount + nuuPolicy + nuuSettings))
        assertEquals(listOf(UserEntry(0, "Owner", "ADMIN|FULL|INITIALIZED|PRIMARY|SYSTEM", true)), d.users)
        assertEquals(mapOf("com.gabb.account.type" to 1), d.accountTypes)
        assertNull(d.deviceOwner)
        assertEquals(emptyList(), d.profileOwners)
        assertEquals(emptyList(), d.admins)
        assertTrue(d.hasPolicy && d.hasAccounts)
        assertEquals(listOf("com.gabb.launcherphone", "com.android.settings"), d.launchers)
        assertEquals(6, d.keyboards.size)
        assertEquals("com.gabb.gabbwatchkeyboard", d.keyboards[1])
        assertEquals(
            listOf(
                "secure/accessibility_enabled" to 3, "global/stay_on_while_plugged_in" to 2,
                "global/ota_update_status" to 1, "system/screen_brightness" to 1,
            ),
            d.changedSettings,
            "most first, then by name; inserts, persists and CONFIG are left out",
        )
    }

    @Test
    fun a15() {
        val d = assertNotNull(read(a15Account + a15Policy + a15Activity + a15Settings))
        assertEquals(listOf(UserEntry(0, "Owner", "ADMIN|FULL|INITIALIZED|MAIN|PRIMARY|SYSTEM", true)), d.users)
        assertEquals(mapOf("com.google.work" to 1), d.accountTypes, "Account Session lines don't count")
        assertEquals("com.sds.emm.cloud.knox.samsung", d.deviceOwner)
        assertEquals(listOf("com.sds.emm.cloud.knox.samsung", "com.samsung.android.kgclient"), d.admins)
        assertEquals(listOf("com.sec.android.app.launcher", "com.android.settings"), d.launchers)
        assertEquals(listOf("com.samsung.android.honeyboard", "com.google.android.tts"), d.keyboards)
        assertEquals(
            listOf("system/font_scale" to 3, "global/adb_wifi_enabled" to 2, "global/carrier_app_names" to 1),
            d.changedSettings,
        )
    }

    @Test
    fun accountNamesNeverLeave() {
        for (d in listOf(read(nuuAccount + nuuUser), read(a15Account + a15Activity))) {
            val text = assertNotNull(d).toString()
            assertFalse("private@example.com" in text, "no account name in $text")
            assertFalse("com.other" in text, "session history types don't count")
        }
    }

    @Test
    fun usersBothStyles() {
        // Android 13+ names the user in UserInfo; only its role is kept.
        val modern = service(
            "user",
            "Users:\n" +
                "  UserInfo{0:Jacob:4c13} serialNo=0 isPrimary=true parentId=-10000\n" +
                "    Type: android.os.usertype.full.SYSTEM\n" +
                "    State: RUNNING_UNLOCKED\n" +
                "  UserInfo{10:Work:1030} serialNo=10 isPrimary=false parentId=0\n" +
                "    Type: android.os.usertype.profile.MANAGED\n" +
                "    State: -1\n" +
                "  UserInfo{11:Visitor:414} serialNo=11\n" +
                "    Type: android.os.usertype.full.GUEST\n" +
                "  UserInfo{12:Kid:410} serialNo=12\n" +
                "    Type: android.os.usertype.full.SECONDARY\n" +
                "\nDevice properties:\n",
        )
        val d = assertNotNull(read(modern))
        assertEquals(listOf(0, 10, 11, 12), d.users.map { it.id })
        assertEquals(listOf("Owner", "Work profile", "Guest", null), d.users.map { it.name })
        assertEquals(listOf(true, false, null, null), d.users.map { it.running })
        assertEquals("INITIALIZED|MANAGED_PROFILE|PROFILE", d.users[1].flags, "flags decoded from the hex field")
        assertFalse("Jacob" in d.toString() || "Kid" in d.toString(), "user names are never kept")

        // `User #N` lines alone (no dumpsys user, no account block).
        val only = assertNotNull(read(a15Activity))
        assertEquals(listOf(UserEntry(0, "Owner", null, true)), only.users, "only the users part of activity is read")
    }

    @Test
    fun lastBlockWins() {
        val early = service(
            "device_policy",
            "  Device Owner: \n    admin=ComponentInfo{com.early/com.early.R}\n",
        )
        val d = assertNotNull(read(a15Policy, critical = early))
        assertEquals("com.sds.emm.cloud.knox.samsung", d.deviceOwner, "the later (NORMAL) block wins")
    }

    @Test
    fun profileOwner() {
        val policy = service(
            "device_policy",
            "  Profile Owner (User 10): \n" +
                "    admin=ComponentInfo{com.google.android.apps.work.clouddpc/com.google.android.apps.work.clouddpc.receivers.CloudDeviceAdminReceiver}\n" +
                "    name=Android Device Policy\n",
        )
        val d = assertNotNull(read(policy))
        assertNull(d.deviceOwner)
        assertEquals(listOf("com.google.android.apps.work.clouddpc"), d.profileOwners)
        assertFalse(d.hasAccounts)
    }

    @Test
    fun nothing() {
        assertNull(read(service("battery", "  level: 50\n")))
    }
}
