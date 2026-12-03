package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.HorizontalScrollbar
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import androidx.compose.foundation.verticalScroll
import com.programmersbox.scrcpyviewer.ui.theme.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.media.VideoFrame
import com.programmersbox.scrcpyviewer.scrcpy.SessionStatus
import com.programmersbox.scrcpyviewer.ui.common.CLOSE_MILLIS
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedAccelerate
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import androidx.compose.ui.input.key.type
import com.programmersbox.scrcpyviewer.ui.theme.LocalNeonGlow
import com.programmersbox.scrcpyviewer.ui.theme.drawNeonFrame
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The full radius of the show-touches release ring. */
private val CLICK_RING_RADIUS = 28.dp

/** Pixels a Shift + wheel notch pans the zoomed stage. */
private const val PAN_PX_PER_NOTCH = 60f

@Composable
internal fun Stage(
    state: MirrorUiState,
    frame: State<VideoFrame?>,
    latestFrame: () -> VideoFrame?,
    onPointer: (PointerEvent) -> Unit,
    onViewSize: (IntSize) -> Unit,
    clickIndicator: ClickIndicator?,
    onViewOrigin: (Offset) -> Unit = {},
    followIndicator: ClickIndicator? = null,
    onInputDetached: () -> Unit = {},
) {
    val pointer by rememberUpdatedState(onPointer)
    val inputDetached by rememberUpdatedState(onInputDetached)
    // Redraws every frame while a click dot fades out.
    var now by remember { mutableLongStateOf(monotonicMillis()) }
    val releaseTime = clickIndicator?.releaseTime
    val followReleaseTime = followIndicator?.releaseTime
    LaunchedEffect(clickIndicator, releaseTime, followIndicator, followReleaseTime) {
        if (clickIndicator == null && followIndicator == null) return@LaunchedEffect
        do {
            withFrameNanos { now = monotonicMillis() }
        } while (clickIndicator?.isFading(now) == true || followIndicator?.isFading(now) == true)
    }
    val dotColor = MaterialTheme.colorScheme.primary
    val dotRing = MaterialTheme.colorScheme.onPrimary
    val glow = LocalNeonGlow.current?.takeIf { it.strength > 0f }
    fun DrawScope.drawClickDot(indicator: ClickIndicator? = clickIndicator) {
        val dot = indicator?.state(now) ?: return
        dot.ring?.let { ring ->
            // The release ripple: grows out of the dot and fades.
            drawCircle(
                dotColor.copy(alpha = ring.alpha), radius = CLICK_RING_RADIUS.toPx() * ring.radiusFraction,
                center = dot.position, style = Stroke(2.dp.toPx()),
            )
        }
        if (dot.alpha <= 0f) return
        val radius = 12.dp.toPx() * dot.scale
        drawCircle(dotColor.copy(alpha = 0.4f * dot.alpha), radius = radius, center = dot.position)
        // A thin light ring keeps the dot visible on content close to the primary color.
        drawCircle(dotRing.copy(alpha = 0.6f * dot.alpha), radius = radius, center = dot.position, style = Stroke(1.5.dp.toPx()))
    }
    // Set by the zoomed stage: pans it by a wheel delta and tells whether it could.
    val pan = remember { arrayOfNulls<(Offset) -> Boolean>(1) }
    val input = Modifier.onGloballyPositioned { onViewOrigin(it.positionInWindow()) }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                // Shift + wheel pans a zoomed stage that is larger than the window; any other wheel goes to the device.
                val scrolled = event.changes.firstOrNull()?.scrollDelta
                if (event.type == PointerEventType.Scroll && event.keyboardModifiers.isShiftPressed && scrolled != null &&
                    pan[0]?.invoke(scrolled) == true
                ) {
                    event.changes.forEach { it.consume() }
                    continue
                }
                pointer(event)
                event.changes.forEach { it.consume() }
            }
        }
    }
    val orientation = state.orientation
    val fs = state.frameSize?.let(orientation::orientedSize)
    val zoom = state.zoom
    // Only whether there is a frame is read here (it changes once per session), never the frame itself.
    val hasFrame by remember(frame) { derivedStateOf { frame.value != null } }
    val disconnected = state.disconnected
    val waiting = !disconnected && (state.status == SessionStatus.Connecting || state.frameSize == null)
    val stretch = state.stretch && zoom == null
    // The pointer input sits on the Fit canvas or on the zoomed one. Switching between them (Cmd/Ctrl+0, zooming in
    // from Fit, the first frame's zoom) disposes the node that saw a press, so its release never comes: held buttons
    // are released here, as is everything when the stage goes.
    val fitCanvas = zoom == null || fs == null
    DisposableEffect(fitCanvas) { onDispose { inputDetached() } }
    val motion = rememberStageMotion(
        revealed = hasFrame && !waiting,
        disconnected = disconnected,
        frameSize = fs,
        flip = orientation.flip,
        latestFrame = latestFrame,
        orientation = orientation,
        oldImageSize = { old, canvas ->
            if (zoom != null) {
                Size(old.width * zoom, old.height * zoom)
            } else {
                InputMapper.contentRect(old, Rect(0f, 0f, canvas.width.toFloat(), canvas.height.toFloat()), stretch).size
            }
        },
    )
    if (zoom == null || fs == null) {
        SideEffect { pan[0] = null }
        Canvas(
            Modifier.fillMaxSize().onSizeChanged(onViewSize).then(input).clipToBounds()
                .stageMotionLayer(motion) { size -> fs?.let { InputMapper.contentRect(it, Rect(Offset.Zero, size), stretch) } ?: Rect(Offset.Zero, size) },
        ) {
            frame.value // subscribe: a new frame redraws
            if (glow != null && fs != null) drawNeonFrame(InputMapper.contentRect(fs, Rect(0f, 0f, size.width, size.height), stretch), glow)
            drawLatestFrame(latestFrame, FilterQuality.Low, orientation, greyColorFilter(motion.grey.value)) { f ->
                InputMapper.contentRect(orientation.orientedSize(IntSize(f.width, f.height)), Rect(0f, 0f, size.width, size.height), state.stretch)
            }
            drawClickDot()
            drawClickDot(followIndicator)
        }
    } else {
        // Zoomed: the canvas is the image at that scale (one frame pixel is `zoom` screen pixels), centred in the
        // stage while smaller and scrolled by the scroll bars while larger. Pointer positions are canvas-local, so
        // the scroll offset is already in them and the mapper's view rect is the canvas itself.
        val density = LocalDensity.current
        val v = rememberScrollState()
        val h = rememberScrollState()
        val panScope = rememberCoroutineScope()
        SideEffect {
            pan[0] = { d ->
                val can = v.maxValue > 0 || h.maxValue > 0
                if (can) panScope.launch {
                    h.scrollBy(d.x * PAN_PX_PER_NOTCH)
                    v.scrollBy(d.y * PAN_PX_PER_NOTCH)
                }
                can
            }
        }
        val onSurface = MaterialTheme.colorScheme.onSurface
        val barStyle = LocalScrollbarStyle.current.copy(
            thickness = 10.dp,
            unhoverColor = onSurface.copy(alpha = 0.38f),
            hoverColor = onSurface.copy(alpha = 0.7f),
        )
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val stageW = maxWidth
            val stageH = maxHeight
            Box(
                Modifier.fillMaxSize().verticalScroll(v).horizontalScroll(h),
            ) {
                Box(Modifier.widthIn(min = stageW).heightIn(min = stageH), contentAlignment = Alignment.Center) {
                    Canvas(
                        Modifier.size(with(density) { DpSize((fs.width * zoom).toDp(), (fs.height * zoom).toDp()) })
                            .onSizeChanged(onViewSize).then(input)
                            .stageMotionLayer(motion) { size -> Rect(Offset.Zero, size) },
                    ) {
                        frame.value // subscribe: a new frame redraws
                        val quality = if (zoom >= 1f) FilterQuality.None else FilterQuality.Low
                        drawLatestFrame(latestFrame, quality, orientation, greyColorFilter(motion.grey.value)) { Rect(0f, 0f, size.width, size.height) }
                        drawClickDot()
                        drawClickDot(followIndicator)
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(v), Modifier.align(Alignment.CenterEnd).fillMaxHeight(), style = barStyle)
            HorizontalScrollbar(rememberScrollbarAdapter(h), Modifier.align(Alignment.BottomCenter).fillMaxWidth(), style = barStyle)
        }
    }
}

