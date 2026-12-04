package com.programmersbox.scrcpyviewer.capture.wear

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.programmersbox.scrcpyviewer.capture.remote.LinkedComputers
import com.programmersbox.scrcpyviewer.capture.remote.RemotePrefs
import java.io.File

/**
 * The Wear OS edition's only screen until its round-screen UI (sub-PR 7): whether remote access is on and how many
 * computers are linked. Setup happens from the desktop over adb.
 */
class StatusActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var linked: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        fun line(size: Float) = TextView(this).apply { textSize = size; gravity = Gravity.CENTER }
        status = line(14f)
        linked = line(12f)
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(pad, pad, pad, pad)
                addView(line(16f).apply { text = "Scrcpy Vwr Companion" })
                addView(status)
                addView(linked)
            },
        )
    }

    override fun onResume() {
        super.onResume()
        val dir = File(filesDir, "remote")
        status.text = if (RemotePrefs(dir).enabled) "Remote access on" else "Remote access off"
        linked.text = "Linked computers: ${LinkedComputers(dir).all.value.size}"
    }
}
