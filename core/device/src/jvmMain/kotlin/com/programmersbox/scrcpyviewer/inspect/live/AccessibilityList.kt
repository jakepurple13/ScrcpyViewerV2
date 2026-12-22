package com.programmersbox.scrcpyviewer.inspect.live

/** The companion's live layout service as `enabled_accessibility_services` names it (Android may store the long form). */
const val LAYOUT_SERVICE = "com.programmersbox.scrcpyviewer.capture/.layout.LayoutService"
private const val LAYOUT_SERVICE_LONG =
    "com.programmersbox.scrcpyviewer.capture/com.programmersbox.scrcpyviewer.capture.layout.LayoutService"

private fun entries(current: String?): List<String> =
    current?.trim()?.takeUnless { it.isEmpty() || it == "null" }?.split(':')?.filter { it.isNotBlank() }.orEmpty()

private fun isOurs(entry: String) = entry.equals(LAYOUT_SERVICE, ignoreCase = true) || entry.equals(LAYOUT_SERVICE_LONG, ignoreCase = true)

fun hasLayoutService(current: String?): Boolean = entries(current).any(::isOurs)

/** [current] with ours added once; every other service (TalkBack, a password manager) kept. */
fun withLayoutService(current: String?): String =
    if (hasLayoutService(current)) entries(current).joinToString(":") else (entries(current) + LAYOUT_SERVICE).joinToString(":")

/** [current] without ours; null when nothing is left (delete the setting). */
fun withoutLayoutService(current: String?): String? = entries(current).filterNot(::isOurs).joinToString(":").ifEmpty { null }