/**
 * Draws the latest frame inside [VideoFrame.use], so a released bitmap is never touched. A frame released between
 * the read and the draw (a newer one was just published) is retried with the newer one.
 *
 * [placement] gives the rectangle of the image as displayed; with an [orientation] the frame is drawn flipped
 * (first) and rotated about that rectangle's centre, like `SDL_RenderTextureRotated` in v5.0 `screen.c`.
 * [colorFilter] greys a disconnected frame ([greyColorFilter]); null on a live stage.
 */
private fun DrawScope.drawLatestFrame(
    latest: () -> VideoFrame?,
    quality: FilterQuality,
    orientation: DisplayOrientation,
    colorFilter: ColorFilter?,
    placement: (VideoFrame) -> Rect,
) {
    repeat(3) {
        val f = latest() ?: return
        val drawn = f.use { bitmap ->
            val dst = placement(f)
            // The un-rotated frame rectangle, centred on dst.
            val w = if (orientation.swaps) dst.height else dst.width
            val h = if (orientation.swaps) dst.width else dst.height
            val center = dst.center
            val offset = IntOffset((center.x - w / 2f).roundToInt(), (center.y - h / 2f).roundToInt())
            val size = IntSize(w.roundToInt(), h.roundToInt())
            withTransform({
                if (orientation.quarterTurns != 0) rotate(orientation.degrees, center)
                if (orientation.flip) scale(-1f, 1f, center)
            }) {
                drawImage(bitmap.asComposeImageBitmap(), dstOffset = offset, dstSize = size, filterQuality = quality, colorFilter = colorFilter)
            }
        }
        if (drawn != null) return
    }
}

