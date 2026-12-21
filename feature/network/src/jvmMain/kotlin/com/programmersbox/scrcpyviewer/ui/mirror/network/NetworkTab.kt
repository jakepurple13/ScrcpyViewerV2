package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.APP_VERSION
import com.programmersbox.scrcpyviewer.capture.CompanionStatus
import com.programmersbox.scrcpyviewer.capture.SessionState
import com.programmersbox.scrcpyviewer.capture.harJson
import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import com.programmersbox.scrcpyviewer.database.RootState
import com.programmersbox.scrcpyviewer.ui.common.layoutSpring
import com.programmersbox.scrcpyviewer.ui.common.AdaptiveListDetail
import com.programmersbox.scrcpyviewer.ui.common.EmphasizedDecelerate
import com.programmersbox.scrcpyviewer.ui.common.ListDetailPanes
import com.programmersbox.scrcpyviewer.ui.common.ShareFiles
import com.programmersbox.scrcpyviewer.ui.common.rememberShareLauncher
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.nativeFileDialogs
import com.programmersbox.scrcpyviewer.ui.common.onPickerThread
import com.programmersbox.scrcpyviewer.ui.common.rememberListDetailPanes
import com.programmersbox.scrcpyviewer.ui.common.rememberPickerGuard
import com.programmersbox.scrcpyviewer.ui.theme.AlertDialog
import com.programmersbox.scrcpyviewer.ui.theme.Button
import com.programmersbox.scrcpyviewer.ui.theme.CircularProgressIndicator
import com.programmersbox.scrcpyviewer.ui.theme.DropdownMenuItem
import com.programmersbox.scrcpyviewer.ui.theme.Switch
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import java.awt.datatransfer.StringSelection
import kotlinx.coroutines.launch

/** Watching (or stopped from the phone, keeping the list): the panel; otherwise the setup steps. */
internal fun showsPanel(session: SessionState) = session is SessionState.Watching || session == SessionState.StoppedOnPhone

/** What the sheet's Network tab shows. */
private enum class SheetShows { Setup, Panel, Popped }

/**
 * The Network tab in the sheet: the setup steps until capture runs, then the request panel, or, while its view is in
 * a window ([NetworkController.sheetAway]), the card listing the windows ([NetworkPoppedCard]). They cross-fade, the
 * panel and card rising in. Its confirm dialogs (another VPN, Uninstall, Reinstall) show over any of them.
 */
@Composable
fun NetworkSheetTab(controller: NetworkController, sheetWidth: Dp, motion: Boolean) {
    val rise = 12
    val shows = when {
        !showsPanel(controller.session) -> SheetShows.Setup
        controller.sheetAway -> SheetShows.Popped
        else -> SheetShows.Panel
    }
    AnimatedContent(
        shows,
        Modifier.fillMaxSize(),
        transitionSpec = {
            when {
                !motion -> EnterTransition.None togetherWith ExitTransition.None
                targetState != SheetShows.Setup -> (fadeIn(tween(300, delayMillis = 60)) + slideInVertically(tween(300, easing = EmphasizedDecelerate)) { rise }) togetherWith fadeOut(tween(160))
                else -> fadeIn(tween(300, delayMillis = 60)) togetherWith fadeOut(tween(160))
            }
        },
    ) { s ->
        when (s) {
            SheetShows.Setup -> NetworkSetup(controller, motion)
            SheetShows.Panel -> NetworkPanel(controller, controller.sheet, sheetWidth, motion, inWindow = false)
            SheetShows.Popped -> NetworkPoppedCard(controller, motion)
        }
    }
    NetworkConfirmDialog(controller)
}

/**
 * The [NetworkView.id] of the view this composition shows: 0 (the sheet's) unless a [NetworkWindow] provides its own.
 * Buttons that may ask a question pass it, so the question shows in their window only.
 */
val LocalNetworkHost = compositionLocalOf { 0 }

/**
 * The confirm dialog for [NetworkController.confirm], if any, in the window that asked for it
 * ([NetworkController.confirmHost]). Uninstall's confirm button is the error color. An agent's question
 * ([NetworkController.agentAsking]) shows in the mirror window instead ([AgentPromptDialog]), whatever tab is open.
 */
