package com.programmersbox.scrcpyviewer.agent.tools

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.int
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.str
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Reply
import com.programmersbox.scrcpyviewer.agent.BadArgs
import com.programmersbox.scrcpyviewer.agent.PermissionGate
import com.programmersbox.scrcpyviewer.agent.serialOr
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage
import com.programmersbox.scrcpyviewer.scrcpy.InputSender
import com.programmersbox.scrcpyviewer.scrcpy.ControlMessage.Companion.POINTER_ID_VIRTUAL_FINGER
import com.programmersbox.scrcpyviewer.scrcpy.Position
import com.programmersbox.scrcpyviewer.ui.mirror.InputMapper
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val VIEW_ONLY = "The phone's session isn't accepting input (it may be view-only)."
private const val NO_FRAME = "The phone's session shows no picture yet. Try again in a moment."
private const val MAX_TEXT = 2000
private const val TEXT_CHUNK = 100
private const val SWIPE_DEFAULT_MS = 300
private const val SWIPE_MIN_MS = 50
private const val SWIPE_MAX_MS = 5000
private const val MOVE_EVERY_MS = 16
private const val MAX_LISTED = 5
private const val CHIP_TEXT = 40

/** How many times a match's area the clickable element around it may be and still take its tap. */
private const val MAX_ROW_GROWTH = 4

/** `press_key`'s names and their Android keycodes. */
internal val KEY_NAMES: Map<String, Int> = linkedMapOf(
    "back" to 4, "home" to 3, "recents" to 187, "enter" to 66, "delete" to 67, "tab" to 61, "escape" to 111,
    "space" to 62, "menu" to 82, "search" to 84, "power" to 26, "volume_up" to 24, "volume_down" to 25,
    "volume_mute" to 164, "dpad_up" to 19, "dpad_down" to 20, "dpad_left" to 21, "dpad_right" to 22, "dpad_center" to 23,
)

/**
 * Device pixels (the space of `ui_tree` bounds and screenshots) to the frame the mirror window shows, which touches
 * are sent in. [device] is `wm size`'s natural orientation: turned to match a landscape frame.
 */
private class Screen(device: IntSize, val frame: IntSize) {
    val device: IntSize = if ((frame.width > frame.height) != (device.width > device.height)) IntSize(device.height, device.width) else device

    fun check(name: String, x: Int, y: Int) {
        if (x !in 0 until device.width || y !in 0 until device.height) {
            throw BadArgs("$name ($x, $y) is outside the screen (0, 0 to ${device.width - 1}, ${device.height - 1} in device pixels).")
        }
    }

    fun position(x: Float, y: Float) = Position(
        (x * frame.width / device.width).toInt(), (y * frame.height / device.height).toInt(), frame.width, frame.height,
    )
}

/**
 * `tap`, `swipe`, `type_text` and `press_key`: input through the phone's session (its mirror window or a background
 * session), as the user's own.
 */
