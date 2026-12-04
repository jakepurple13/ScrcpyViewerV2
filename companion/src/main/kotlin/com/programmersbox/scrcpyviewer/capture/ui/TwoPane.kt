package com.programmersbox.scrcpyviewer.capture.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.programmersbox.scrcpyviewer.capture.CaptureState
import com.programmersbox.scrcpyviewer.capture.R
import com.programmersbox.scrcpyviewer.capture.remote.CodeLinker
import com.programmersbox.scrcpyviewer.capture.remote.NavRow
import com.programmersbox.scrcpyviewer.capture.remote.RemoteState
import com.programmersbox.scrcpyviewer.capture.remote.RemoteView
import com.programmersbox.scrcpyviewer.capture.remote.aboutText
import com.programmersbox.scrcpyviewer.capture.remote.linkedHeader
import com.programmersbox.scrcpyviewer.capture.remote.navRows
import com.programmersbox.scrcpyviewer.capture.remote.remoteFooter

/** The tablet's panes, in the left pane's order. */
enum class CompanionPane { Remote, Capture, About }

/** Windows at least this wide show two panes; narrower ones show the phone layout. */
const val TWO_PANE_MIN_WIDTH_DP = 840

/** Test tag prefix of the left pane's rows; the pane's name follows. */
const val NAV_TAG = "nav-"

private const val NAV_ROW_HEIGHT = 72
private const val NAV_ROW_GAP = 6

/** What the home screen asks of the activity. */
data class HomeActions(
    val onStop: () -> Unit,
    val onUninstall: () -> Unit,
    val onSaveCert: () -> Unit,
    val onOpenSecuritySettings: () -> Unit,
)

/**
 * The companion's screen. The window's width (measured with [BoxWithConstraints] at the root, before the system bar
 * padding) picks the layout: two panes from [TWO_PANE_MIN_WIDTH_DP], the phone layout below. Crossing the line while
 * resizing (split screen) fades one layout into the other; the selected pane and the certificate help page live above
 * both, so they survive the swap and rotation.
 */
