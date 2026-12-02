package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.ui.window.ObjC
import com.programmersbox.scrcpyviewer.ui.window.ScreenArea
import com.programmersbox.scrcpyviewer.ui.window.ScreenGeometry
import com.programmersbox.scrcpyviewer.ui.window.screenFor
import com.sun.jna.Pointer
import dev.nucleusframework.application.NucleusWindow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.awt.Rectangle
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.math.roundToInt

/**
 * A [TaoMirrorWindowHandle] for [window], with its native handles read in an effect ([TaoMirrorWindowHandle.resolveNative]),
 * never during composition: Nucleus 3 recomposes inside Tao's resize callback while holding the window's native lock, and
 * reading `nsWindowHandle` or `nativeHandle` there takes that lock again and hangs the main thread.
 */
@Composable
fun rememberTaoMirrorWindowHandle(window: NucleusWindow, geometry: ScreenGeometry): TaoMirrorWindowHandle {
    val handle = remember(window) { TaoMirrorWindowHandle(window, geometry) }
    LaunchedEffect(handle) { handle.resolveNative() }
    return handle
}

/**
 * A [MirrorWindowHandle] over a Nucleus window on the Tao backend. Tao reads bounds in physical pixels and sets them in
 * points: [NucleusWindow.boundsOnScreen] converts the former, so everything here is in window units (points).
 */
class TaoMirrorWindowHandle(private val window: NucleusWindow, private val geometry: ScreenGeometry) : MirrorWindowHandle {
    private val tao = window.unsafe.taoWindow
    private val focusChanges = MutableSharedFlow<Boolean>(extraBufferCapacity = 16)
    private val moves = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    // Read once by [resolveNative]; null until then (see [rememberTaoMirrorWindowHandle]).
    @Volatile
    private var ns: Pointer? = null

    @Volatile
    private var win: Pointer? = null

    @Volatile
    private var aspect: MacAspectLock? = null

    // Shown / hidden as Tao reports it; off macOS, where there is no NSWindow to ask. A window shown before this
    // handle existed sent its event already, so start from "shown".
    @Volatile
    private var shownFlag = true

    init {
        // Tao's listeners are multicast and live as long as the window.
        tao?.onFocusChanged { focusChanges.tryEmit(it) }
        tao?.onShown { shownFlag = true }
        tao?.onWillHide { shownFlag = false }
        // contentAspectRatio is exact for the width it was computed at; recompute it after every step of a resize.
        tao?.onResized { _, _ ->
            aspect?.reapply()
            refreshBounds()
            moves.tryEmit(Unit)
        }
        tao?.onMoved { _, _ ->
            refreshBounds()
            moves.tryEmit(Unit)
        }
    }

    // Nucleus 3 renders a frame inside Tao's resize callback while holding the window's native lock, and every native
    // window call (bounds, handles) takes that lock: called from that frame (a bounds animation's next step), it hangs
    // the main thread. So reads come from this copy, and native reads and writes are posted to run after the callback.
    @Volatile
    private var cachedBounds: Rectangle? = null

    // Writes posted and not yet applied: a refresh meanwhile would put back the bounds they replace.
    private val pendingWrites = AtomicInteger()

    override var bounds: Rectangle
        get() = cachedBounds?.let(::Rectangle) ?: readBounds()?.also { cachedBounds = it } ?: Rectangle()
        set(value) {
            val t = tao ?: return
            val target = Rectangle(value)
            cachedBounds = target
            pendingWrites.incrementAndGet()
            postToMain {
                try {
                    t.setOuterPosition(target.x.toDouble(), target.y.toDouble())
                    t.setInnerSize(target.width.toDouble(), target.height.toDouble())
                } finally {
                    pendingWrites.decrementAndGet()
                }
            }
        }

    private fun readBounds(): Rectangle? = window.boundsOnScreen()
        ?.let { Rectangle(it.x.roundToInt(), it.y.roundToInt(), it.width.roundToInt(), it.height.roundToInt()) }