internal fun AgentToolsImpl.inputTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "tap",
        "Taps the phone's screen through its session (mirror window or background). Pass exactly one of: x and y " +
            "(device pixels, as ui_tree bounds and screenshot use), text (an element whose text or description is " +
            "this, case-insensitive; an exact match wins over one that only contains it), or resource_id (an " +
            "element's id, with or without its \"package:id/\" part). An element is tapped at its center, or at the center of the nearest clickable " +
            "element around it when it isn't clickable itself; the answer gives the bounds tapped. When several " +
            "elements match, nothing is tapped and they are listed with their bounds: tap by x and y instead.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "x" to int("Horizontal position in device pixels, from the left."),
            "y" to int("Vertical position in device pixels, from the top."),
            "text" to str("Tap the element with this text or description."),
            "resource_id" to str("Tap the element with this id, e.g. login or com.example.app:id/login."),
        ),
        readOnly = false, switch = AgentSwitch.Input,
    ) {
        val x = int("x")
        val y = int("y")
        val text = string("text")
        val id = string("resource_id")
        val given = listOf(x != null || y != null, text != null, id != null).count { it }
        if (given != 1 || (x == null) != (y == null)) {
            throw BadArgs("Pass exactly one of: x and y, text, or resource_id.")
        }
        val action = when {
            text != null -> "tap “${text.take(CHIP_TEXT)}”"
            id != null -> "tap the element $id"
            else -> "tap at $x, $y"
        }
        // An off-screen point is refused before the gate, so the user is never asked about it.
        val serial = phoneSerial()
        val before = screen(serial)
        if (x != null && y != null) before?.check("The point", x, y)
        change(AgentSwitch.Input, action, serial).serialOr { return@tool it }
        val screen = before ?: screen(serial) ?: return@tool Reply.Error(NO_FRAME, "$serial · no picture")
        var where = ""
        val (px, py) = if (x != null && y != null) {
            screen.check("The point", x, y)
            x to y
        } else {
            val (node, target) = try {
                findNode(serial, text, id, screen.device)
            } catch (e: IllegalStateException) {
                return@tool Reply.Error(e.message.orEmpty(), "$serial · no layout")
            }
            val (l, t, r, b) = target.bounds
            val center = ((l + r) / 2) to ((t + b) / 2)
            screen.check("That element's center", center.first, center.second)
            where = if (target === node) ", the center of the element at [$l,$t][$r,$b]"
            else ", the center of the clickable ${target.cls} at [$l,$t][$r,$b] around the match"
            center
        }
        val at = screen.position(px.toFloat(), py.toFloat())
        if (!touch(serial, InputMapper.ACTION_DOWN, at, 1f, InputSender.Agent(tool))) return@tool notTaken(serial)
        // Down went in: the finger always comes up.
        if (!withContext(NonCancellable) { touch(serial, InputMapper.ACTION_UP, at, 0f, InputSender.Agent(tool)) }) return@tool notTaken(serial)
        phone.mirror.showTap(serial, Offset(at.x.toFloat(), at.y.toFloat()))
        actionWords = text?.let { "tapped “${it.take(CHIP_TEXT)}”" }
        Reply.Ok("Tapped at $px, $py$where.", "$serial · tapped $px, $py")
    }

    reg.tool(
        "swipe",
        "Swipes on the phone's screen through its session (mirror window or background), from x1, y1 to x2, y2 " +
            "(device pixels, as ui_tree bounds use), over duration_ms. Swipe up (y2 smaller than y1) to scroll a list down.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "x1" to int("Start, from the left, in device pixels."),
            "y1" to int("Start, from the top, in device pixels."),
            "x2" to int("End, from the left, in device pixels."),
            "y2" to int("End, from the top, in device pixels."),
            "duration_ms" to int("How long the swipe takes, $SWIPE_MIN_MS to $SWIPE_MAX_MS ms (default $SWIPE_DEFAULT_MS).", SWIPE_MIN_MS, SWIPE_MAX_MS),
        ),
        readOnly = false, switch = AgentSwitch.Input,
    ) {
        val x1 = int("x1") ?: throw BadArgs("Pass x1, y1, x2 and y2.")
        val y1 = int("y1") ?: throw BadArgs("Pass x1, y1, x2 and y2.")
        val x2 = int("x2") ?: throw BadArgs("Pass x1, y1, x2 and y2.")
        val y2 = int("y2") ?: throw BadArgs("Pass x1, y1, x2 and y2.")
        val duration = int("duration_ms") ?: SWIPE_DEFAULT_MS
        if (duration !in SWIPE_MIN_MS..SWIPE_MAX_MS) throw BadArgs("duration_ms must be $SWIPE_MIN_MS to $SWIPE_MAX_MS.")
        val serial = phoneSerial()
        val before = screen(serial)
        before?.check("The start", x1, y1)
        before?.check("The end", x2, y2)
        change(AgentSwitch.Input, "swipe", serial).serialOr { return@tool it }
        val screen = before ?: screen(serial) ?: return@tool Reply.Error(NO_FRAME, "$serial · no picture")
        screen.check("The start", x1, y1)
        screen.check("The end", x2, y2)
        val steps = maxOf(1, duration / MOVE_EVERY_MS)
        val points = (0..steps).map { i -> screen.position(x1 + (x2 - x1) * i / steps.toFloat(), y1 + (y2 - y1) * i / steps.toFloat()) }
        // Between moves: stop (the finger still lifts) if the window closed or the user took control back.
        var stopped: String? = null
        val swiped = liftedSwipe(points) { action, p ->
            if (action == InputMapper.ACTION_MOVE && stopped == null) stopped = interrupted(serial)
            if (stopped != null && action != InputMapper.ACTION_UP) false
            else touch(serial, action, p, if (action == InputMapper.ACTION_UP) 0f else 1f, InputSender.Agent(tool))
        }
        stopped?.let { return@tool Reply.Error("Stopped the swipe: $it", "$serial · swipe stopped") }
        if (!swiped) return@tool notTaken(serial)
        Reply.Ok("Swiped from $x1, $y1 to $x2, $y2.", "$serial · swiped")
    }

    reg.tool(
        "type_text",
        "Types text on the phone through its session (mirror window or background), into whatever has focus (tap " +
            "a field first; the answer says when it couldn't confirm a text field had focus). At most " +
            "$MAX_TEXT characters. Characters the phone's keyboard can't inject as text (some emoji and other " +
            "scripts, depending on the phone) may be dropped: check with ui_tree. Use press_key for enter or delete.",
        schema(AgentToolsImpl.SERIAL to serialProp, "text" to str("The text to type.")),
        readOnly = false, switch = AgentSwitch.Input,
    ) {
        // Spaces are content here: kept as sent.
        val text = rawString("text")?.takeIf { it.isNotEmpty() } ?: throw BadArgs("Pass text: what to type.")
        if (text.length > MAX_TEXT) throw BadArgs("At most $MAX_TEXT characters a call; send the rest in another call.")
        val serial = change(AgentSwitch.Input, "type text").serialOr { return@tool it }
        // Typed anyway: the check can miss a custom field, so it only adds a warning.
        val noField = textFieldFocused(serial) == false
        var typed = 0
        val partly = { why: String ->
            Reply.Error("Typed $typed of ${text.length} characters, then stopped: $why", "$serial · $typed of ${text.length} chars")
        }
        for (chunk in chunks(text)) {
            // Between pieces: stop if the window closed or the user took control back.
            interrupted(serial)?.let { why -> return@tool if (typed == 0) Reply.Error(why, "$serial · stopped") else partly(why) }
            if (!phone.mirror.send(serial, ControlMessage.InjectText(chunk), InputSender.Agent(tool))) {
                return@tool when {
                    typed == 0 -> notTaken(serial)
                    !phone.mirror.isOpen(serial) -> partly(PermissionGate.closed(serial))
                    else -> Reply.Error(
                        "Typed $typed of ${text.length} characters before the phone's session stopped accepting input.",
                        "$serial · $typed of ${text.length} chars",
                    )
                }
            }
            typed += chunk.length
        }
        val nowhere = if (noField) ", but couldn't confirm a text field had focus" else ""
        Reply.Ok("Typed ${text.length} characters$nowhere.", "$serial · ${text.length} chars")
    }

    reg.tool(
        "press_key",
        "Presses a key on the phone through its session (mirror window or background): ${KEY_NAMES.keys.joinToString()}.",
        schema(AgentToolsImpl.SERIAL to serialProp, "key" to str("The key to press.", KEY_NAMES.keys.toList())),
        readOnly = false, switch = AgentSwitch.Input,
    ) {
        val name = string("key")?.lowercase() ?: throw BadArgs("Pass key: one of ${KEY_NAMES.keys.joinToString()}.")
        val code = KEY_NAMES[name]
            ?: throw BadArgs("Unknown key \"${name.take(CHIP_TEXT)}\": use one of ${KEY_NAMES.keys.joinToString()}.")
        val serial = change(AgentSwitch.Input, "press $name").serialOr { return@tool it }
        val sent = phone.mirror.send(serial, ControlMessage.InjectKeycode(InputMapper.KEY_ACTION_DOWN, code, 0, 0), InputSender.Agent(tool)) &&
            phone.mirror.send(serial, ControlMessage.InjectKeycode(InputMapper.KEY_ACTION_UP, code, 0, 0), InputSender.Agent(tool))
        if (!sent) return@tool notTaken(serial)
        actionWords = "pressed $name"
        Reply.Ok("Pressed $name.", "$serial · $name")
    }
}

