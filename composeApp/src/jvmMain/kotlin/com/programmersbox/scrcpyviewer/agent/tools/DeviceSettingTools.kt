package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.str
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Reply
import com.programmersbox.scrcpyviewer.agent.BadArgs
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What `set_device_setting` answers: the value before (absent when the phone had none set) and the value set. */
@Serializable
data class DeviceSettingChange(val name: String, val previous: String?, val now: String)

private val SETTING_NAMES = listOf("dark_mode", "font_scale", "animation_scale", "locale", "stay_awake", "show_taps")
private val LOCALE = Regex("""^[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8})*$""")
private val ANIMATION_SCALES = listOf("0", "0.5", "1", "1.5", "2", "5", "10")
private val ANIMATION_KEYS = listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale")
private const val FONT_MIN = 0.85
private const val FONT_MAX = 2.0
private const val LOCALE_NEEDS_SETTINGS = "Changing the language needs the phone's Settings app."

/** `set_device_setting`: one of a fixed list of phone settings, read first so the answer shows what it was. */
internal fun AgentToolsImpl.deviceSettingTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "set_device_setting",
        "Changes one phone setting and answers its previous and new value. Names: ${SETTING_NAMES.joinToString()}. " +
            "dark_mode takes true, false or auto; stay_awake and show_taps take true or false; font_scale takes " +
            "$FONT_MIN to $FONT_MAX; animation_scale takes ${ANIMATION_SCALES.joinToString()}; locale (a language tag " +
            "like fr-CA) can't be changed from here and is refused. previous is the old value in the same words, to " +
            "pass back to undo, with limits: stay_awake's previous is true or false (the phone keeps a setting per power " +
            "source, which isn't restored exactly); animation_scale's previous may name three differing values; a " +
            "value outside the lists above can't be passed back.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "name" to str("The setting to change.", SETTING_NAMES),
            "value" to buildJsonObject {
                put("type", JsonArray(listOf("string", "number", "boolean").map(::JsonPrimitive)))
                put("description", "The new value; what is allowed depends on the name.")
            },
            required = listOf("name", "value"),
        ),
        readOnly = false, switch = AgentSwitch.DeviceSettings,
    ) {
        val name = string("name") ?: throw BadArgs("Pass name: one of ${SETTING_NAMES.joinToString()}.")
        if (name !in SETTING_NAMES) throw BadArgs("Unknown setting \"${name.take(40)}\": use ${SETTING_NAMES.joinToString()}.")
        val raw = string("value")?.trim() ?: throw BadArgs("Pass value for $name.")
        val value = when (name) {
            "font_scale" -> raw.toDoubleOrNull()?.takeIf { it in FONT_MIN..FONT_MAX }?.toString()
                ?: throw BadArgs("value for font_scale is a number from $FONT_MIN to $FONT_MAX.")
            "animation_scale" -> ANIMATION_SCALES.firstOrNull { it.toDouble() == raw.toDoubleOrNull() }
                ?: throw BadArgs("value for animation_scale is one of ${ANIMATION_SCALES.joinToString()}.")
            "locale" -> raw.takeIf { LOCALE.matches(it) }
                ?: throw BadArgs("value for locale is a language tag like en or fr-CA.")
            "dark_mode" -> raw.lowercase().takeIf { it in listOf("true", "false", "auto") }
                ?: throw BadArgs("value for dark_mode is true, false or auto.")
            else -> raw.lowercase().takeIf { it == "true" || it == "false" }
                ?: throw BadArgs("value for $name is true or false.")
        }
        if (name == "locale") return@tool Reply.Error(LOCALE_NEEDS_SETTINGS, "language needs Settings")
        change(AgentSwitch.DeviceSettings, "change $name to $value")?.let { return@tool it }
        val serial = phoneSerial()
        val previous = when (name) {
            "dark_mode" -> when (phone.adb.shell(serial, "cmd uimode night").substringAfter(':', "").trim()) {
                "yes" -> "true"
                "no" -> "false"
                "auto" -> "auto"
                else -> null
            }
            "font_scale" -> number(phone.adb.shell(serial, "settings get system font_scale"))
            "animation_scale" -> {
                val values = ANIMATION_KEYS.map { number(phone.adb.shell(serial, "settings get global $it")) }
                if (values.distinct().size == 1) values.first() else ANIMATION_KEYS.zip(values).joinToString { (k, v) -> "${k.substringBefore('_')} $v" }
            }
            "stay_awake" -> unset(phone.adb.shell(serial, "settings get global stay_on_while_plugged_in"))
                ?.let { ((it.toIntOrNull() ?: 0) != 0).toString() }
            else -> unset(phone.adb.shell(serial, "settings get system show_touches"))?.let { (it == "1").toString() }
        }
        val command = when (name) {
            "dark_mode" -> "cmd uimode night ${mapOf("true" to "yes", "false" to "no", "auto" to "auto").getValue(value)}"
            "font_scale" -> "settings put system font_scale $value"
            "animation_scale" -> ANIMATION_KEYS.joinToString(" && ", "(", ")") { "settings put global $it $value" }
            "stay_awake" -> "svc power stayon $value"
            else -> "settings put system show_touches ${if (value == "true") 1 else 0}"
        }
        val (out, exit) = runWithExit(serial, command)
        if (exit != 0) return@tool failed("Couldn't change $name", out, exit, serial)
        ok(DeviceSettingChange(name, previous, value), "$serial · $name $value")
    }
}

/** A `settings get` answer: null when blank or the word "null" (not set). */
private fun unset(out: String): String? = out.trim().takeIf { it.isNotEmpty() && it != "null" }

private const val EXIT = "__svwr_exit="
private const val SHOWN_OUTPUT = 300

/** An error naming [what] with the start of the command's own words, so the agent sees the phone's reason. */
private fun failed(what: String, out: String, exit: Int?, serial: String): Reply.Error {
    val detail = out.trim().ifEmpty { if (exit == null) "no answer from the phone" else "exit code $exit" }.take(SHOWN_OUTPUT)
    return Reply.Error("$what: $detail", "$serial · failed")
}

/** Runs [cmd] with its exit code echoed after it: the output before the marker, and the code (null when missing). */
private suspend fun AgentToolsImpl.runWithExit(serial: String, cmd: String): Pair<String, Int?> {
    val raw = phone.adb.shell(serial, "$cmd 2>&1; echo $EXIT\$?")
    val at = raw.lastIndexOf(EXIT)
    if (at < 0) return raw to null
    return raw.substring(0, at) to raw.substring(at + EXIT.length).trim().toIntOrNull()
}

/** A `settings get` answer that is a number; error text and "null" count as not set. */
private fun number(out: String): String? = unset(out)?.takeIf { it.toDoubleOrNull() != null }
