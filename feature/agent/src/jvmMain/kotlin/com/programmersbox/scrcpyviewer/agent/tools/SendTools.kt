package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.adb.ShellResult
import com.programmersbox.scrcpyviewer.agent.AgentLabels
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.str
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Reply
import com.programmersbox.scrcpyviewer.agent.BadArgs
import com.programmersbox.scrcpyviewer.agent.serialOr
import com.programmersbox.scrcpyviewer.links.Extra
import com.programmersbox.scrcpyviewer.links.ExtraType
import com.programmersbox.scrcpyviewer.links.shellArg
import com.programmersbox.scrcpyviewer.send.ActivityFlags
import com.programmersbox.scrcpyviewer.send.ActivityRequest
import com.programmersbox.scrcpyviewer.send.BroadcastRequest
import com.programmersbox.scrcpyviewer.send.DEFAULT_ACTION
import com.programmersbox.scrcpyviewer.send.NOTIFICATION_MIN_SDK
import com.programmersbox.scrcpyviewer.send.NotificationRequest
import com.programmersbox.scrcpyviewer.send.NotificationStyle
import com.programmersbox.scrcpyviewer.send.SendEntry
import com.programmersbox.scrcpyviewer.send.SendKind
import com.programmersbox.scrcpyviewer.send.SendRequest
import com.programmersbox.scrcpyviewer.send.StoredRequest
import com.programmersbox.scrcpyviewer.send.parseComponents
import com.programmersbox.scrcpyviewer.send.problem
import com.programmersbox.scrcpyviewer.send.sendOutcome
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val LAUNCHER_ACTION = "android.intent.action.MAIN"

private val STYLES = mapOf("big_text" to NotificationStyle.BigText, "default" to NotificationStyle.Default, "inbox" to NotificationStyle.Inbox)
private val FLAGS = mapOf("none" to ActivityFlags.None, "new_task" to ActivityFlags.NewTask, "new_task_clear_top" to ActivityFlags.NewTaskClearTop)
private val TYPES = ExtraType.entries.associateBy { it.name.lowercase() }

/** Longest title, text, action or data an agent may pass; a notification's text can be a few lines. */
private const val MAX_FIELD = 4_000

/** Most characters of an agent's text in the Ask prompt; the prompt is the user's only check. */
private const val PROMPT_TEXT = 60

/** [text] for the Ask prompt: one line, at most [PROMPT_TEXT] characters. */
private fun promptText(text: String): String {
    val line = text.map { if (it.isISOControl() || it.isWhitespace()) ' ' else it }.joinToString("").trim()
    return if (line.length <= PROMPT_TEXT) line else line.take(PROMPT_TEXT - 1) + "…"
}

private val extrasProp = buildJsonObject {
    put("type", "array")
    put("description", "Intent extras: each {key, type (${TYPES.keys.joinToString()}), value}.")
    put(
        "items",
        buildJsonObject {
            put("type", "object")
            put(
                "properties",
                buildJsonObject {
                    put("key", str("The extra's name."))
                    put("type", str("Its type.", TYPES.keys.toList()))
                    put("value", str("Its value as text: 3, 1.5, true."))
                },
            )
            put("required", JsonArray(listOf("key", "type", "value").map(::JsonPrimitive)))
        },
    )
}

/**
 * `post_notification`, `send_broadcast` and `start_activity`: the Send tab's three senders, each under its own switch.
 * They build the same commands the tab does and record a send that worked in the phone's Recent list, by the agent.
 */