private suspend fun AgentToolsImpl.screen(serial: String): Screen? {
    val frame = phone.mirror.frameSize(serial)?.takeIf { it.width > 0 && it.height > 0 } ?: return null
    return Screen(deviceSize(serial), frame)
}

/** A message the window didn't take: it closed, or it isn't accepting input (view-only). */
private fun AgentToolsImpl.notTaken(serial: String): Reply.Error = if (!phone.mirror.isOpen(serial)) {
    Reply.Error(PermissionGate.closed(serial), "$serial · window closed")
} else {
    Reply.Error(VIEW_ONLY, "$serial · view-only")
}

private fun AgentToolsImpl.touch(serial: String, action: Int, at: Position, pressure: Float, by: InputSender): Boolean =
    phone.mirror.send(serial, ControlMessage.InjectTouch(action, POINTER_ID_VIRTUAL_FINGER, at, pressure, 0, 0), by)

/**
 * The one element on screen with [text] (text or description; exact matches win over containing ones) or [id]
 * (after ":id/"). Throws [BadArgs] when none or several match, [IllegalStateException] when the screen can't be read.
 */
private suspend fun AgentToolsImpl.findNode(serial: String, text: String?, id: String?, device: IntSize): Pair<UiNodeDto, UiNodeDto> {
    val tree = readScreen(serial, maxNodes = Int.MAX_VALUE).nodes
    val node = findIn(tree, text, id)
    // A label inside a clickable row: the row takes the tap, as a finger would land on it. A container much bigger
    // than the label (a full-screen root, a scrim, a WebView) would move the tap far away, so the label keeps it.
    val around = if (node.clickable == true) null else clickableAround(tree, node)
    val screenArea = device.width.toLong() * device.height
    val target = around?.takeIf { it.area() <= MAX_ROW_GROWTH * node.area() && it.area() * 2 < screenArea } ?: node
    return node to target
}

