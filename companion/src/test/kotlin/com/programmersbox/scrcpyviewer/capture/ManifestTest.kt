package com.programmersbox.scrcpyviewer.capture

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** Manifest entries the companion's code depends on, read from the source manifest (unit tests run in the module dir). */
class ManifestTest {
    private val manifest = File("src/main/AndroidManifest.xml").readText()

    @Test
    fun uninstallCanOpenTheSystemUninstaller() {
        // Without it the system uninstaller (Intent.ACTION_DELETE) closes at once, so Uninstall does nothing.
        assertTrue("android.permission.REQUEST_DELETE_PACKAGES" in manifest, "REQUEST_DELETE_PACKAGES is declared")
    }

    // The remote-access entries live in companion-core's manifest, merged into the app's.
    private val coreManifest = File("../companion-core/src/main/AndroidManifest.xml").readText()

    @Test
    fun pairCodeReceiverIsPrivate() {
        val receiver = Regex("<receiver[^>]*PairCodeReceiver[^>]*>").find(coreManifest)?.value
        assertTrue(receiver != null, "PairCodeReceiver is declared")
        assertTrue("android:exported=\"false\"" in receiver, "PairCodeReceiver is not exported")
    }

    @Test
    fun noBootOrSecureSettings() {
        for (m in listOf(manifest, coreManifest)) {
            assertTrue("RECEIVE_BOOT_COMPLETED" !in m, "no boot permission")
            assertTrue("WRITE_SECURE_SETTINGS" !in m, "no secure settings permission")
        }
    }

    private val wearManifest = File("../companion-wear/src/main/AndroidManifest.xml").readText()

    @Test
    fun noBootOrSecureSettingsOnTheWatchEither() {
        assertTrue("RECEIVE_BOOT_COMPLETED" !in wearManifest, "no boot permission")
        assertTrue("WRITE_SECURE_SETTINGS" !in wearManifest, "no secure settings permission")
    }

    @Test
    fun backupAndDeviceTransferNeverCopyRemoteAccessFiles() {
        // allowBackup="false" doesn't stop Android 12+ device-to-device transfer: without rules, identity.key, the adb
        // key and the remote stores could clone this device's identity onto a new phone.
        for (m in listOf(manifest, wearManifest)) {
            assertTrue("android:allowBackup=\"false\"" in m, "backup off")
            assertTrue("android:dataExtractionRules=\"@xml/data_extraction_rules\"" in m, "Android 12+ rules")
            assertTrue("android:fullBackupContent=\"@xml/backup_rules\"" in m, "Android 11 and older rules")
        }
        val res = "../companion-core/src/main/res/xml"
        val extraction = File("$res/data_extraction_rules.xml").readText()
        for (section in listOf("cloud-backup", "device-transfer")) {
            val body = Regex("<$section[^>]*>(.*?)</$section>", RegexOption.DOT_MATCHES_ALL).find(extraction)?.groupValues?.get(1)
            assertTrue(body != null, "$section rules")
            for (domain in listOf("root", "file", "database", "sharedpref", "external")) {
                assertTrue("<exclude domain=\"$domain\" path=\".\" />" in body, "$section excludes $domain")
            }
            assertTrue("<include" !in body, "$section includes nothing")
        }
        val full = File("$res/backup_rules.xml").readText()
        for (domain in listOf("root", "file", "database", "sharedpref", "external")) {
            assertTrue("<exclude domain=\"$domain\" path=\".\" />" in full, "full backup excludes $domain")
        }
    }
}
