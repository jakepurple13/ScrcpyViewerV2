package com.programmersbox.scrcpyviewer.capture.remote.restore

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import com.programmersbox.scrcpyviewer.capture.remote.PairCodeReceiver

/** The RemoteInput key the pairing code comes back under. */
const val KEY_PAIR_CODE = "pair_code"

internal const val PAIR_NOTIFICATION_ID = 0x504152 // "PAR"
internal const val PAIR_CHANNEL_ID = "remote_setup"

internal const val PAIR_TITLE = "Pair Scrcpy Vwr Companion"
internal const val PAIR_TEXT = "In Wireless debugging, tap Pair device with pairing code, then type the code here."
internal const val PAIR_LABEL = "Pairing code"

/**
 * Asks for Wireless debugging's pairing code with a reply field (phone and watch), so the owner can type it while
 * Settings stays in front. [problem] (a wrong code) replaces the text. Posting again also ends the reply's spinner.
 * Without POST_NOTIFICATIONS the system drops it; nothing throws.
 */
fun showPairNotification(context: Context, problem: String?) {
    val nm = context.getSystemService(NotificationManager::class.java) ?: return
    runCatching {
        nm.createNotificationChannel(NotificationChannel(PAIR_CHANNEL_ID, "Remote access setup", NotificationManager.IMPORTANCE_HIGH))
        // Mutable so the system can add the typed code; explicit (package and class) so only PairCodeReceiver gets it.
        val reply = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, PairCodeReceiver::class.java).setPackage(context.packageName),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val input = RemoteInput.Builder(KEY_PAIR_CODE).setLabel(PAIR_LABEL).build()
        val action = Notification.Action.Builder(null, PAIR_LABEL, reply)
            .addRemoteInput(input)
            .setAllowGeneratedReplies(false)
            .build()
        val text = problem ?: PAIR_TEXT
        val notification = Notification.Builder(context, PAIR_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(PAIR_TITLE)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_STATUS)
            .setOnlyAlertOnce(problem == null)
            .setOngoing(true)
            .addAction(action)
            .build()
        nm.notify(PAIR_NOTIFICATION_ID, notification)
    }
}

/** Takes the pairing notification away (paired, cancelled, or given up). */
fun cancelPairNotification(context: Context) {
    context.getSystemService(NotificationManager::class.java)?.cancel(PAIR_NOTIFICATION_ID)
}
