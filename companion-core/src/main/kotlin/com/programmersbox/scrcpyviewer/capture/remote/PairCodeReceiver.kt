package com.programmersbox.scrcpyviewer.capture.remote

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Will take the pairing code typed into the notification reply. Not exported; empty until the pairing flow lands. */
class PairCodeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Unit
}
