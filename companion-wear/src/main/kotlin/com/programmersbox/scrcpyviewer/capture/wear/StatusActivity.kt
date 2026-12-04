package com.programmersbox.scrcpyviewer.capture.wear

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.programmersbox.scrcpyviewer.capture.remote.CodeLinkState
import com.programmersbox.scrcpyviewer.capture.remote.CodeLinker
import com.programmersbox.scrcpyviewer.capture.remote.REMOTE_UNAVAILABLE
import com.programmersbox.scrcpyviewer.capture.remote.RemotePrefs
import com.programmersbox.scrcpyviewer.capture.remote.codeLinkLines
import com.programmersbox.scrcpyviewer.capture.remote.codeLinker
import com.programmersbox.scrcpyviewer.capture.remote.keepsScreenOn
import com.programmersbox.scrcpyviewer.capture.remote.remoteDir
import com.programmersbox.scrcpyviewer.capture.remote.sharedLinkedComputers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The Wear OS edition's only screen until its round-screen UI (sub-PR 7): whether remote access is on, how many
 * computers are linked, and **Link a computer** with its code, countdown and Allow prompt (spec 5.4).
 */
class StatusActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val linker: CodeLinker? by lazy { codeLinker(this) }
    private lateinit var title: TextView
    private lateinit var big: TextView
    private lateinit var body: TextView
    private lateinit var linked: TextView
    private lateinit var action: Button
    private var asking: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        fun line(size: Float) = TextView(this).apply { textSize = size; gravity = Gravity.CENTER }
        title = line(14f)
        big = line(24f).apply { typeface = Typeface.MONOSPACE }
        body = line(11f)
        linked = line(11f)
        action = Button(this)
        setContentView(
            ScrollView(this).apply {
                addView(
                    LinearLayout(this@StatusActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        setPadding(pad, pad * 2, pad, pad * 2)
                        addView(line(16f).apply { text = "Scrcpy Vwr Companion" })
                        listOf(title, big, body, linked, action).forEach(::addView)
                    },
                )
            },
        )
        val l = linker
        if (l == null) {
            show(CodeLinkState.Unavailable(REMOTE_UNAVAILABLE))
        } else {
            scope.launch { l.state.collect(::show) }
            scope.launch {
                // The countdown.
                while (true) {
                    (l.state.value as? CodeLinkState.Showing)?.let(::show)
                    delay(1_000)
                }
            }
        }
    }

    private fun show(state: CodeLinkState) {
        if (keepsScreenOn(state)) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val on = RemotePrefs(remoteDir(this)).enabled
        val lines = codeLinkLines(state, System.currentTimeMillis(), on)
        if (state !is CodeLinkState.Asking) {
            title.text = lines.title
            big.visibility = if (lines.big == null) View.GONE else View.VISIBLE
            big.text = lines.big.orEmpty()
            body.text = lines.body.joinToString("\n\n")
        }
        linked.text = "Linked computers: ${sharedLinkedComputers(remoteDir(this)).all.value.size}"
        val l = linker
        action.visibility = View.VISIBLE
        when (state) {
            CodeLinkState.Idle -> action.setup("Link a computer") { l?.start(scope) }
            is CodeLinkState.Showing, is CodeLinkState.Asking -> action.setup("Cancel") { l?.stop() }
            is CodeLinkState.Linked -> action.setup("Done") { l?.stop() }
            is CodeLinkState.Unavailable -> action.visibility = View.GONE
        }
        if (state is CodeLinkState.Asking) {
            if (asking == null) {
                asking = AlertDialog.Builder(this)
                    .setTitle(lines.title)
                    .setMessage(lines.body.joinToString("\n"))
                    .setCancelable(false)
                    .setPositiveButton("Allow") { _, _ -> l?.answer(true) }
                    .setNegativeButton("Deny") { _, _ -> l?.answer(false) }
                    .show()
            }
        } else {
            asking?.dismiss()
            asking = null
        }
    }

    private fun Button.setup(label: String, onClick: () -> Unit) {
        text = label
        setOnClickListener { onClick() }
    }

    override fun onResume() {
        super.onResume()
        show(linker?.state?.value ?: CodeLinkState.Unavailable(REMOTE_UNAVAILABLE))
    }

    override fun onStop() {
        super.onStop()
        // A code lives only while its screen shows.
        linker?.stop()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
