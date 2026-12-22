package com.programmersbox.scrcpyviewer.capture.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.capture.CaptureState
import com.programmersbox.scrcpyviewer.capture.layout.LayoutStatus
import com.programmersbox.scrcpyviewer.capture.layout.layoutCardText

// Material path data, same glyphs as the approved mockup.
private const val EYE = "M12 4.5C7 4.5 2.73 7.61 1 12c1.73 4.39 6 7.5 11 7.5s9.27-3.11 11-7.5c-1.73-4.39-6-7.5-11-7.5zM12 17a5 5 0 1 1 0-10 5 5 0 0 1 0 10zm0-8a3 3 0 1 0 0 6 3 3 0 0 0 0-6z"
private const val PAUSE = "M6 19h4V5H6v14zm8-14v14h4V5h-4z"
private const val USB_OFF = "M15 7v4h1v2h-3V5h2l-3-4-3 4h2v8H8v-2.07c.7-.37 1.2-1.08 1.2-1.93 0-1.21-.99-2.2-2.2-2.2-1.21 0-2.2.99-2.2 2.2 0 .85.5 1.56 1.2 1.93V13c0 1.11.89 2 2 2h3v3.05c-.71.37-1.2 1.1-1.2 1.95a2.2 2.2 0 0 0 4.4 0c0-.85-.49-1.58-1.2-1.95V15h3c1.11 0 2-.89 2-2v-2h1V7h-4z"
internal const val CERT = "M4 3h16a1 1 0 0 1 1 1v11a1 1 0 0 1-1 1h-5v4l-3-2-3 2v-4H4a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1zm2 4v2h12V7H6zm0 4v2h7v-2H6z"
private const val CHEVRON = "M10 6 8.59 7.41 13.17 12l-4.58 4.59L10 18l6-6z"
private const val DELETE = "M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6v12zM19 4h-3.5l-1-1h-5l-1 1H5v2h14V4z"
private const val INFO = "M11 7h2v2h-2zm0 4h2v6h-2zm1-9C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm0 18c-4.41 0-8-3.59-8-8s3.59-8 8-8 8 3.59 8 8-3.59 8-8 8z"
internal const val BACK = "M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z"
private const val CHECK = "M9 16.17 4.83 12l-1.42 1.41L9 19 21 7l-1.41-1.41z"
internal const val SETTINGS = "M19.14 12.94c.04-.3.06-.61.06-.94 0-.32-.02-.64-.07-.94l2.03-1.58a.49.49 0 0 0 .12-.61l-1.92-3.32a.488.488 0 0 0-.59-.22l-2.39.96c-.5-.38-1.03-.7-1.62-.94l-.36-2.54a.484.484 0 0 0-.48-.41h-3.84c-.24 0-.43.17-.47.41l-.36 2.54c-.59.24-1.13.57-1.62.94l-2.39-.96c-.22-.08-.47 0-.59.22L2.74 8.87c-.12.21-.08.47.12.61l2.03 1.58c-.05.3-.09.63-.09.94s.02.64.07.94l-2.03 1.58a.49.49 0 0 0-.12.61l1.92 3.32c.12.22.37.29.59.22l2.39-.96c.5.38 1.03.7 1.62.94l.36 2.54c.05.24.24.41.48.41h3.84c.24 0 .44-.17.47-.41l.36-2.54c.59-.24 1.13-.56 1.62-.94l2.39.96c.22.08.47 0 .59-.22l1.92-3.32c.12-.22.07-.47-.12-.61l-2.01-1.58zM12 15.6c-1.98 0-3.6-1.62-3.6-3.6s1.62-3.6 3.6-3.6 3.6 1.62 3.6 3.6-1.62 3.6-3.6 3.6z"

internal fun glyph(name: String, path: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = PathParser().parsePathString(path).toNodes(),
        fill = androidx.compose.ui.graphics.SolidColor(Color.Black),
    ).build()

private val EyeIcon = glyph("eye", EYE)
private val PauseIcon = glyph("pause", PAUSE)
private val UsbOffIcon = glyph("usb_off", USB_OFF)
internal val CertIcon = glyph("cert", CERT)
private val ChevronIcon = glyph("chevron", CHEVRON)
private val DeleteIcon = glyph("delete", DELETE)
private val InfoIcon = glyph("info", INFO)
internal val BackIcon = glyph("back", BACK)
private val CheckIcon = glyph("check", CHECK)
internal val SettingsIcon = glyph("settings", SETTINGS)

private val SpringSpec = spring<Float>(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)

/** One row of the watched-apps card. */
data class WatchedApp(val pkg: String, val label: String)

/** What the status card and app list show; the counts come separately so a new request never replays the transition. */
private fun shape(s: CaptureState): CaptureState = when (s) {
    is CaptureState.Watching -> s.copy(counts = emptyMap())
    else -> s
}

/**
 * The home screen. [state] drives the status card; [onStop] stops watching and tells the desktop (also used by OK on
 * the disconnected card, which resets the phone to Idle).
 */