private fun UiNodeDto.area(): Long = bounds.let { (l, t, r, b) -> (r - l).toLong() * (b - t) }

/** The nearest enabled, clickable ancestor of [node] in [tree] whose bounds hold [node]'s; null when there is none. */
private fun clickableAround(tree: List<UiNodeDto>, node: UiNodeDto): UiNodeDto? {
    fun path(nodes: List<UiNodeDto>): List<UiNodeDto>? {
        for (n in nodes) {
            if (n === node) return listOf(n)
            path(n.children.orEmpty())?.let { return listOf(n) + it }
        }
        return null
    }
    return path(tree).orEmpty().dropLast(1).lastOrNull { it.clickable == true && it.enabled != false && it.bounds.encloses(node.bounds) }
}

private fun findIn(tree: List<UiNodeDto>, text: String?, id: String?): UiNodeDto {
    // Zero-area elements can't be tapped, so they never match.
    val shown = tree.flatMap { it.flatten() }
        .filter { n -> n.bounds.let { (l, t, r, b) -> r > l && b > t } }
    val matches = if (text != null) {
        val exact = shown.filter { it.text.equals(text, ignoreCase = true) || it.desc.equals(text, ignoreCase = true) }
        exact.ifEmpty {
            shown.filter { it.text.orEmpty().contains(text, ignoreCase = true) || it.desc.orEmpty().contains(text, ignoreCase = true) }
        }
    } else {
        val want = id!!.substringAfter(":id/")
        shown.filter { it.id.equals(want, ignoreCase = true) }
    }.outermost()
    val what = if (text != null) "text \"${text.take(CHIP_TEXT)}\"" else "resource_id \"${id?.take(CHIP_TEXT)}\""
    return when (matches.size) {
        0 -> throw BadArgs("Nothing on screen matches $what. Call ui_tree to see what is there.")
        1 -> matches.single()
        else -> throw BadArgs(
            "${matches.size} elements match $what, so nothing was tapped: " +
                matches.take(MAX_LISTED).joinToString("; ") { it.label() } +
                (if (matches.size > MAX_LISTED) "; and ${matches.size - MAX_LISTED} more" else "") +
                ". Tap one by x and y (its center) instead.",
        )
    }
}

/**
 * [this] without a match whose bounds lie inside another match's (a container and its own label count once: the
 * outer one is kept). Of matches with the same bounds the first (the parent, in tree order) is kept.
 */
private fun List<UiNodeDto>.outermost(): List<UiNodeDto> = filterIndexed { i, a ->
    withIndex().none { (j, b) -> j != i && b.bounds.encloses(a.bounds) && (b.bounds != a.bounds || j < i) }
}

private fun List<Int>.encloses(inner: List<Int>): Boolean =
    this[0] <= inner[0] && this[1] <= inner[1] && inner[2] <= this[2] && inner[3] <= this[3]

private fun UiNodeDto.flatten(): List<UiNodeDto> = listOf(this) + children.orEmpty().flatMap { it.flatten() }

private fun UiNodeDto.label(): String {
    val name = listOfNotNull(text?.let { "\"$it\"" }, desc?.let { "desc \"$it\"" }, id?.let { "id $it" }).joinToString(" ")
    val (l, t, r, b) = bounds
    return "$cls $name at [$l,$t][$r,$b]"
}

/**
 * Sends a finger down at the first of [points], a move to each of the rest every [MOVE_EVERY_MS], then up. Once down
 * went in, the finger is always lifted where the last message landed, even when a move fails or the call is
 * cancelled. False when a message wasn't taken.
 */
internal suspend fun liftedSwipe(points: List<Position>, send: (action: Int, at: Position) -> Boolean): Boolean {
    var last = points.first()
    if (!send(InputMapper.ACTION_DOWN, last)) return false
    var lifted = false
    try {
        for (p in points.drop(1)) {
            delay(MOVE_EVERY_MS.toLong())
            if (!send(InputMapper.ACTION_MOVE, p)) return false
            last = p
        }
        lifted = true
        return send(InputMapper.ACTION_UP, last)
    } finally {
        if (!lifted) withContext(NonCancellable) { send(InputMapper.ACTION_UP, last) }
    }
}

/** [text] in pieces of at most [TEXT_CHUNK] chars, never splitting a surrogate pair. */
private fun chunks(text: String): List<String> {
    val out = mutableListOf<String>()
    var start = 0
    while (start < text.length) {
        var end = minOf(start + TEXT_CHUNK, text.length)
        if (end < text.length && Character.isHighSurrogate(text[end - 1])) end--
        out += text.substring(start, end)
        start = end
    }
    return out
}
