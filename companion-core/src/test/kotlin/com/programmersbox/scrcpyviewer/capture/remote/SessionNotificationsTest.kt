package com.programmersbox.scrcpyviewer.capture.remote

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SessionNotificationsTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val nm = app.getSystemService(NotificationManager::class.java)

    @Test fun hiddenWithoutPermission() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertEquals(true, sessionNotificationsHidden(app))
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertEquals(false, sessionNotificationsHidden(app))
    }

    @Test fun hiddenWhenTheAppsNotificationsAreOff() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(nm).setNotificationsEnabled(false)
        assertEquals(true, sessionNotificationsHidden(app))
    }

    @Test fun hiddenWhenTheRemoteAccessChannelIsOff() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        nm.createNotificationChannel(NotificationChannel("remote_access", "Remote access", NotificationManager.IMPORTANCE_NONE))
        assertEquals(true, sessionNotificationsHidden(app))
    }

    @Test fun theSetupChannelDoesNotHideTheSession() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        nm.createNotificationChannel(NotificationChannel("remote_setup", "Remote access setup", NotificationManager.IMPORTANCE_NONE))
        assertEquals(false, sessionNotificationsHidden(app))
    }

    @Test @Config(sdk = [32])
    fun beforeAndroid13NoPermissionIsNeeded() {
        assertEquals(false, sessionNotificationsHidden(app))
    }
}
