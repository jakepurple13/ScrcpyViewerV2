package com.programmersbox.scrcpyviewer.capture.ui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.programmersbox.scrcpyviewer.capture.CaptureState
import com.programmersbox.scrcpyviewer.capture.CaptureVpnService
import com.programmersbox.scrcpyviewer.capture.MainActivity

const val CAPTURE_NOTIFICATION_ID = 1
private const val CHANNEL_ID = "capture"

/** Idempotent; call before posting. */
fun ensureCaptureChannel(context: Context) {
    context.getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(CHANNEL_ID, "Capture", NotificationManager.IMPORTANCE_LOW),
    )
}

/** Counts only: the notification never lists requests. Stop reuses the service's own stop action. */
fun captureNotification(context: Context, state: CaptureState): Notification {
    val text = statusText(state, CertState.Missing, label = { appLabel(context, it) })
    val title = when (state) {
        is CaptureState.Watching -> "${text.title} for Scrcpy Vwr"
        CaptureState.Idle -> "Waiting for Scrcpy Vwr"
        is CaptureState.Disconnected -> text.title
    }
    val open = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )
    val stop = PendingIntent.getService(
        context, 1, stopIntent(context), PendingIntent.FLAG_IMMUTABLE,
    )
    return Notification.Builder(context, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(title)
        .setContentText(text.body)
        .setContentIntent(open)
        .setOngoing(true)
        .addAction(Notification.Action.Builder(null, "Stop", stop).build())
        .addAction(Notification.Action.Builder(null, "Open", open).build())
        .build()
}

/** The intent the service treats as "stop on the phone": tear down and tell the desktop. */
fun stopIntent(context: Context): Intent =
    Intent(context, CaptureVpnService::class.java).setAction(CaptureVpnService.ACTION_STOP)

/** The installed app's name, or the package name when it is gone. */
fun appLabel(context: Context, pkg: String): String = try {
    val pm = context.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
} catch (_: Exception) {
    pkg
}