@Composable
fun NetworkConfirmDialog(controller: NetworkController) {
    val c = controller.confirm ?: return
    if (controller.agentAsking) return
    if (controller.confirmHost != LocalNetworkHost.current) return
    ConfirmDialog(controller, c)
}

/**
 * An agent's question ("Let <tool> control capture?", or its "Watch every app?"): Allow or Don't allow. Composed by
 * the mirror window itself, so it shows whether or not the Network tab (or the sheet) is open.
 */
@Composable
fun AgentPromptDialog(controller: NetworkController) {
    val c = controller.confirm ?: return
    if (!controller.agentAsking) return
    ConfirmDialog(controller, c)
}

@Composable
private fun ConfirmDialog(controller: NetworkController, c: NetConfirm) {
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        // Every answer names the question it was for: a late or double click on a question that has since been
        // replaced (an agent's queued question takes the same spot) does nothing.
        onDismissRequest = { controller.escapeConfirm(c) },
        title = { Text(c.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(c.message)
                for (b in c.bullets) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("•")
                        Text(b)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (controller.confirm !== c) return@Button
                    when (c) {
                        is NetConfirm.OtherVpn -> controller.confirmOtherVpn()
                        is NetConfirm.WholePhone -> controller.confirmWholePhone(c)
                        is NetConfirm.AgentControl -> controller.allowAgentControl(c)
                        NetConfirm.Uninstall -> controller.uninstall()
                        NetConfirm.Reinstall, NetConfirm.ReinstallToMatch -> controller.reinstall()
                    }
                },
                colors = if (c == NetConfirm.Uninstall) ButtonDefaults.buttonColors(colors.error, colors.onError) else ButtonDefaults.buttonColors(),
            ) { Text(c.action) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { controller.dismissConfirm(c) }) { Text(c.dismiss) }
                if (c is NetConfirm.AgentControl && c.alwaysAllow) {
                    TextButton(onClick = { if (controller.confirm === c) controller.alwaysAllowAgentControl(c) }) { Text("Always allow") }
                }
            }
        },
    )
}

