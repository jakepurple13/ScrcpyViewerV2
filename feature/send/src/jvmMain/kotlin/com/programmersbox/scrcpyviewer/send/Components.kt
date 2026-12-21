package com.programmersbox.scrcpyviewer.send

/**
 * An app's activities and receivers that have an intent filter, as `package/.Class` or `package/full.Class`.
 * [launcher] is the activity the launcher opens (MAIN with LAUNCHER, else the first MAIN), null when it has none.
 */
data class Components(val activities: List<String>, val receivers: List<String>, val launcher: String? = null)

private val COMPONENT_LINE = Regex("""^\s+[0-9a-f]+ (\S+/\S+)(?:\s|$)""")
private val ACTION_HEADING = Regex("""^\s+(\S+):$""")

/**
 * Reads [pkg]'s components from `dumpsys package <pkg>`: the Activity and Receiver Resolver Tables list each
 * component with an intent filter, under each action it handles. Deduped in printed order; the launcher activity
 * (MAIN with LAUNCHER, else the first MAIN) comes first.
 */
fun parseComponents(pkg: String, dumpsys: String): Components {
    val activities = LinkedHashSet<String>()
    val receivers = LinkedHashSet<String>()
    val mains = mutableListOf<String>()
    var launcher: String? = null
    var table: LinkedHashSet<String>? = null
    var action: String? = null
    var last: String? = null
    for (line in dumpsys.lineSequence()) {
        when {
            line.startsWith("Activity Resolver Table:") -> table = activities
            line.startsWith("Receiver Resolver Table:") -> table = receivers
            // Another table (services, providers) or the package section: nothing more to read here.
            line.isNotEmpty() && !line[0].isWhitespace() -> table = null
            table == null -> Unit
            else -> {
                val component = COMPONENT_LINE.find(line)?.groupValues?.get(1)
                when {
                    component != null -> {
                        last = component.takeIf { it.substringBefore('/') == pkg }
                        last?.let { c ->
                            table.add(c)
                            if (table === activities && action == "android.intent.action.MAIN") mains += c
                        }
                    }
                    line.trim() == "Category: \"android.intent.category.LAUNCHER\"" ->
                        if (table === activities && action == "android.intent.action.MAIN" && launcher == null) launcher = last
                    else -> ACTION_HEADING.find(line)?.let { action = it.groupValues[1]; last = null }
                }
            }
        }
    }
    val first = launcher ?: mains.firstOrNull()
    val ordered = if (first == null) activities.toList() else listOf(first) + (activities - first)
    return Components(ordered, receivers.toList(), first)
}
