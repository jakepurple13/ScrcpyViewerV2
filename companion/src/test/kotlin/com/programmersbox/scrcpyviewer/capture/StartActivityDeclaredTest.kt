package com.programmersbox.scrcpyviewer.capture

import android.content.ComponentName
import android.content.pm.PackageManager
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The desktop runs `am start -n com.programmersbox.scrcpyviewer.capture/.StartActivity` on every edition, so the merged
 * manifest must declare it, exported (Robolectric reads the merged manifest).
 */
@RunWith(RobolectricTestRunner::class)
class StartActivityDeclaredTest {
    @Test
    fun mergedManifestDeclaresStartActivity() {
        val context = RuntimeEnvironment.getApplication()
        val name = ComponentName(context.packageName, "${context.packageName}.StartActivity")
        val info = try {
            context.packageManager.getActivityInfo(name, 0)
        } catch (e: PackageManager.NameNotFoundException) {
            null
        }
        assertTrue(info != null, "StartActivity is declared")
        assertTrue(info.exported, "StartActivity is exported so adb's am start can open it")
    }
}
