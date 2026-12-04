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
}
