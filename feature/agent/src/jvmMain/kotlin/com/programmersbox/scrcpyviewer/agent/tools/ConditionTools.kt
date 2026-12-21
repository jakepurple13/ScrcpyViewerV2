package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.int
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.str
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.switchOff
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Reply
import com.programmersbox.scrcpyviewer.agent.BadArgs
import com.programmersbox.scrcpyviewer.agent.ChangeLevel
import com.programmersbox.scrcpyviewer.agent.level
import com.programmersbox.scrcpyviewer.agent.isOn
import com.programmersbox.scrcpyviewer.agent.serialOr
import com.programmersbox.scrcpyviewer.agent.ConditionDto
import com.programmersbox.scrcpyviewer.agent.presetName
import com.programmersbox.scrcpyviewer.agent.presetOf
import com.programmersbox.scrcpyviewer.capture.ConditionPreset
import com.programmersbox.scrcpyviewer.capture.ConditionState
import com.programmersbox.scrcpyviewer.capture.NetworkCondition
import com.programmersbox.scrcpyviewer.capture.OfflineScope
import com.programmersbox.scrcpyviewer.capture.SetBy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** What set_network_conditions and clear_network_conditions answer: the condition before, to pass back, and now. */
@Serializable
internal data class ConditionChange(val message: String, val previous: ConditionDto, val now: ConditionDto)

private val PRESETS = ConditionPreset.entries.map(::presetName)
private val SCOPES = listOf("captured_apps", "whole_phone")
private const val NEEDS_CAPTURE = "Network conditions apply to captured traffic: start capture first (start_capture)."

/** Ends a closed session's conditions off the transport's thread. */
private val endScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/**
 * `set_network_conditions` and `clear_network_conditions`: one condition per phone, in its mirror window, under the
 * "Set network conditions" switch ("Offline for the whole phone" too for the whole phone). The condition a session
 * set ends with the session unless someone changed it since.
 */
