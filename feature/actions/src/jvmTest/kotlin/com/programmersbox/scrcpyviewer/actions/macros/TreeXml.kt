package com.programmersbox.scrcpyviewer.actions.macros

import com.programmersbox.scrcpyviewer.inspect.ScreenTree
import com.programmersbox.scrcpyviewer.inspect.parseScreenTree

/** One `uiautomator dump` node, as the phone writes it. */
fun xmlNode(bounds: String, id: String = "", text: String = "", desc: String = "", cls: String = "android.widget.TextView", children: String = "") =
    """<node index="0" text="$text" resource-id="$id" class="$cls" package="com.x" content-desc="$desc" """ +
        """checkable="false" checked="false" clickable="true" enabled="true" focusable="true" focused="false" """ +
        """scrollable="false" long-clickable="false" password="false" selected="false" bounds="$bounds">$children</node>"""

/** A 1080×2340 screen holding [children]. */
fun screenXml(vararg children: String): String = "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><hierarchy rotation=\"0\">" +
    xmlNode("[0,0][1080,2340]", cls = "android.widget.FrameLayout", children = children.joinToString("")) + "</hierarchy>"

fun screen(vararg children: String): ScreenTree = parseScreenTree(screenXml(*children))
