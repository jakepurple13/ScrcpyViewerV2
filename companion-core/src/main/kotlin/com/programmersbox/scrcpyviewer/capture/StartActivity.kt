package com.programmersbox.scrcpyviewer.capture

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * No-UI entry point the desktop runs with `am start -n com.programmersbox.scrcpyviewer.capture/.StartActivity`.
 * `am start-foreground-service` cannot start [CaptureVpnService] (it needs BIND_VPN_SERVICE), so this activity does.
 * Anyone can launch it, but the service routes nothing until a trusted peer sends Start on the control socket.
 */
class StartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startForegroundService(Intent(this, CaptureVpnService::class.java))
        finish()
    }
}