@Composable
fun CaptureHome(
    state: CaptureState,
    certState: CertState,
    appLabel: (String) -> String,
    onStop: () -> Unit,
    onOpenCertHelp: () -> Unit,
    onUninstall: () -> Unit,
    version: String,
    modifier: Modifier = Modifier,
    layout: LayoutStatus = LayoutStatus.Off,
    onOpenLayoutSettings: () -> Unit = {},
) {
    val latest by rememberUpdatedState(state)
    Column(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AnimatedContent(
            targetState = shape(state),
            transitionSpec = { stateTransition() },
            // Watching no app ("Ready") and watching apps are different cards, so picking the first app animates.
            contentKey = { if (it is CaptureState.Watching && it.packages.isEmpty()) "ready" else it::class },
            label = "status",
        ) { shown ->
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                StatusCard(shown, certState, appLabel, onStop)
                if (shown is CaptureState.Watching && shown.packages.isNotEmpty()) {
                    Section("Apps being watched")
                    Card {
                        shown.packages.forEachIndexed { i, pkg ->
                            if (i > 0) Divider()
                            val count = (latest as? CaptureState.Watching)?.counts?.get(pkg) ?: 0
                            AppRow(i, appLabel(pkg), pkg, count)
                        }
                    }
                }
            }
        }
        Section("Live layout")
        Card { LayoutRow(layout, onOpenLayoutSettings) }
        Section("HTTPS")
        Card { CertRow(certState, onOpenCertHelp) }
        Section("About")
        Card {
            InfoRow(
                InfoIcon, "What this app is",
                "Scrcpy Vwr on your computer uses it to show an app’s network requests. It routes only the apps you watch there.",
            )
            Divider()
            InfoRow(
                InfoIcon, "Open-source software",
                "hev-socks5-tunnel, hev-task-system and LibYAML (MIT), lwIP (BSD 3-Clause). " +
                    "Full texts: Scrcpy Vwr › Settings › Help › Open-source licenses",
            )
            Divider()
            InfoRow(DeleteIcon, "Uninstall", "Or use Uninstall in Scrcpy Vwr’s Network tab", accent = true, onClick = onUninstall)
        }
        Text(
            "Version $version · nothing leaves this phone except to the computer it’s plugged into",
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

private fun stateTransition(): ContentTransform =
    (fadeIn(tween(260, delayMillis = 60)) + slideInVertically(spring(0.8f, Spring.StiffnessMediumLow)) { it / 12 })
        .togetherWith(fadeOut(tween(140)) + slideOutVertically(tween(140)) { -it / 20 })

@Composable
private fun StatusCard(state: CaptureState, cert: CertState, label: (String) -> String, onStop: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val (bg, fg, orbBg, orbFg) = when (state) {
        CaptureState.Idle -> listOf(scheme.surfaceContainer, scheme.onSurface, scheme.surfaceContainerHighest, scheme.onSurfaceVariant)
        is CaptureState.Watching -> listOf(scheme.primaryContainer, scheme.onPrimaryContainer, scheme.primary, scheme.onPrimary)
        is CaptureState.Disconnected -> listOf(scheme.errorContainer, scheme.onErrorContainer, scheme.onErrorContainer, scheme.errorContainer)
    }
    val text = statusText(state, cert, label = label)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(bg).padding(18.dp).animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Orb(
                when (state) {
                    CaptureState.Idle -> PauseIcon
                    is CaptureState.Watching -> EyeIcon
                    is CaptureState.Disconnected -> UsbOffIcon
                },
                orbBg, orbFg, pulse = state is CaptureState.Watching && state.packages.isNotEmpty(), ringColor = scheme.primary,
            )
            Column(Modifier.weight(1f)) {
                Text(text.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = fg)
                Text(text.body, style = MaterialTheme.typography.bodyMedium, color = fg.copy(alpha = 0.85f))
            }
        }
        when (state) {
            is CaptureState.Watching ->
                PillButton("Stop watching", PauseIcon, scheme.onPrimaryContainer, scheme.primaryContainer, onStop)
            is CaptureState.Disconnected ->
                PillButton("OK", CheckIcon, scheme.onErrorContainer, scheme.errorContainer, onStop)
            CaptureState.Idle -> Unit
        }
    }
}

@Composable
private fun Orb(icon: ImageVector, bg: Color, fg: Color, pulse: Boolean, ringColor: Color) {
    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
        if (pulse) PulseRing(ringColor)
        Box(Modifier.size(44.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
            Icon(rememberVectorPainter(icon), null, Modifier.size(24.dp), tint = fg)
        }
    }
}

/** Expanding, fading ring behind the orb while watching. */
@Composable
private fun PulseRing(color: Color) {
    val transition = rememberInfiniteTransition(label = "ring")
    val ringScale by transition.animateFloat(
        0.9f, 1.35f, infiniteRepeatable(tween(1800), RepeatMode.Restart), label = "ringScale",
    )
    val ringAlpha by transition.animateFloat(
        0.9f, 0f, infiniteRepeatable(tween(1800), RepeatMode.Restart), label = "ringAlpha",
    )
    Box(Modifier.size(52.dp).scale(ringScale).alpha(ringAlpha).border(2.dp, color, CircleShape))
}

