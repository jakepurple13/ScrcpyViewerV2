package com.programmersbox.scrcpyviewer.ui.devices.emulators

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.LocalScrollbarStyle
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.emulator.packages.License
import com.programmersbox.scrcpyviewer.emulator.packages.RemotePackage
import com.programmersbox.scrcpyviewer.emulator.packages.title
import com.programmersbox.scrcpyviewer.ui.common.dialogWidth
import com.programmersbox.scrcpyviewer.ui.theme.Checkbox
import com.programmersbox.scrcpyviewer.ui.theme.TextButton
import com.programmersbox.scrcpyviewer.ui.theme.styledCorner
import kotlinx.coroutines.launch

/** The licenses of [packages] that still have to be accepted. */
internal fun licensesAsked(packages: List<RemotePackage>, toAccept: Map<String, License>): List<License> =
    packages.map { it.license }.filter { it.id in toAccept }.distinct()

/** The ticked license [texts]. A tick is for the text it was put under. */
internal class LicenseTicks(ticked: Set<String>) {
    var texts by mutableStateOf(ticked)
        private set

    fun tick(license: License, on: Boolean) {
        texts = if (on) texts + license.text else texts - license.text
    }

    fun covers(licenses: List<License>): Boolean = licenses.all { it.text in texts }
}

/**
 * The ticks for [asked]. A text that is no longer asked for loses its tick, unless nothing is asked for at all, as for a
 * version that is installed.
 */
@Composable
internal fun rememberLicenseTicks(asked: List<License>): LicenseTicks {
    val texts = heldWhileLeaving(asked.isNotEmpty(), asked.mapTo(mutableSetOf()) { it.text }.toSet())
    val last = remember { Held(LicenseTicks(emptySet())) }
    return remember(texts) { LicenseTicks(last.value.texts.filterTo(mutableSetOf()) { it in texts }) }.also { last.value = it }
}

/** The license whose text is open, and the link that opened it, which gets the focus back. */
internal class LicenseReader {
    private var open by mutableStateOf(false)
    private var license by mutableStateOf<License?>(null)
    private var link: FocusRequester? = null

    fun read(license: License, link: FocusRequester) {
        this.license = license
        this.link = link
        open = true
    }

    /** The text itself, over the dialog that asks. */
    @Composable
    fun Text(motion: Boolean) {
        license?.let {
            LicenseDialog(open, it, motion, onDismiss = {
                open = false
                runCatching { link?.requestFocus() }
            })
        }
    }
}

/**
 * A [LicenseRow] for each text of [licenses]: those with the same text share one. A box that comes or goes while the
 * others stay grows or shrinks.
 */
@Composable
internal fun LicenseBoxes(
    licenses: List<License>,
    ticked: Set<String>,
    onTick: (License, Boolean) -> Unit,
    onRead: (License, FocusRequester) -> Unit,
    motion: Boolean,
    modifier: Modifier = Modifier,
) {
    val boxes = licenses.distinctBy { it.text }
    val first = remember { boxes.size }
    val most = remember { Held(boxes.size) }
    most.value = maxOf(most.value, boxes.size)
    Column(modifier) {
        // By place, so that a box whose license changes stays and fades to the new name.
        repeat(most.value) { at ->
            val license = boxes.getOrNull(at)
            val shown = heldWhileLeaving(license != null, license?.let { it to (it.text in ticked) })
            val visible = remember { MutableTransitionState(at < first) }
            visible.targetState = license != null
            AnimatedVisibility(visible, enter = growEnter(motion), exit = shrinkExit(motion)) {
                val link = remember { FocusRequester() }
                shown?.let { (of, accepted) -> LicenseRow(of, accepted, { onTick(of, it) }, { onRead(of, link) }, link, motion) }
            }
        }
    }
}

