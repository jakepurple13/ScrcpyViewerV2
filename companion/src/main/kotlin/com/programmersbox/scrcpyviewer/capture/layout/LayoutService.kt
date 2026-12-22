package com.programmersbox.scrcpyviewer.capture.layout

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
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
    @Volatile private var link: LayoutLink? = null
    private val reader = Executors.newSingleThreadExecutor { Thread(it, "layout-dump").apply { isDaemon = true } }
    private val requests = LayoutRequests(dump = ::dump, send = { link?.sendLine(it) })
    private val throttle = ChangeThrottle(now = System::currentTimeMillis)
    private val handler = Handler(Looper.getMainLooper())
    private val offOnDisconnectStore by lazy {
        val prefs = getSharedPreferences("layout", MODE_PRIVATE)
        object : FlagStore {
            override var offOnDisconnect: Boolean
                get() = prefs.getBoolean("offOnDisconnect", false)
                set(value) = prefs.edit().putBoolean("offOnDisconnect", value).apply()
        }
    }
    private val offOnDisconnect by lazy {
        OffOnDisconnect(
            store = offOnDisconnectStore,
            isConnected = { link?.connected == true },
            schedule = { delay, action ->
                val r = Runnable(action)
                handler.postDelayed(r, delay)
                Cancel { handler.removeCallbacks(r) }
            },
            turnOff = ::disableSelf,
        )
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        // Armed before the socket opens, so a desktop that connects at once cancels it rather than racing it.
        offOnDisconnect.onServiceConnected()
        synchronized(SOCKET_LOCK) {
            // An instance Android has given up on (its process killed by an update, then the service turned on again)
            // may never get onUnbind and would keep the socket: the newest instance takes it over.
            openLink?.close()
            val opened = runCatching {
                LayoutLink(
                    onMessage = ::onMessage,
                    onConnect = offOnDisconnect::onClientConnected,
                    onDisconnect = offOnDisconnect::onClientGone,
                )
            }.onFailure { Log.e(TAG, "couldn't open the layout socket", it) }.getOrNull()
            // Set before accepting, so a desktop that connects at once gets its Hello answered.
            link = opened
            openLink = opened
            opened?.start()
            // On only once the socket is open: otherwise the card says it couldn't, instead of a false On.
            LayoutStatusHolder.set(this, statusAfterOpen(opened != null, offOnDisconnectStore.offOnDisconnect))
        }
    }

    private fun onMessage(m: LayoutMessage) {
        when (m) {
            is LayoutMessage.Hello -> {
                offOnDisconnect.onHello(m.offOnDisconnect)
                LayoutStatusHolder.set(this, LayoutStatus.On(m.computer, m.offOnDisconnect))
                link?.send(LayoutMessage.Hello(appVersion()))
            }
            is LayoutMessage.Dump -> reader.execute { requests.handle(m) }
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

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val l = link ?: return
        if (l.connected && throttle.shouldSend()) l.send(LayoutMessage.Changed(System.currentTimeMillis()))
    }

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
        handler.removeCallbacksAndMessages(null)
        LayoutStatusHolder.clear(this)
        // Safe twice (onUnbind, then onDestroy). A Dump arriving after this is rejected, which the link logs.
        reader.shutdownNow()
        synchronized(SOCKET_LOCK) {
            link?.close()
            if (openLink === link) openLink = null
            link = null
        }
    }

    private companion object {
        val SOCKET_LOCK = Any()

        /** The link holding [com.programmersbox.scrcpyviewer.capture.protocol.LAYOUT_SOCKET] in this process. */
        var openLink: LayoutLink? = null
    }

    private fun appVersion(): String =
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()
}
