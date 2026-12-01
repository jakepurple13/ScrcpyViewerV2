package com.programmersbox.scrcpyviewer.bugreport.sections

/** A run of properties sharing a prefix (the first two dot segments, like `ro.build`), keys in report order. */
data class PropertyGroup(val prefix: String, val rows: List<Pair<String, String>>)

/** The group that holds properties whose prefix has fewer than three rows; it sorts last. */
const val OTHER_GROUP = "Other"

private const val MIN_GROUP_ROWS = 3

/** The groups open when a report first shows. */
val DefaultOpenGroups = setOf("ro.build", "ro.product")

/**
 * Groups [props] by the first two dot segments of the key. Prefixes with under three rows merge into [OTHER_GROUP],
 * which sorts last; the rest sort by prefix. Keys inside a group keep their order in [props].
 */
fun groupProperties(props: List<Pair<String, String>>): List<PropertyGroup> {
    fun prefixOf(key: String) = key.split('.').take(2).joinToString(".")
    val byPrefix = props.groupBy { prefixOf(it.first) }
    val big = byPrefix.filterValues { it.size >= MIN_GROUP_ROWS }
    val small = props.filter { prefixOf(it.first) !in big }
    return big.entries.sortedBy { it.key }.map { PropertyGroup(it.key, it.value) } +
        listOfNotNull(small.takeIf { it.isNotEmpty() }?.let { PropertyGroup(OTHER_GROUP, it) })
}