internal fun AgentToolsImpl.conditionTools(reg: AgentToolsImpl.Registrar) {
    reg.session.onClose {
        val id = reg.session.sessionId ?: return@onClose
        val controllers = registry.controllers.value.values.toList()
        endScope.launch {
            for (c in controllers) {
                val by = c.conditionState.value.setBy as? SetBy.Agent ?: continue
                if (by.session == id) c.endAgentCondition(by)
            }
        }
    }
    reg.tool(
        "set_network_conditions",
        "Puts a network condition on a phone's captured traffic, to test the app on a bad network. preset: " +
            "${PRESETS.joinToString()} (custom takes latency_ms 0-2000, down_kbps and up_kbps 50-20000, loss_percent " +
            "0-50; out of range values are clamped). offline cuts the captured apps; scope whole_phone also turns off " +
            "Wi-Fi and mobile data (USB only, its own setting). Needs capture running in the phone's mirror window. " +
            "Answers the previous condition, to pass back to undo. It ends when your session ends. May wait for the " +
            "user to allow it.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "preset" to str("The condition.", PRESETS),
            "latency_ms" to int("custom: added latency in ms.", 0, NetworkCondition.MAX_LATENCY_MS),
            "down_kbps" to int("custom: download rate in kbps.", NetworkCondition.MIN_KBPS, NetworkCondition.MAX_KBPS),
            "up_kbps" to int("custom: upload rate in kbps.", NetworkCondition.MIN_KBPS, NetworkCondition.MAX_KBPS),
            "loss_percent" to int("custom: share of data lost, 0 to 50.", 0, NetworkCondition.MAX_LOSS),
            "scope" to str("offline: captured_apps (default) or whole_phone.", SCOPES),
            required = listOf("preset"),
        ),
        readOnly = false, switch = AgentSwitch.NetworkConditions,
    ) {
        val name = string("preset") ?: throw BadArgs("Pass preset: one of ${PRESETS.joinToString()}.")
        val preset = presetOf(name) ?: throw BadArgs("Unknown preset \"${name.take(40)}\": use ${PRESETS.joinToString()}.")
        val scopeName = string("scope") ?: "captured_apps"
        if (scopeName !in SCOPES) throw BadArgs("scope is captured_apps or whole_phone.")
        val whole = preset == ConditionPreset.Offline && scopeName == "whole_phone"
        val condition = when (preset) {
            ConditionPreset.Custom -> {
                val d = NetworkCondition.of(ConditionPreset.Custom)
                NetworkCondition.custom(
                    int("latency_ms") ?: d.latencyMs, int("down_kbps") ?: d.downKbps!!,
                    int("up_kbps") ?: d.upKbps!!, int("loss_percent") ?: d.lossPercent,
                )
            }
            ConditionPreset.Offline -> NetworkCondition.of(preset).copy(scope = if (whole) OfflineScope.WholePhone else OfflineScope.CapturedApps)
            else -> NetworkCondition.of(preset)
        }
        val serial = serial()
        val c = registry.controller(serial) ?: return@tool missing(serial)
        if (!settings().isOn(AgentSwitch.NetworkConditions)) return@tool Reply.Refused(switchOff(AgentSwitch.NetworkConditions))
        if (whole && !settings().isOn(AgentSwitch.WholePhoneOffline)) return@tool Reply.Refused(switchOff(AgentSwitch.WholePhoneOffline))
        if (!c.shaping) return@tool Reply.Error(NEEDS_CAPTURE, "$serial · capture not running")
        if (whole) c.wholePhoneNote?.let { return@tool Reply.Error(it, "$serial · whole phone not possible") }
        val label = conditionLabel(condition)
        // The whole phone turns the radios off: it asks every time when either switch is at Ask (a grant from another
        // change never covers it), and goes without asking only when both are at Allow.
        val asks = whole && (settings().level(AgentSwitch.NetworkConditions) == ChangeLevel.Ask ||
            settings().level(AgentSwitch.WholePhoneOffline) == ChangeLevel.Ask)
        val gateSwitch = if (whole) AgentSwitch.WholePhoneOffline else AgentSwitch.NetworkConditions
        val gated = if (asks) confirmEveryTime(gateSwitch, "set $label", serial) else change(gateSwitch, "set $label", serial)
        val phone = gated.serialOr { return@tool it }
        if (!settings().isOn(AgentSwitch.NetworkConditions)) return@tool Reply.Refused(switchOff(AgentSwitch.NetworkConditions))
        actionWords = "set $label"
        val before = c.agentSetCondition(condition, SetBy.Agent(session.sessionId.orEmpty(), tool))
            ?: return@tool Reply.Error(
                "Capture stopped, the mirror window closed, or the phone left USB while this call waited. Nothing was set.",
                "$phone · not set",
            )
        val now = c.conditionState.value
        ok(ConditionChange("$label on $phone.", ConditionDto.of(before), ConditionDto.of(now)), "$phone · ${condition.preset.title}")
    }
    reg.tool(
        "clear_network_conditions",
        "Puts a phone's network back to normal (no added delay). Answers the previous condition.",
        schema(AgentToolsImpl.SERIAL to serialProp),
        readOnly = false, switch = null, describesSwitch = AgentSwitch.NetworkConditions,
    ) {
        // Letting go of an agent's condition never asks and is never refused, like stop_capture; the user's own
        // condition is theirs, so clearing it follows the switch like setting one.
        val serial = serial()
        val c = registry.controller(serial) ?: return@tool missing(serial)
        val current = c.conditionState.value
        if (!current.condition.isNormal && current.setBy == SetBy.User) {
            change(AgentSwitch.NetworkConditions, "clear network conditions", serial).serialOr { return@tool it }
        }
        val before = if (current.condition.isNormal) {
            current
        } else {
            c.agentSetCondition(NetworkCondition.Normal, SetBy.Agent(session.sessionId.orEmpty(), tool), needsCapture = false)
                ?: c.conditionState.value
        }
        ok(ConditionChange("Normal network on $serial.", ConditionDto.of(before), ConditionDto.of(c.conditionState.value)), "$serial · normal")
    }
}

/** "Slow 3G (400 ms · 400 kbps down · 400 kbps up)", "Offline (whole phone)". */
internal fun conditionLabel(c: NetworkCondition): String = when {
    c.isNormal -> "Normal"
    c.isOffline -> if (c.scope == OfflineScope.WholePhone) "Offline (whole phone)" else "Offline (captured apps)"
    else -> "${c.preset.title} (${c.summary()})"
}
