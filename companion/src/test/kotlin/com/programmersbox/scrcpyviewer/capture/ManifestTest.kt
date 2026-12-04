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
}
