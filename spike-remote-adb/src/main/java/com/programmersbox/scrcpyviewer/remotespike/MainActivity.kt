package com.programmersbox.scrcpyviewer.remotespike

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Starts or stops the tunnel. Relay URL comes from the launching intent (extra "url"), else the last one saved. */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("spike", MODE_PRIVATE)
        intent.getStringExtra("url")?.let { prefs.edit().putString("url", it).apply() }
        val url = prefs.getString("url", null)
        val label = TextView(this).apply {
            text = "Relay: ${url ?: "(none; launch with --es url wss://...)"}\n\nStatus is in the notification."
            setPadding(32, 32, 32, 32)
        }
        val startButton = Button(this).apply {
            text = "Start tunnel"
            setOnClickListener { if (url != null) TunnelService.start(this@MainActivity, url) }
        }
        val stopButton = Button(this).apply {
            text = "Stop tunnel"
            setOnClickListener { TunnelService.stop(this@MainActivity) }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label); addView(startButton); addView(stopButton)
        })
        if (url != null && intent.getBooleanExtra("autostart", false)) TunnelService.start(this, url)
    }
}