    /** Re-reads the bounds after Tao's callback returns (a user drag or an OS move), unless our own writes are queued. */
    private fun refreshBounds() {
        postToMain { if (pendingWrites.get() == 0) readBounds()?.let { cachedBounds = it } }
    }

    override val size: IntSize get() = bounds.let { IntSize(it.width, it.height) }

    override val isShowing: Boolean
        get() {
            val ns = nsWindow ?: return shownFlag && bounds.width > 0
            return runCatching { ObjC.msgBool(ns, "isVisible") }.getOrDefault(shownFlag)
        }

    override val boundsChanges: Flow<Unit> = moves.asSharedFlow()
    override val focused: StateFlow<Boolean> = window.focusFlow
    override val focusEvents: SharedFlow<Boolean> = focusChanges.asSharedFlow()

    override val nsWindow: Pointer? get() = ns

    override val hwnd: Pointer? get() = win

    /**
     * Reads the window's NSWindow (macOS) or HWND (Windows) once. Call it outside composition and outside Tao callbacks
     * (an effect): the read takes the window's native lock, which Tao holds while it renders a resize step.
     */
    fun resolveNative() {
        if (Os.isMac && ns == null) {
            ns = tao?.nsWindowHandle?.takeIf { it != 0L }?.let(::Pointer)
            aspect = ns?.let(::MacAspectLock)
        }
        if (Os.isWindows && win == null) win = tao?.nativeHandle?.takeIf { it != 0L }?.let(::Pointer)
        if (cachedBounds == null) cachedBounds = readBounds()
    }

    override fun toFront() {
        window.toFront()
        window.requestFocus()
    }

    override fun screen(): ScreenArea? = screenFor(bounds, geometry.screens())

    // Nucleus draws the title bar in Compose, so the content (Compose's root) starts at the window's top-left.
    override fun contentOrigin(): IntOffset = bounds.let { IntOffset(it.x, it.y) }

    override fun lockAspect(lock: AspectLock?): Boolean {
        val a = aspect ?: return false
        a.set(lock)
        return true
    }
}

/**
 * The live aspect ratio lock on macOS: NSWindow's `contentAspectRatio`, which AppKit holds during a live resize. The
 * ratio covers the whole content view (Nucleus' title bar included), so a fixed ratio is exact at one width only: it
 * is computed from the current width and set again after every resize step ([reapply]), so the stage stays at the
 * frame's aspect throughout the drag. Null clears it (`contentResizeIncrements` 1 x 1 replaces the ratio).
 */
private class MacAspectLock(private val nsWindow: Pointer) {
    @Volatile
    private var lock: AspectLock? = null

    fun set(value: AspectLock?) {
        if (value == lock) return
        lock = value
        apply(value)
    }

    fun reapply() {
        lock?.let(::apply)
    }

    private fun apply(value: AspectLock?) {
        ObjC.onMain {
            if (value == null) {
                ObjC.msgVoid(nsWindow, "setContentResizeIncrements:", ObjC.NSSize(1.0, 1.0))
                return@onMain
            }
            // The lock is in outer sizes; AppKit's ratio is the content view's, which may leave out a native title bar.
            val frame = ObjC.msgRect(nsWindow, "frame")
            val content = ObjC.msgPtr(nsWindow, "contentView")?.let { ObjC.msgRect(it, "frame") } ?: return@onMain
            if (frame[2] <= value.chromeWidth + 1) return@onMain
            val contentHeight = value.outerHeight(frame[2]) - (frame[3] - content[3])
            if (content[2] <= 0 || contentHeight <= 0) return@onMain
            ObjC.msgVoid(nsWindow, "setContentAspectRatio:", ObjC.NSSize(content[2], contentHeight))
        }
    }
}

/**
 * Runs [block] on the UI thread after the current native callback returns: the AppKit main queue on macOS, Nucleus'
 * Tao main dispatcher (Dispatchers.Main under nucleusApplication) elsewhere.
 */
private fun postToMain(block: () -> Unit) {
    if (Os.isMac) ObjC.onMain(block) else Dispatchers.Main.dispatch(EmptyCoroutineContext, Runnable(block))
}
