package com.programmersbox.scrcpyviewer.ui.window

import com.programmersbox.scrcpyviewer.Os
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

private val log = System.getLogger("scrcpyviewer.AppActivation")

/** How long [raiseAboveOtherApps] waits for the app to become active before bouncing its Dock icon. */
internal const val ACTIVATION_WAIT_MS = 500L
private const val ACTIVATION_POLL_MS = 50L

/** `NSInformationalRequest`: the Dock icon bounces once. */
private const val NS_INFORMATIONAL_REQUEST = 10L

/** The app-level calls raising a window above other apps needs. */
internal interface AppFocus {
    /** Asks the system to make this app the active one. It may decline. */
    fun activate()

    suspend fun isActive(): Boolean

    /** Gets the user's attention when the app couldn't come forward (the Dock icon bounces). */
    fun requestAttention()
}

/**
 * Raises a window with [toFront] above the app the user is in (a terminal where an agent asked for it): asks [focus]
 * to activate the app, raises the window, and once the app is active raises it again (the activation lands after
 * the first raise). When the app isn't active within [ACTIVATION_WAIT_MS] the system declined, and the Dock icon
 * bounces instead. Without [focus] (not macOS) raising the window is enough.
 */
internal suspend fun raiseAboveOtherApps(toFront: () -> Unit, focus: AppFocus?) {
    if (focus == null) {
        toFront()
        return
    }
    focus.activate()
    toFront()
    val active = withTimeoutOrNull(ACTIVATION_WAIT_MS) {
        while (!focus.isActive()) delay(ACTIVATION_POLL_MS)
        true
    } == true
    if (active) toFront() else focus.requestAttention()
}

/** Raises a window with [toFront] above whatever app the user is in, as far as the system allows ([raiseAboveOtherApps]). */
suspend fun raiseWindow(toFront: () -> Unit) = raiseAboveOtherApps(toFront, if (Os.isMac) MacAppFocus else null)

/** [AppFocus] through `NSApplication`, on the AppKit main thread. */
private object MacAppFocus : AppFocus {
    private fun app() = ObjC.msgPtr(ObjC.cls("NSApplication"), "sharedApplication")

    override fun activate() {
        runCatching {
            ObjC.onMain {
                val app = app() ?: return@onMain
                // On macOS 14 and later the flag is ignored and this is the cooperative activate: the system may
                // decline while the user works in another app. raiseAboveOtherApps bounces the Dock icon then.
                ObjC.msgVoid(app, "activateIgnoringOtherApps:", true)
            }
        }.onFailure { log.log(System.Logger.Level.WARNING, "Couldn't activate the app", it) }
    }

    override suspend fun isActive(): Boolean {
        val answer = CompletableDeferred<Boolean>()
        runCatching {
            ObjC.onMain { answer.complete(runCatching { app()?.let { ObjC.msgBool(it, "isActive") } == true }.getOrDefault(false)) }
        }.onFailure { return false }
        // The main thread answers in a moment; a busy one counts as not yet active.
        return withTimeoutOrNull(ACTIVATION_POLL_MS * 4) { answer.await() } == true
    }

    override fun requestAttention() {
        runCatching {
            ObjC.onMain {
                val app = app() ?: return@onMain
                ObjC.msgLong(app, "requestUserAttention:", NS_INFORMATIONAL_REQUEST)
            }
        }.onFailure { log.log(System.Logger.Level.WARNING, "Couldn't request the user's attention", it) }
    }
}