@Composable
private fun PillButton(text: String, icon: ImageVector, fill: Color, content: Color, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = 44.dp).clip(RoundedCornerShape(22.dp)).background(fill)
            .clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(rememberVectorPainter(icon), null, Modifier.size(18.dp), tint = content)
        Spacer(Modifier.width(8.dp))
        Text(text, color = content, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun Section(title: String) {
    Text(
        title.uppercase(),
        Modifier.padding(start = 4.dp, top = 4.dp),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.7.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainer)
            .animateContentSize(),
    ) { content() }
}

@Composable
private fun Divider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
}

@Composable
private fun AppRow(index: Int, label: String, pkg: String, count: Int) {
    val scheme = MaterialTheme.colorScheme
    val (bg, fg) = if (index % 2 == 0) scheme.primaryContainer to scheme.onPrimaryContainer
    else scheme.secondaryContainer to scheme.onSecondaryContainer
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(bg), contentAlignment = Alignment.Center) {
            Text(label.take(1).uppercase(), color = fg, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        }
        Column(Modifier.weight(1f)) {
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(
                pkg, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
            )
        }
        AnimatedCount(count)
    }
}

/** A request count that slides up when it grows. */
@Composable
private fun AnimatedCount(count: Int) {
    AnimatedContent(
        targetState = count,
        transitionSpec = {
            (slideInVertically(tween(260)) { it } + fadeIn(tween(200)))
                .togetherWith(slideOutVertically(tween(260)) { -it } + fadeOut(tween(160)))
        },
        label = "count",
    ) { n ->
        Text(
            n.toString(),
            style = MaterialTheme.typography.labelMedium,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Whether live layout is on; the row opens Android's Accessibility settings, where it's turned on or off. */
@Composable
private fun LayoutRow(status: LayoutStatus, onOpenSettings: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpenSettings).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AnimatedContent(
            targetState = status,
            transitionSpec = { stateTransition() },
            // Keyed by what the card says: the computer's name arriving, or the tick changing, slides like a state change.
            contentKey = { layoutCardText(it) },
            modifier = Modifier.weight(1f),
            label = "layout",
        ) { shown ->
            val (tag, detail) = layoutCardText(shown)
            val on = shown is LayoutStatus.On
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (on) "Reading layouts live" else "Open accessibility settings",
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                    )
                    Text(detail, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                }
                val (bg, fg) = if (on) scheme.primaryContainer to scheme.onPrimaryContainer
                else scheme.surfaceContainerHighest to scheme.onSurfaceVariant
                Text(
                    tag,
                    Modifier.clip(RoundedCornerShape(50)).background(bg).padding(horizontal = 10.dp, vertical = 4.dp),
                    color = fg, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun CertRow(cert: CertState, onOpenHelp: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val (detail, tag) = when (cert) {
        CertState.System -> "System certificate · every app decrypts" to "System"
        CertState.User -> "User certificate · apps that trust user certificates decrypt" to "User"
        CertState.Different -> "A different computer's certificate · set up again for this one" to "Set up"
        CertState.Missing -> "Not installed · only plain HTTP is readable" to "Set up"
    }
    val needsSetup = cert == CertState.Missing || cert == CertState.Different
    val (tagBg, tagFg) = if (cert == CertState.User) scheme.secondaryContainer to scheme.onSecondaryContainer
    else scheme.tertiaryContainer to scheme.onTertiaryContainer
    Row(
        Modifier.fillMaxWidth().then(if (needsSetup) Modifier.clickable(onClick = onOpenHelp) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconTile(CertIcon, scheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text("HTTPS certificate", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        Text(
            tag,
            Modifier.clip(RoundedCornerShape(8.dp)).background(tagBg).padding(horizontal = 8.dp, vertical = 3.dp),
            color = tagFg, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold,
        )
        if (needsSetup) Icon(rememberVectorPainter(ChevronIcon), null, Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
    }
}

@Composable
private fun InfoRow(icon: ImageVector, title: String, detail: String, accent: Boolean = false, onClick: (() -> Unit)? = null) {
    val scheme = MaterialTheme.colorScheme
    val color = if (accent) scheme.primary else scheme.onSurface
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconTile(icon, if (accent) scheme.primary else scheme.onSurfaceVariant)
        Column(Modifier.weight(1f)) {
            Text(title, color = color, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun IconTile(icon: ImageVector, tint: Color) {
    Box(
        Modifier.size(34.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) { Icon(rememberVectorPainter(icon), null, Modifier.size(18.dp), tint = tint) }
}

/** Slide direction for the home / certificate help switch. */
internal fun pageTransition(toHelp: Boolean): ContentTransform {
    val sign = if (toHelp) 1 else -1
    return (slideInHorizontally(spring(0.85f, Spring.StiffnessMediumLow)) { sign * it / 4 } + fadeIn(tween(240)))
        .togetherWith(slideOutHorizontally(tween(200)) { -sign * it / 6 } + fadeOut(tween(160)))
}
