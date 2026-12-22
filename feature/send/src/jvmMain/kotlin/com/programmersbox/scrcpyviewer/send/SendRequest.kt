package com.programmersbox.scrcpyviewer.send

import com.programmersbox.scrcpyviewer.links.Extra
import com.programmersbox.scrcpyviewer.links.shellArg
import com.programmersbox.scrcpyviewer.links.wrapForLocalShell

/** The tag every test notification posts under, so a new one replaces the last. */
const val NOTIFICATION_TAG = "scrcpyvwr"

/** `cmd notification post` arrived in Android 10. */
const val NOTIFICATION_MIN_SDK = 29

/** Something the Send tab sends to a phone. */
sealed interface SendRequest {
    /** The shell command to run on the phone (no `adb shell` prefix); every typed value quoted. */
    fun deviceCommand(): String

    /** One line naming it in the Recent list. */
    val summary: String

    /** A short name for it: a saved quick action's name. */
    val name: String
}

/** A notification style and its `-S` value; Default posts without one. */
enum class NotificationStyle(val title: String, val flag: String?) {
    BigText("Big text", "bigtext"),
    Default("Default", null),
    Inbox("Inbox", "inbox"),
}

/** A test notification, posted by the shell. */
data class NotificationRequest(
    val title: String,
    val text: String,
    val style: NotificationStyle = NotificationStyle.BigText,
) : SendRequest {
    override fun deviceCommand(): String = buildList {
        add("cmd notification post")
        style.flag?.let { add("-S $it") }
        // Expanded, an inbox shows only its --line lines.
        if (style == NotificationStyle.Inbox) text.lines().filter { it.isNotBlank() }.forEach { add("--line ${shellArg(it)}") }
        add("-t ${shellArg(title)}")
        add(NOTIFICATION_TAG)
        add(shellArg(text))
    }.joinToString(" ")

    override val summary: String get() = title
    override val name: String get() = title
}

/** "DEBUG_PUSH · 2 extras": [name] then the extras that will be sent, if any. */
private fun summaryOf(name: String, extras: List<Extra>): String = when (val n = extras.counted()) {
    0 -> name
    1 -> "$name · 1 extra"
    else -> "$name · $n extras"
}

/** A broadcast to [component] (or to any receiver of [action] when blank). */
data class BroadcastRequest(
    val action: String,
    val component: String = "",
    val extras: List<Extra> = emptyList(),
) : SendRequest {
    override fun deviceCommand(): String = buildList {
        add("am broadcast -a ${shellArg(action.trim())}")
        component.trim().takeIf { it.isNotEmpty() }?.let { add("-n ${shellArg(it)}") }
        extrasArgs(extras).takeIf { it.isNotEmpty() }?.let(::add)
    }.joinToString(" ")

    override val name: String get() = action.trim().substringAfterLast('.')
    override val summary: String get() = summaryOf(name, extras)
}

/** The `-f` flags an activity start can take. */
enum class ActivityFlags(val title: String, val hex: String?) {
    None("None", null),
    NewTask("New task", "0x10000000"),
    NewTaskClearTop("New task + Clear top", "0x14000000"),
}

const val DEFAULT_ACTION = "android.intent.action.VIEW"

/** Starts [component] (`package/.Class`), waiting for it to launch. A blank [action] or [data] is left out. */
data class ActivityRequest(
    val component: String,
    val action: String = DEFAULT_ACTION,
    val data: String = "",
    val flags: ActivityFlags = ActivityFlags.None,
    val extras: List<Extra> = emptyList(),
) : SendRequest {
    override fun deviceCommand(): String = buildList {
        add("am start -W")
        action.trim().takeIf { it.isNotEmpty() }?.let { add("-a ${shellArg(it)}") }
        data.trim().takeIf { it.isNotEmpty() }?.let { add("-d ${shellArg(it)}") }
        flags.hex?.let { add("-f $it") }
        add("-n ${shellArg(component.trim())}")
        extrasArgs(extras).takeIf { it.isNotEmpty() }?.let(::add)
    }.joinToString(" ")

    /** The package part of [component]. */
    val packageName: String get() = component.trim().substringBefore('/')

    override val name: String get() = component.trim().substringAfterLast('/').substringAfterLast('.')
    override val summary: String get() = summaryOf(name, extras)
}

/** What the preview shows and Copy command copies: safe to paste into a local shell. */
fun previewCommand(serial: String, r: SendRequest): String = wrapForLocalShell(serial, r.deviceCommand())