/** The connecting skeleton fades out over this long as the first frame comes in. */
internal const val SKELETON_OUT_MILLIS = 140

/** The Disconnected scrim fades in over this long; the card follows [CARD_DELAY_MILLIS] later, over [CARD_IN_MILLIS]. */
internal const val SCRIM_IN_MILLIS = 300
internal const val CARD_DELAY_MILLIS = 120
private const val CARD_IN_MILLIS = 360

/** How far the Disconnected card rises as it fades in. */
private val CARD_RISE = 24.dp

/** Shown in an AnimatedVisibility: the scrim fades with it, the card rises in a little after it (and drops out first). */
@Composable
internal fun AnimatedVisibilityScope.DisconnectedScrim(state: MirrorUiState, onReconnect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val rise = with(density) { CARD_RISE.roundToPx() }
    Box(Modifier.fillMaxSize().background(colors.scrim.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
        Surface(
            shape = styledCorner(16.dp),
            color = colors.surfaceContainerHigh,
            tonalElevation = 3.dp,
            // A margin from the stage's edges when the stage is narrower than the card.
            modifier = Modifier.padding(horizontal = 16.dp).animateEnterExit(
                enter = slideInVertically(tween(CARD_IN_MILLIS, CARD_DELAY_MILLIS, EmphasizedDecelerate)) { rise } +
                    fadeIn(tween(CARD_IN_MILLIS, CARD_DELAY_MILLIS, EmphasizedDecelerate)),
                exit = slideOutVertically(tween(CLOSE_MILLIS, easing = EmphasizedAccelerate)) { rise } +
                    fadeOut(tween(CLOSE_MILLIS, easing = EmphasizedAccelerate)),
            ),
        ) {
            Column(
                // 260 dp, or narrower on a narrow stage.
                Modifier.padding(horizontal = 24.dp, vertical = 20.dp).widthIn(max = 260.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Disconnected", style = MaterialTheme.typography.titleMedium)
                state.error?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 4)
                }
                if (!state.canReconnect) {
                    Text("Waiting for the device…", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                Spacer(Modifier.height(4.dp))
                Button(onClick = onReconnect, enabled = state.canReconnect) { Text("Reconnect") }
            }
        }
    }
}
