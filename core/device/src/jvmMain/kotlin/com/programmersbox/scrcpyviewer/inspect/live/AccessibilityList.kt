package com.programmersbox.scrcpyviewer.inspect.live

/** The companion's live layout service as `enabled_accessibility_services` names it (Android may store the long form). */
const val LAYOUT_SERVICE = "com.programmersbox.scrcpyviewer.capture/.layout.LayoutService"
private const val LAYOUT_SERVICE_LONG =
    "com.programmersbox.scrcpyviewer.capture/com.programmersbox.scrcpyviewer.capture.layout.LayoutService"

private val ENTRY = Regex("""[\w.$]+/[\w.$]+""")

/** The services in [current], or null when it isn't a service list (an error line from a phone still booting). */
private fun entriesOrNull(current: String?): List<String>? {
    val all = current?.trim()?.takeUnless { it.isEmpty() || it == "null" }?.split(':')?.filter { it.isNotBlank() }.orEmpty()
    return all.takeIf { list -> list.all { ENTRY.matches(it) } }
}

private fun entries(current: String?): List<String> = entriesOrNull(current).orEmpty()

private fun isOurs(entry: String) = entry.equals(LAYOUT_SERVICE, ignoreCase = true) || entry.equals(LAYOUT_SERVICE_LONG, ignoreCase = true)

fun hasLayoutService(current: String?): Boolean = entries(current).any(::isOurs)

/**
 * [current] with ours added once; every other service (TalkBack, a password manager) kept. Null when [current] isn't a
 * service list: writing it back would lose the user's services.
 */
fun withLayoutService(current: String?): String? {
    val list = entriesOrNull(current) ?: return null
    return if (list.any(::isOurs)) list.joinToString(":") else (list + LAYOUT_SERVICE).joinToString(":")
}

/** [current] without ours; null when nothing is left (delete the setting). */
fun withoutLayoutService(current: String?): String? = entries(current).filterNot(::isOurs).joinToString(":").ifEmpty { null }