internal fun AgentToolsImpl.sendTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "post_notification",
        "Posts a test notification on the phone, as the shell (it shows as \"Shell\"; a new one replaces the last). " +
            "Android 10 or newer. style: ${STYLES.keys.joinToString()} (default big_text; inbox shows each line of text).",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "title" to str("The notification's title."),
            "text" to str("Its text."),
            "style" to str("The style.", STYLES.keys.toList()),
            required = listOf("title", "text"),
        ),
        readOnly = false, switch = AgentSwitch.PostNotifications,
    ) {
        val title = field("title") ?: throw BadArgs("Pass title.")
        val text = field("text") ?: throw BadArgs("Pass text.")
        val style = string("style")?.let { STYLES[it] ?: throw BadArgs("style is one of ${STYLES.keys.joinToString()}.") } ?: NotificationStyle.BigText
        val r = NotificationRequest(title, text, style)
        val serial = change(AgentSwitch.PostNotifications, "post “${promptText(title)}”").serialOr { return@tool it }
        val sdk = runWithExit(serial, "getprop ro.build.version.sdk").first.trim().lines().firstOrNull()?.trim()?.toIntOrNull()
        if (sdk != null && sdk < NOTIFICATION_MIN_SDK) {
            return@tool Reply.Error("Needs Android 10 or newer: this phone is on SDK $sdk.", "$serial · needs Android 10")
        }
        send(this, serial, SendKind.Notification, r)
    }

    reg.tool(
        "send_broadcast",
        "Sends a broadcast with `am broadcast`: an action, optionally to one receiver (component package/.Receiver; since " +
            "Android 8 most apps only receive broadcasts sent to their component), with extras. Answers the phone's result line.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "action" to str("The intent action, e.g. com.example.DEBUG_PUSH."),
            "component" to str("The receiver, package/.Receiver."),
            "extras" to extrasProp,
            required = listOf("action"),
        ),
        readOnly = false, switch = AgentSwitch.SendBroadcasts,
    ) {
        val action = field("action") ?: throw BadArgs("Pass action: the intent action.")
        val r = BroadcastRequest(action, component("component").orEmpty(), extras())
        val serial = change(AgentSwitch.SendBroadcasts, "send ${promptText(r.name)}").serialOr { return@tool it }
        send(this, serial, SendKind.Broadcast, r)
    }

    reg.tool(
        "start_activity",
        "Starts an app's activity with `am start -W` and answers how long it took. Pass component (package/.Activity), or " +
            "package alone for its launcher activity. action defaults to android.intent.action.VIEW for a component and " +
            "android.intent.action.MAIN for a package; flags: " +
            "${FLAGS.keys.joinToString()}.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "component" to str("The activity, package/.Activity."),
            "package" to str("An app: its launcher activity, when component is left out."),
            "action" to str("The intent action."),
            "data" to str("A data URI."),
            "flags" to str("Launch flags.", FLAGS.keys.toList()),
            "extras" to extrasProp,
        ),
        readOnly = false, switch = AgentSwitch.StartActivities,
    ) {
        val given = component("component")
        val pkg = string("package")
        if (given == null && pkg == null) throw BadArgs("Pass component (package/.Activity) or package.")
        val flags = string("flags")?.let { FLAGS[it] ?: throw BadArgs("flags is one of ${FLAGS.keys.joinToString()}.") } ?: ActivityFlags.None
        // A launcher is opened the way the launcher opens it; a named component keeps the Send tab's default.
        val action = field("action") ?: if (given == null) LAUNCHER_ACTION else DEFAULT_ACTION
        val data = field("data").orEmpty()
        val extras = extras()
        val serial = change(AgentSwitch.StartActivities, "start ${promptText(given?.substringAfterLast('/') ?: pkg!!)}").serialOr { return@tool it }
        val target = given ?: run {
            val dump = runWithExit(serial, "dumpsys package ${shellArg(pkg!!)}").first
            parseComponents(pkg, dump).launcher
                ?: return@tool Reply.Error("No launchable activity in $pkg: pass component.", "$serial · no activity")
        }
        send(this, serial, SendKind.Activity, ActivityRequest(target, action, data, flags, extras))
    }
}

/** [name] as typed, or null when left out; refused past [MAX_FIELD] characters. */
private fun AgentToolsImpl.Call.field(name: String): String? =
    rawString(name)?.takeIf { it.isNotBlank() }?.also { if (it.length > MAX_FIELD) throw BadArgs("$name is at most $MAX_FIELD characters.") }

/** A component argument: package/.Class, no spaces. */
private fun AgentToolsImpl.Call.component(name: String): String? = string(name)?.also {
    val slash = it.indexOf('/')
    if (slash <= 0 || slash == it.lastIndex || it.any { c -> c.isWhitespace() || c.isISOControl() }) {
        throw BadArgs("$name is package/.Class, like com.example/.MainActivity.")
    }
}

/** The `extras` argument, each checked as the Send tab checks its rows. */
private fun AgentToolsImpl.Call.extras(): List<Extra> = objects("extras").orEmpty().map { o ->
    val key = o["key"]?.takeIf { it.isNotBlank() } ?: throw BadArgs("Each extra needs a key.")
    val type = o["type"]?.let { TYPES[it.lowercase()] } ?: throw BadArgs("extra $key: type is one of ${TYPES.keys.joinToString()}.")
    val e = Extra(type, key, o["value"] ?: throw BadArgs("extra $key: pass a value."))
    e.problem()?.let { throw BadArgs("extra $key: $it.") }
    e
}

/** Runs [r] on [serial], reads the phone's answer as the Send tab does, and records a send that worked. */
private suspend fun AgentToolsImpl.send(call: AgentToolsImpl.Call, serial: String, kind: SendKind, r: SendRequest): Reply {
    val command = r.deviceCommand()
    val (out, exit) = runWithExit(serial, command)
    val o = sendOutcome(r, ShellResult(out, exit, 1))
    if (!o.ok) {
        return Reply.Error(listOfNotNull(o.headline, o.raw?.takeIf { it != o.headline }).joinToString("\n"), "$serial · not sent")
    }
    phone.sends?.record(serial, SendEntry(kind, StoredRequest.of(r), System.currentTimeMillis(), agent = AgentLabels.label(call.session.toolName)))
    return Reply.Ok("${o.headline}\nRan: $command", "$serial · ${o.headline.take(40)}")
}
