package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.str

private const val DUMP_FILE = "/data/local/tmp/svwr_ui.xml"
private const val DUMP_COMMAND = "uiautomator dump $DUMP_FILE >/dev/null 2>&1; cat $DUMP_FILE; rm -f $DUMP_FILE"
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
        val dump = phone.adb.shell(serial, DUMP_COMMAND)
        if ("<hierarchy" !in dump) return@tool AgentToolsImpl.Reply.Error(DUMP_FAILED, "$serial · no layout")
        val tree = try {
            val start = listOf(dump.indexOf("<?xml"), dump.indexOf("<hierarchy")).filter { it >= 0 }.min()
            parseUiTree(dump.substring(start), string("text"), string("package"))
        } catch (e: IllegalArgumentException) {
            return@tool AgentToolsImpl.Reply.Error(e.message.orEmpty(), "$serial · no layout")
        }
        ok(tree, "$serial · ${tree.count} nodes")
    }
}
