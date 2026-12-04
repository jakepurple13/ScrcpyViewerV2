package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** A file of its own per call, so two reads at once never share a dump. */
private fun dumpCommand(): String {
    val file = "/data/local/tmp/svwr_ui_${java.util.UUID.randomUUID().toString().replace("-", "").take(12)}.xml"
    return "uiautomator dump $file >/dev/null 2>&1; cat $file; rm -f $file"
}
private const val DUMP_FAILED =
    "The phone couldn't read the screen layout (a secure screen, or the screen kept animating). Try again in a moment."

/** `ui_tree`: what is on a phone's screen, from uiautomator. */
internal fun AgentToolsImpl.screenTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "ui_tree",
        "Reads the phone's current screen layout: each element's text, description, id, class, pixel bounds " +
            "(left, top, right, bottom) and whether it is clickable, checked or disabled. Layout wrappers are left out. " +
            "text keeps only elements whose text or description contains it; package keeps one app's elements. " +
            "Both return a flat list. At most 400 nodes come back.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "text" to str("Only elements whose text or description contains this (case-insensitive)."),
            "package" to str("Only elements of this app package, e.g. com.example.app."),
        ),
        readOnly = true, switch = AgentSwitch.ScreenLayout,
    ) {
        val serial = phoneSerial()
        val tree = try {
            readScreen(serial, string("text"), string("package"))
        } catch (e: IllegalStateException) {
            return@tool AgentToolsImpl.Reply.Error(e.message.orEmpty(), "$serial · no layout")
        }
        ok(tree, "$serial · ${tree.count} nodes")
    }
}

/**
 * [serial]'s screen layout through [parseUiTree] (its [text], [pkg] and [maxNodes]). Throws [IllegalStateException]
 * with the agent's message when the phone couldn't dump it or the dump doesn't parse.
 */
internal suspend fun AgentToolsImpl.readScreen(serial: String, text: String? = null, pkg: String? = null, maxNodes: Int = 400): UiTreeDto {
    val dump = dumpScreen(serial)
    return try {
        parseUiTree(dump, text, pkg, maxNodes)
    } catch (e: IllegalArgumentException) {
        throw IllegalStateException(e.message.orEmpty(), e)
    }
}

private const val FOCUS_READ_MS = 3_000L

/** Whether a text field on [serial]'s screen has focus; null when the screen can't be read within [FOCUS_READ_MS]. */
internal suspend fun AgentToolsImpl.textFieldFocused(serial: String): Boolean? = try {
    withTimeoutOrNull(FOCUS_READ_MS) { dumpScreen(serial) }?.let(::hasFocusedTextField)
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

/** [serial]'s `uiautomator dump`, checked to parse: [IllegalStateException] with the agent's message when it doesn't. */
private suspend fun AgentToolsImpl.dumpScreen(serial: String): String {
    val dump = phone.adb.shell(serial, dumpCommand())
    if ("<hierarchy" !in dump) throw IllegalStateException(DUMP_FAILED)
    val start = listOf(dump.indexOf("<?xml"), dump.indexOf("<hierarchy")).filter { it >= 0 }.min()
    return dump.substring(start)
}