@Composable
fun CompanionHome(
    capture: CaptureState,
    certState: CertState,
    appLabel: (String) -> String,
    remoteView: RemoteView,
    linker: CodeLinker?,
    remoteActions: RemoteSectionActions,
    version: String,
    actions: HomeActions,
) {
    var selected by rememberSaveable { mutableStateOf(CompanionPane.Remote) }
    var showHelp by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showHelp) { showHelp = false }
    val help: @Composable () -> Unit = {
        CertHelpScreen(onBack = { showHelp = false }, onSave = actions.onSaveCert, onOpenSettings = actions.onOpenSecuritySettings)
    }
    val capturePane: @Composable (Boolean) -> Unit = { header ->
        CapturePane(capture, certState, appLabel, actions.onStop, onOpenCertHelp = { showHelp = true }, header = header)
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val wide = maxWidth >= TWO_PANE_MIN_WIDTH_DP.dp
        AnimatedContent(
            targetState = wide,
            transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) },
            label = "layout",
        ) { twoPanes ->
            if (twoPanes) {
                TwoPaneHome(
                    selected = selected,
                    onSelect = { selected = it; showHelp = false },
                    header = linkedHeader(remoteView.computers),
                    rows = navRows(remoteView, capture, version),
                    lit = setOfNotNull(
                        CompanionPane.Remote.takeIf { remoteView.state != RemoteState.Off },
                        CompanionPane.Capture.takeIf { capture is CaptureState.Watching },
                    ),
                    modifier = Modifier.safeDrawingPadding(),
                ) { pane ->
                    when (pane) {
                        CompanionPane.Remote -> RemotePane(remoteView, linker, remoteActions)
                        CompanionPane.Capture -> AnimatedContent(
                            targetState = showHelp,
                            transitionSpec = { pageTransition(toHelp = targetState) },
                            label = "captureHelp",
                        ) { h -> if (h) help() else capturePane(false) }
                        CompanionPane.About -> AboutPane(aboutText(screenKind(), remoteView.relay), actions.onUninstall)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                    AppBar(linkedHeader(remoteView.computers))
                    AnimatedContent(
                        targetState = showHelp,
                        transitionSpec = { pageTransition(toHelp = targetState) },
                        label = "page",
                        modifier = Modifier.weight(1f),
                    ) { h ->
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                            if (h) {
                                help()
                            } else {
                                CaptureHome(
                                    state = capture,
                                    certState = certState,
                                    appLabel = appLabel,
                                    onStop = actions.onStop,
                                    onOpenCertHelp = { showHelp = true },
                                    onUninstall = actions.onUninstall,
                                    footer = remoteFooter(version),
                                    relay = remoteView.relay,
                                    remote = { RemoteSection(remoteView, linker, remoteActions) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Two panes, as the Tablet mockup: the app name, [header] ("Linked to …") and one row per [CompanionPane] on the left
 * (label from [rows], a dot lit for [lit] panes), the [selected] pane on the right under its title. The highlight
 * slides between rows on a spring; the right pane crossfades with a short slide.
 */
@Composable
fun TwoPaneHome(
    selected: CompanionPane,
    onSelect: (CompanionPane) -> Unit,
    header: String?,
    rows: List<NavRow>,
    lit: Set<CompanionPane>,
    modifier: Modifier = Modifier,
    pane: @Composable (CompanionPane) -> Unit,
) {
    Row(modifier.fillMaxSize()) {
        Column(
            Modifier.width(300.dp).fillMaxHeight().background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(horizontal = 16.dp, vertical = 28.dp),
        ) {
            Text(
                "Scrcpy Vwr Companion",
                Modifier.padding(horizontal = 12.dp),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Subtitle(header, Modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp))
            Box(Modifier.padding(top = 18.dp).fillMaxWidth()) {
                val top by animateDpAsState(
                    (selected.ordinal * (NAV_ROW_HEIGHT + NAV_ROW_GAP)).dp,
                    spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow),
                    label = "navHighlight",
                )
                Box(
                    Modifier.offset(y = top).fillMaxWidth().height(NAV_ROW_HEIGHT.dp).clip(RoundedCornerShape(20.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer),
                )
                Column(verticalArrangement = Arrangement.spacedBy(NAV_ROW_GAP.dp)) {
                    CompanionPane.entries.forEachIndexed { i, p ->
                        val row = rows.getOrNull(i) ?: return@forEachIndexed
                        NavRowItem(row, p == selected, p in lit, Modifier.testTag(NAV_TAG + p.name)) { onSelect(p) }
                    }
                }
            }
        }
        AnimatedContent(
            targetState = selected,
            transitionSpec = { paneTransition(forward = targetState.ordinal > initialState.ordinal) },
            label = "pane",
            modifier = Modifier.weight(1f).fillMaxHeight(),
        ) { p ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 40.dp, vertical = 32.dp),
            ) {
                Column(Modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    rows.getOrNull(p.ordinal)?.let {
                        Text(it.label, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                    }
                    pane(p)
                }
            }
        }
    }
}

@Composable
private fun NavRowItem(row: NavRow, selected: Boolean, lit: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val labelColor by animateColorAsState(
        if (selected) scheme.onSecondaryContainer else scheme.onSurface, tween(250), label = "navLabel",
    )
    val tile by animateColorAsState(if (lit) scheme.primaryContainer else scheme.surfaceContainerHighest, tween(350), label = "navTile")
    val dot by animateColorAsState(if (lit) scheme.primary else scheme.outline, tween(350), label = "navDot")
    Row(
        modifier.fillMaxWidth().height(NAV_ROW_HEIGHT.dp).clip(RoundedCornerShape(20.dp))
            .selectable(selected = selected, role = Role.Tab, onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(tile), contentAlignment = Alignment.Center) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
        }
        Column(Modifier.weight(1f)) {
            Text(
                row.label, maxLines = 1, overflow = TextOverflow.Ellipsis, color = labelColor,
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            )
            // The status line crossfades when it changes ("Off" to "Online").
            AnimatedContent(
                targetState = row.status,
                transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) },
                label = "navStatus",
            ) { status ->
                Text(
                    status, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun paneTransition(forward: Boolean): ContentTransform {
    val sign = if (forward) 1 else -1
    return (slideInHorizontally(spring(0.85f, Spring.StiffnessMediumLow)) { sign * it / 16 } + fadeIn(tween(200)))
        .togetherWith(slideOutHorizontally(tween(120)) { -sign * it / 24 } + fadeOut(tween(120)))
}

/** "Linked to …" under the app name; kept while it folds away, so the line doesn't blank before it leaves. */
@Composable
private fun Subtitle(subtitle: String?, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf(subtitle.orEmpty()) }
    if (subtitle != null) shown = subtitle
    AnimatedVisibility(
        visible = subtitle != null,
        enter = fadeIn(tween(200)) + expandVertically(),
        exit = fadeOut(tween(120)) + shrinkVertically(),
    ) {
        Text(shown, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The phone layout's app bar: the launcher icon, the app name and [subtitle]. */
@Composable
private fun AppBar(subtitle: String?) {
    Row(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // The launcher icon's layers. A launcher shows about 72 of the layers' 108 dp, so the foreground is drawn at
        // 108/72 of the tile and clipped, giving the phones the same share of the tile as on the home screen.
        Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
            Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.matchParentSize())
            Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.requiredSize(45.dp))
        }
        Column {
            Text("Scrcpy Vwr Companion", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Subtitle(subtitle)
        }
    }
}
