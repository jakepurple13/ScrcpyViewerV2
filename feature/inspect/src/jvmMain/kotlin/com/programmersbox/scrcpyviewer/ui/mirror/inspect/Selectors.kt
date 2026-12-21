package com.programmersbox.scrcpyviewer.ui.mirror.inspect

import com.programmersbox.scrcpyviewer.inspect.ScreenNode

/**
 * Ways a test finds [node]: UiAutomator's `By.res` for a resource id, else `By.text`, else `By.desc`. A Compose test tag
 * (an id without `:id/`, from `testTagsAsResourceId`) also gives Compose's `hasTestTag`.
 */
fun selectors(node: ScreenNode): List<String> {
    val id = node.resourceId
    val text = node.text
    val desc = node.desc
    val first = when {
        id != null -> "By.res(${quote(id)})"
        text != null -> "By.text(${quote(text)})"
        desc != null -> "By.desc(${quote(desc)})"
        else -> null
    }
    val tag = id?.takeIf { ":id/" !in it }?.let { "hasTestTag(${quote(it)})" }
    return listOfNotNull(first, tag)
}

private fun quote(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
