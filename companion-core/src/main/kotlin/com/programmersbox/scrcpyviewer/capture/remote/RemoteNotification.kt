package com.programmersbox.scrcpyviewer.capture.remote

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

internal const val REMOTE_NOTIFICATION_ID = 0x52454d // "REM"
private const val CHANNEL_ID = "remote_access"

fun ensureRemoteChannel(context: Context) {
    context.getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(CHANNEL_ID, "Remote access", NotificationManager.IMPORTANCE_LOW),
    )
}

/**
 * Whether the session notification ("*Computer* is connected · End session now") would be hidden: POST_NOTIFICATIONS
 * not granted (Android 13+), the app's notifications turned off, or the "Remote access" channel blocked.
 */
fun sessionNotificationsHidden(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= 33 &&
        context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
        return true
    }
    val nm = context.getSystemService(NotificationManager::class.java) ?: return true
    if (!nm.areNotificationsEnabled()) return true
    return nm.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE
}

/** "Remote access is on" while waiting; "*Computer* is connected" with End session now during a session. */
fun remoteNotification(context: Context, state: RemoteState): Notification {
    val open = PendingIntent.getActivity(
        context, 0, context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent(),
        PendingIntent.FLAG_IMMUTABLE,
    )
    val builder = Notification.Builder(context, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
        .setContentIntent(open)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
    return when (state) {
        is RemoteState.InSession -> {
            val end = PendingIntent.getService(
                context, 1,
                Intent(context, RemoteAccessService::class.java).setAction(ACTION_END_SESSION),
                PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setContentTitle("${state.computer.name} is connected")
                .setContentText("It can use this device's debugging (adb) remotely.")
                .addAction(Notification.Action.Builder(null, "End session now", end).build())
                .build()
        }
        is RemoteState.Online -> builder.setContentTitle("Remote access is on")
            .setContentText("Linked computers can reach this device.").build()
        RemoteState.Starting -> builder.setContentTitle("Remote access is turning on…").build()
        RemoteState.Off -> builder.setContentTitle("Remote access").setContentText("Waiting for setup over USB").build()
    }
}
