package com.programmersbox.scrcpyviewer.send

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
}

/** What the preview shows and Copy command copies: safe to paste into a local shell. */
fun previewCommand(serial: String, r: SendRequest): String = wrapForLocalShell(serial, r.deviceCommand())
