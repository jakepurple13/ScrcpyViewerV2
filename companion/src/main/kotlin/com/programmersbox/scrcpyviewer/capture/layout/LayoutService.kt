package com.programmersbox.scrcpyviewer.capture.layout

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import com.programmersbox.scrcpyviewer.capture.protocol.LayoutMessage
import com.programmersbox.scrcpyviewer.capture.protocol.uiAutomatorXml
import java.util.concurrent.Executors

private const val TAG = "LiveLayout"

/**
 * Live layout: reads the screen for Scrcpy Vwr on the computer, only when it asks over [LayoutLink], and answers in
 * `uiautomator dump`'s XML. Optional: everything on the desktop works without it, just slower.
 */
class LayoutService : AccessibilityService() {
    private var link: LayoutLink? = null
    private val reader = Executors.newSingleThreadExecutor { Thread(it, "layout-dump").apply { isDaemon = true } }

    override fun onServiceConnected() {
        super.onServiceConnected()
        link = runCatching {
            LayoutLink(onMessage = ::onMessage, onConnect = {}, onDisconnect = {}).also { it.start() }
        }.onFailure { Log.e(TAG, "couldn't open the layout socket", it) }.getOrNull()
    }

    private fun onMessage(m: LayoutMessage) {
        when (m) {
            is LayoutMessage.Hello -> link?.send(LayoutMessage.Hello(appVersion()))
            is LayoutMessage.Dump -> reader.execute { link?.send(LayoutMessage.DumpResult(m.id, dump())) }
            else -> Unit
        }
    }

    /**
     * The screen as `uiautomator dump` writes it: the active window's tree, clipped to the display's app area
     * (`Display.getSize`, which leaves out the navigation bar), as uiautomator clips it.
     */
    fun dump(): String {
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val size = Point().also { @Suppress("DEPRECATION") display.getSize(it) }
        val root = rootInActiveWindow ?: error("null root node returned by UiTestAutomationBridge.")
        val node = try {
            root.toLayoutNode(0, size.x, size.y)
        } finally {
            @Suppress("DEPRECATION") root.recycle()
        }
        return uiAutomatorXml(listOf(node), display.rotation)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        shutdown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutdown()
        super.onDestroy()
    }

    private fun shutdown() {
        link?.close()
        link = null
    }

    private fun appVersion(): String =
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
}
