package com.programmersbox.scrcpyviewer.capture.remote

import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.programmersbox.scrcpyviewer.capture.remote.restore.KEY_PAIR_CODE
import com.programmersbox.scrcpyviewer.capture.remote.restore.TurnOnState
import com.programmersbox.scrcpyviewer.capture.remote.restore.adbTurnOn
import com.programmersbox.scrcpyviewer.capture.remote.restore.showPairNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Takes the pairing code typed into the pairing notification's reply and hands it to the running turn-on run. Not
 * exported: only the notification's explicit PendingIntent reaches it.
 */
class PairCodeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_PAIR_CODE)?.toString() ?: return
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val turnOn = adbTurnOn(app)
                turnOn.code(code)
                // Ends the reply's spinner; a wrong code then replaces the text, success takes it away.
                (turnOn.state.value as? TurnOnState.WaitingForCode)?.let { showPairNotification(app, it.problem) }
            } finally {
                pending.finish()
            }
        }
    }
}