/** The sheet's ⋮ items on the Network tab (installed companion only): Stop or Start, auto-start, Uninstall. */
@Composable
fun NetworkMenuItems(controller: NetworkController, onDone: () -> Unit) {
    if (controller.companion != CompanionStatus.Current) return
    val colors = MaterialTheme.colorScheme
    val running = controller.session is SessionState.Watching || controller.starting
    if (running) {
        DropdownMenuItem(
            text = { Column { Text("Stop capture"); Text("Turns the VPN off on the phone", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant) } },
            leadingIcon = { Icon(Icons.Filled.Pause, null) },
            onClick = {
                onDone()
                controller.stop()
            },
        )
    } else {
        DropdownMenuItem(
            text = { Text("Start watching") },
            leadingIcon = { Icon(Icons.Filled.PlayArrow, null) },
            onClick = {
                onDone()
                controller.start()
            },
        )
    }
    DropdownMenuItem(
        text = { Text("Start when this tab opens") },
        leadingIcon = { Box(Modifier.size(24.dp)) { if (controller.autoStart) Icon(Icons.Filled.Check, null) } },
        trailingIcon = { Text(if (controller.autoStart) "On" else "Off", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant) },
        onClick = {
            onDone()
            controller.autoStart = !controller.autoStart
        },
    )
    HorizontalDivider(Modifier.padding(vertical = 4.dp))
    DropdownMenuItem(
        text = {
            Column {
                Text("Uninstall companion app", color = colors.error)
                Text("Removes the app and certificate", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
        },
        leadingIcon = { Icon(Icons.Filled.Delete, null, tint = colors.error) },
        onClick = {
            onDone()
            controller.requestUninstall()
        },
    )
    HorizontalDivider(Modifier.padding(vertical = 4.dp))
}

/**
 * The setup state: install the companion, turn on capture, the HTTPS certificate, then Start watching and the auto-start
 * switch. Nothing installs except from the Install, Update and Reinstall buttons.
 */
@Composable
fun NetworkSetup(controller: NetworkController, motion: Boolean = !LocalReduceMotion.current) {
    val colors = MaterialTheme.colorScheme
    val status = controller.companion
    val installed = status == CompanionStatus.Current
    val busy = controller.companionBusy
    val starting = controller.starting || controller.session is SessionState.Starting
    val rooted = controller.root == RootState.Rooted || controller.root == RootState.AdbRoot || controller.root == RootState.Available
    // The condition is the window's, so it can be set before capture runs: the strip then says it applies while capturing.
    var conditionsOpen by remember { mutableStateOf(false) }
    val condition by controller.conditionState.collectAsState()
    Column(Modifier.fillMaxSize().background(colors.surfaceContainerLow)) {
    ConditionStrip(
        condition, controller.shaping, null, motion,
        onChange = { conditionsOpen = true },
        onTurnOff = { controller.setCondition(com.programmersbox.scrcpyviewer.capture.NetworkCondition.Normal) },
    )
    ConditionsPicker(controller, conditionsOpen, null, motion, onClose = { conditionsOpen = false })
    Column(
        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.widthIn(max = 440.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp).size(56.dp).background(colors.primaryContainer, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.SwapHoriz, contentDescription = null, Modifier.size(30.dp), tint = colors.onPrimaryContainer)
            }
            Text(
                if (installed) "Ready to watch an app" else "Watch an app’s network traffic",
                Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
            )
            Text(
                if (installed) {
                    "Press Start watching. The capture turns on and asks for nothing on the phone."
                } else {
                    "See every request and websocket from one app, live. This needs a small companion app on the phone, which you install here."
                },
                Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, textAlign = TextAlign.Center,
            )
            (controller.session as? SessionState.Failed)?.let {
                Text(it.message, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall, color = colors.error, textAlign = TextAlign.Center)
            }
            (controller.session as? SessionState.Off)?.reason?.let {
                Text(it, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall, color = colors.error, textAlign = TextAlign.Center)
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CompanionStep(controller, status, busy, motion)
                Step(
                    number = { Text("2", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold) },
                    title = "Turn on capture",
                    body = "Allows the VPN over adb and starts it. No dialog on the phone.",
                    done = false, busy = starting, dim = !installed, motion = motion,
                )
                Step(
                    number = { Icon(Icons.Filled.VerifiedUser, contentDescription = null, Modifier.size(16.dp)) },
                    title = "HTTPS certificate",
                    body = if (rooted) {
                        "Installs as a system certificate, so all apps decrypt unless they pin."
                    } else {
                        "Your debug builds decrypt when they trust user certificates. Other apps show host and timing only."
                    },
                    done = false, busy = false, dim = !installed, motion = motion,
                ) {
                    val p = netPalette()
                    val (bg, fg) = if (rooted) p.warnContainer to p.onWarnContainer else colors.tertiaryContainer to colors.onTertiaryContainer
                    Text(
                        if (rooted) "System" else "User", Modifier.background(bg, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelSmall, color = fg,
                    )
                }
            }
            val host = LocalNetworkHost.current
            Button(
                onClick = { controller.start(host) },
                enabled = installed && !starting && !busy,
                modifier = Modifier.fillMaxWidth().height(44.dp),
            ) {
                AnimatedContent(starting, transitionSpec = {
                    if (motion) fadeIn(tween(200)) togetherWith fadeOut(tween(120)) else EnterTransition.None togetherWith ExitTransition.None
                }) { s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (s) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = LocalContentColorOr())
                        } else {
                            Icon(Icons.Filled.PlayArrow, contentDescription = null, Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(if (s) "Starting…" else "Start watching")
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().background(colors.surfaceContainerHigh, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Start watching when I open this tab", style = MaterialTheme.typography.bodySmall)
                    Text("Stops again when no tab or window is watching.", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
                Switch(controller.autoStart, { controller.autoStart = it }, enabled = installed)
            }
            Row(
                Modifier.fillMaxWidth().background(colors.surfaceContainerHigh, RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Network conditions", style = MaterialTheme.typography.bodySmall)
                    Text("Slow the phone's traffic down or cut it off, to test the app.", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
                ConditionsButton(condition, conditionsOpen, compact = false) { conditionsOpen = !conditionsOpen }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.Info, contentDescription = null, Modifier.padding(top = 1.dp).size(14.dp), tint = colors.onSurfaceVariant)
                Text(
                    "Nothing installs until you press Install. Uninstall removes the app and its certificate.",
                    style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant,
                )
            }
        }
    }
    }
}

@Composable
private fun LocalContentColorOr(): Color = androidx.compose.material3.LocalContentColor.current

/** Step 1: install, update, reinstall or uninstall the companion. Only its buttons install anything. */
@Composable
private fun CompanionStep(controller: NetworkController, status: CompanionStatus?, busy: Boolean, motion: Boolean) {
    val host = LocalNetworkHost.current
    val colors = MaterialTheme.colorScheme
    val installed = status == CompanionStatus.Current
    val title = when {
        busy && status == CompanionStatus.Current -> "Removing companion app…"
        busy -> "Installing companion app…"
        status == null -> "Checking the companion app…"
        status == CompanionStatus.Current -> "Companion app installed"
        status == CompanionStatus.Outdated -> "Companion update available"
        status == CompanionStatus.Newer -> "A newer companion app is installed"
        else -> "Install the companion app"
    }
    Step(
        number = {
            AnimatedContent(installed, transitionSpec = {
                if (motion) scaleIn(tween(300, easing = EmphasizedDecelerate), initialScale = 0.4f) + fadeIn(tween(200)) togetherWith fadeOut(tween(100)) else EnterTransition.None togetherWith ExitTransition.None
            }) { done ->
                if (done) Icon(Icons.Filled.Check, contentDescription = null, Modifier.size(16.dp)) else Text("1", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            }
        },
        title = title,
        body = "Scrcpy Vwr Capture · routes the apps you watch",
        done = installed, busy = busy || status == null, dim = false, motion = motion,
    ) {
        when (status) {
            CompanionStatus.Current -> TextButton(onClick = { controller.requestUninstall(host) }, enabled = !busy, colors = ButtonDefaults.textButtonColors(contentColor = colors.error)) {
                Text("Uninstall")
            }
            CompanionStatus.Outdated -> Button(onClick = { controller.update(host) }, enabled = !busy) { Text("Update") }
            CompanionStatus.Newer -> Button(onClick = { controller.requestReinstall(host) }, enabled = !busy) { Text("Reinstall") }
            CompanionStatus.Missing -> Button(onClick = { controller.install(host) }, enabled = !busy) {
                Icon(Icons.Filled.Download, contentDescription = null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Install")
            }
            null -> Unit
        }
    }
}

/** A setup step: a numbered circle (filled when [done], ringed by a spinner while [busy]), its text and an action. */
@Composable
private fun Step(
    number: @Composable () -> Unit,
    title: String,
    body: String,
    done: Boolean,
    busy: Boolean,
    dim: Boolean,
    motion: Boolean,
    action: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val circle by animateColorAsState(if (done) colors.primary else colors.surfaceContainerHighest, if (motion) tween(300) else snap())
    val onCircle by animateColorAsState(if (done) colors.onPrimary else colors.onSurfaceVariant, if (motion) tween(300) else snap())
    val alpha by androidx.compose.animation.core.animateFloatAsState(if (dim) 0.55f else 1f, if (motion) tween(300) else snap())
    Row(
        Modifier.fillMaxWidth().graphicsLayer { this.alpha = alpha }.background(colors.surfaceContainerHigh, RoundedCornerShape(14.dp)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val spin = if (busy && motion) {
            rememberInfiniteTransition(label = "step").animateFloat(0f, 360f, infiniteRepeatable(tween(800, easing = LinearEasing), RepeatMode.Restart))
        } else {
            null
        }
        val ring = colors.primary
        Box(
            Modifier.size(28.dp).drawBehind {
                if (busy) {
                    val inset = -3.dp.toPx()
                    val stroke = 2.dp.toPx()
                    drawArc(
                        ring, startAngle = (spin?.value ?: 0f) - 90f, sweepAngle = 90f, useCenter = false,
                        topLeft = Offset(inset + stroke / 2, inset + stroke / 2),
                        size = androidx.compose.ui.geometry.Size(size.width - 2 * inset - stroke, size.height - 2 * inset - stroke),
                        style = Stroke(stroke, cap = StrokeCap.Round),
                    )
                }
            }.background(circle, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides onCircle) { number() }
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
            Text(body, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
        action?.invoke()
    }
}

/** The two-pane detail before a request is picked. */
@Composable
private fun NoSelection() {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().background(colors.surfaceContainerLowest).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Filled.SwapHoriz, contentDescription = null, Modifier.size(32.dp), tint = colors.onSurfaceVariant)
        Text(
            "Pick a request to see its headers, body and timing.", Modifier.widthIn(max = 260.dp),
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, textAlign = TextAlign.Center,
        )
    }
}

/** How long the panel's toast stays. */
private const val TOAST_MILLIS = 2_200L

/**
 * The request panel for [view] (the sheet's tab or an own window, [inWindow]): the capture bar, the filter row, then
 * the list beside or under the selected request's detail ([AdaptiveListDetail]: two panes from an 840 dp window,
 * else the detail pushes over the list with "Back to list", Esc and ⌘[ / Ctrl+[). [width] picks the list's columns
 * and the bar's compact forms.
 */
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun NetworkPanel(
    controller: NetworkController,
    view: NetworkView,
    width: Dp,
    motion: Boolean,
    inWindow: Boolean,
    panes: ListDetailPanes = rememberListDetailPanes(),
    /** The HAR save dialog: (suggested name, extension) to the chosen file, or null when canceled. */
    pickHar: (suspend (String, String) -> Path?)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var toast by remember { mutableStateOf<String?>(null) }
    var toastId by remember { mutableIntStateOf(0) }
    LaunchedEffect(toastId) {
        if (toastId == 0) return@LaunchedEffect
        delay(TOAST_MILLIS)
        toast = null
    }
    fun say(message: String) {
        toast = message
        toastId++
    }
    val clipboard = LocalClipboard.current
    val guard = rememberPickerGuard()
    val pick = pickHar ?: remember {
        val dialogs = nativeFileDialogs { say(it) }
        val p: suspend (String, String) -> Path? = { name, ext -> onPickerThread { dialogs.save("Save as HAR", name, ext) } }
        p
    }
    val saveHar = {
        guard.launch(scope) {
            val rows = view.appRows
            val name = harFileName(view.app, LocalDate.now()).removeSuffix(".har")
            val path = pick(name, "har") ?: return@launch
            try {
                withContext(Dispatchers.IO) { Files.writeString(path, harJson(rows, APP_VERSION)) }
                say("Saved ${path.fileName}")
            } catch (e: Exception) {
                say("Couldn't save: ${e.message ?: e}")
            }
        }
        Unit
    }
    val launcher = rememberShareLauncher(::say)
    val actions = remember(clipboard, view, launcher) {
        DetailActions(
            copy = { text, done ->
                scope.launch { clipboard.setClipEntry(ClipEntry(StringSelection(text))) }
                say(done)
            },
            saveHar = saveHar,
            shareText = if (launcher.supported) { title, body -> launcher.share { this.title = title; text(body) } } else null,
            shareHar = if (launcher.supported) {
                {
                    // The snapshot is taken here, on the UI thread; only the file write moves to IO.
                    val rows = view.appRows
                    val name = harFileName(view.app, LocalDate.now())
                    launcher.share {
                        val path = withContext(Dispatchers.IO) {
                            ShareFiles.newFile(name).also { Files.writeString(it, harJson(rows, APP_VERSION)) }
                        }
                        file(path.toString(), "application/json")
                    }
                }
            } else null,
        )
    }
    val selectedId = view.selected
    val rows = view.rows
    val selected = remember(view.appRows, selectedId) { selectedId?.let { id -> view.appRows.lastOrNull { it.id == id } } }
    val allApps = controller.mode == CaptureMode.All
    val seen = controller.appsSeenNow.value
    val byPkg = remember(seen) { seen.associateBy { it.pkg } }
    val appFilter = view.appFilter
    val appOf = remember(byPkg, appFilter) {
        { e: com.programmersbox.scrcpyviewer.capture.Exchange ->
            controller.appOf(e, appFilter)?.let { pkg -> byPkg[pkg] ?: AppSeen(pkg, pkg, 0, system = false) }
        }
    }
    Box(Modifier.fillMaxSize().background(colors.surfaceContainerLow)) {
        Column(Modifier.fillMaxSize()) {
            StoppedBanner(controller.session == SessionState.StoppedOnPhone, motion, onStart = { controller.start(view.id) })
            UpdateCompanionBanner(
                controller.companionMismatch, motion,
                onReinstall = { controller.requestReinstall(view.id) },
            )
            PrivateDnsNote(controller.privateDnsStrict && controller.session is SessionState.Watching, motion)
            var conditionsOpen by remember { mutableStateOf(false) }
            val condition by controller.conditionState.collectAsState()
            val estimate = remember(view.appRows, condition.condition) {
                loadEstimate(view.appRows, view.app?.label ?: "The app", condition.condition)
            }
            val retried = remember(view.appRows, condition.condition) {
                if (condition.condition.marksRetries()) retriedIds(view.appRows) else emptySet()
            }
            CaptureBar(
                controller, view, width, motion, onSaveHar = saveHar,
                conditionsOpen = conditionsOpen, onConditions = { conditionsOpen = !conditionsOpen },
            )
            ConditionsPicker(controller, conditionsOpen, estimate, motion, onClose = { conditionsOpen = false })
            ConditionStrip(
                condition, controller.shaping, estimate, motion,
                onChange = { conditionsOpen = true },
                onTurnOff = { controller.setCondition(com.programmersbox.scrcpyviewer.capture.NetworkCondition.Normal) },
            )
            AgentChips(controller, width, motion, onRemove = { tool, pkg -> scope.launch { controller.removeAgentApp(tool, pkg) } })
            AnimatedVisibility(
                allApps,
                enter = if (motion) expandVertically(layoutSpring()) + fadeIn(tween(200)) else EnterTransition.None,
                exit = if (motion) shrinkVertically(layoutSpring()) + fadeOut(tween(120)) else ExitTransition.None,
            ) {
                AppFilterRow(controller, view, motion)
            }
            FilterRow(view, width, motion)
            HorizontalDivider(color = colors.outlineVariant)
            AdaptiveListDetail(
                panes = panes,
                listMinWidth = 260.dp,
                // Nothing selected: the list takes all it can (the detail its minimum, with a hint); picking a request
                // glides it to 44% of the panel, as in the mockup.
                listPreferredWidth = if (selected == null) width else (width * 0.44f).coerceAtLeast(260.dp),
                hasSelection = selected != null,
                list = {
                    // The columns follow the list pane's own width (44% beside a request), in the same frame as a drag.
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val fit = listLayout(width, maxWidth, allApps)
                        NetworkList(
                            rows, view.appRows, view.app?.label, selectedId, fit.columns, fit.compact, controller.unattributed, motion,
                            filterKey = Triple(view.query, view.kinds, view.appFilter),
                            allApps = allApps,
                            appColumn = fit.appColumn,
                            appLabels = fit.appLabels,
                            appOf = appOf,
                            retried = retried,
                            onPick = {
                                view.selected = it.id
                                panes.push()
                            },
                        )
                    }
                },
                detail = { onBack ->
                    val e = selected
                    if (e == null) {
                        NoSelection()
                    } else {
                        val tabs = tabsFor(e)
                        NetworkDetail(
                            e, view.detailTab.takeIf { it in tabs } ?: tabs.first(), { view.detailTab = it },
                            bodyDropped = e.id in controller.droppedBodies, motion = motion, onBack = onBack,
                            onClose = {
                                panes.back()
                                view.selected = null
                            },
                            actions = actions,
                            // The row's app in All apps mode, and the bucket of a flow of no known app in either mode.
                            app = if (allApps || unattributed(e)) appOf(e) else null,
                            owner = controller,
                            conditionName = condition.condition.takeIf { !it.isNormal }?.preset?.title,
                        )
                    }
                },
            )
        }
        PanelToast(toast, motion, Modifier.align(Alignment.BottomCenter).padding(bottom = 16.dp))
    }
}
