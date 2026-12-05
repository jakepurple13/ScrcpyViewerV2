package com.programmersbox.scrcpyviewer.capture.remote.restore

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import org.robolectric.RuntimeEnvironment
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PairNotificationTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val nm = app.getSystemService(NotificationManager::class.java)

    @Test fun blockedWithoutPermission() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertEquals(true, pairNotificationsBlocked(app))
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertEquals(false, pairNotificationsBlocked(app))
    }

    @Test fun blockedWhenTheAppsNotificationsAreOff() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(nm).setNotificationsEnabled(false)
        assertEquals(true, pairNotificationsBlocked(app))
    }

    @Test fun blockedWhenTheSetupChannelIsOff() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        nm.createNotificationChannel(NotificationChannel("remote_setup", "Remote access setup", NotificationManager.IMPORTANCE_NONE))
        assertEquals(true, pairNotificationsBlocked(app))
    }
}