/** "I accept the <license>": a checkbox for the whole row, and in it a link to the text, with [linkFocus]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LicenseRow(
    license: License,
    accepted: Boolean,
    onAccept: (Boolean) -> Unit,
    onRead: () -> Unit,
    linkFocus: FocusRequester,
    motion: Boolean,
    modifier: Modifier = Modifier,
) {
    val title = license.title
    Row(
        modifier.fillMaxWidth().clip(styledCorner(6.dp)).toggleable(accepted, role = Role.Checkbox, onValueChange = onAccept)
            .semantics { contentDescription = "I accept the $title" }
            .padding(vertical = 4.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(accepted, onCheckedChange = null)
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("I accept the", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            val rise = with(LocalDensity.current) { SUBTITLE_RISE.roundToPx() }
            Box(
                Modifier.focusRequester(linkFocus).clip(styledCorner(4.dp)).clickable(role = Role.Button, onClick = onRead),
            ) {
                AnimatedContent(title, transitionSpec = { subtitleTransform(motion, rise) }, label = "license") {
                    Text(
                        it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                        textDecoration = TextDecoration.Underline,
                    )
                }
            }
        }
    }
}

/**
 * Paragraphs laid out as the dialog opens. They fill most windows; in a taller one the card grows for the first frames,
 * while it still fades in.
 */
private const val FIRST_PARAGRAPHS = 16

/** And then in each frame. */
private const val MORE_PARAGRAPHS = 4

private val paragraphBreak = Regex("""\n\s*\n""")

/**
 * The text of [license], over the dialog that asks for it. It is tens of KB, so laying all of it out at once would hold up
 * the opening: the part below the window follows over the next frames. All of it can be selected.
 */
@Composable
fun LicenseDialog(visible: Boolean, license: License, motion: Boolean, onDismiss: () -> Unit) {
    EmulatorDialog(visible, onDismiss, Modifier.dialogWidth(600.dp), motion) { close ->
        val paragraphs = remember(license) { license.text.trim().split(paragraphBreak) }
        var laidOut by remember(license) { mutableIntStateOf(FIRST_PARAGRAPHS) }
        LaunchedEffect(license) {
            while (laidOut < paragraphs.size) {
                withFrameNanos { }
                laidOut += MORE_PARAGRAPHS
            }
        }
        val scroll = rememberScrollState()
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        Column {
            Text(
                license.title, Modifier.padding(start = 24.dp, top = 24.dp, end = 24.dp, bottom = 12.dp).semantics { heading() },
                style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface,
            )
            Box(Modifier.weight(1f, fill = false).scrollKeys(scroll, motion).focusRequester(focus).focusable()) {
                SelectionContainer {
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(scroll).padding(horizontal = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        paragraphs.take(laidOut).forEach {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                // In a box of its own, so that it is as tall as the text and doesn't stretch a short one.
                Box(Modifier.matchParentSize()) {
                    val onSurface = MaterialTheme.colorScheme.onSurface
                    VerticalScrollbar(
                        rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = 6.dp),
                        style = LocalScrollbarStyle.current.copy(
                            unhoverColor = onSurface.copy(alpha = 0.38f), hoverColor = onSurface.copy(alpha = 0.7f),
                        ),
                    )
                }
            }
            TextButton(
                onClick = { close(onDismiss) },
                Modifier.align(Alignment.End).padding(start = 24.dp, top = 12.dp, end = 24.dp, bottom = 20.dp),
            ) { Text("Close") }
        }
    }
}

/** The arrows, Page Up and Down, Home and End scroll while the text has focus. */
@Composable
private fun Modifier.scrollKeys(scroll: ScrollState, motion: Boolean): Modifier {
    val scope = rememberCoroutineScope()
    val line = with(LocalDensity.current) { 40.dp.toPx() }
    return onKeyEvent {
        val page = scroll.viewportSize * 0.9f
        val by = when (it.key) {
            Key.DirectionDown -> line
            Key.DirectionUp -> -line
            Key.PageDown -> page
            Key.PageUp -> -page
            Key.MoveHome -> -scroll.maxValue.toFloat()
            Key.MoveEnd -> scroll.maxValue.toFloat()
            else -> return@onKeyEvent false
        }
        if (it.type == KeyEventType.KeyDown) scope.launch { if (motion) scroll.animateScrollBy(by) else scroll.scrollBy(by) }
        true
    }
}
