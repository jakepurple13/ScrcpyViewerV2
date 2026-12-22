package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.actions.ActionSource
import com.programmersbox.scrcpyviewer.actions.CustomAction
import com.programmersbox.scrcpyviewer.actions.StepsAction
import com.programmersbox.scrcpyviewer.actions.macros.MacroStep
import com.programmersbox.scrcpyviewer.actions.macros.PlayResult
import com.programmersbox.scrcpyviewer.actions.macros.Type
import com.programmersbox.scrcpyviewer.actions.macros.stepSummary
import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.str
import com.programmersbox.scrcpyviewer.agent.BadArgs
import com.programmersbox.scrcpyviewer.agent.serialOr
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One macro in `list_macros`: [steps] are summaries; [textLeftOut] the steps (1-based) that need `text`. */
@Serializable
data class MacroDto(val id: String, val name: String, val timing: String, val steps: List<String>, val textLeftOut: List<Int>)

@Serializable
data class MacroListDto(val macros: List<MacroDto>)

/** One step of a play: [result] is "done", "failed" or "not run"; a failed step has its [reason]. */
@Serializable
data class MacroStepDto(val step: Int, val summary: String, val result: String, val reason: String? = null)

@Serializable
data class MacroPlayDto(val macro: String, val result: String, val steps: List<MacroStepDto>)

private const val CHIP_NAME = 60

/** `list_macros` and `play_macro`: the user's recorded macros, and playing one on a phone. */
internal fun AgentToolsImpl.macroTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "list_macros",
        "Lists the macros the user recorded (taps, swipes, keys, typing and waits played in order) with a summary " +
            "of each step. textLeftOut names the steps whose typed text was left out of the macro: play_macro needs " +
            "text for them. Typed text is never shown. It only reads; it never plays one.",
        schema(),
        readOnly = true, switch = AgentSwitch.MacrosList,
    ) {
        val macros = phone.actions().filterIsInstance<StepsAction>().map { m ->
            MacroDto(m.id, m.name, m.timing.name, m.steps.map(::agentSummary), leftOut(m.steps))
        }
        ok(MacroListDto(macros), "${macros.size} macros")
    }

    reg.tool(
        "play_macro",
        "Plays one of the user's macros (see list_macros) on the phone, by id or name, and answers each step's " +
            "result: done, failed (with the reason) or not run. A step whose text was left out needs text, e.g. " +
            "{\"2\": \"hello\"}; that text is used for this play only, and a play missing it is refused before any step. " +
            "A macro an agent made or changed asks the user every time.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "macro" to str("The macro's id or name from list_macros."),
            "text" to buildJsonObject {
                put("type", "object")
                put("additionalProperties", buildJsonObject { put("type", "string") })
                put("description", "Text for the steps list_macros names in textLeftOut, by step number.")
            },
        ),
        readOnly = false, switch = AgentSwitch.MacrosPlay,
    ) {
        val runner = phone.macros ?: return@tool AgentToolsImpl.Reply.Error("Macros can't play here.", "unavailable")
        val macro = findMacro(phone.actions())
        val texts = stringMap("text").orEmpty().mapKeys { (k, _) ->
            k.toIntOrNull()?.takeIf { it in 1..macro.steps.size }
                ?: throw BadArgs("text keys are step numbers from 1 to ${macro.steps.size}; got \"${k.take(CHIP_NAME)}\".")
        }
        // Refused before the gate: a play missing text would run the steps before it, then stop half done.
        val missing = leftOut(macro.steps).filter { texts[it].isNullOrEmpty() }
        if (missing.isNotEmpty()) {
            val which = if (missing.size == 1) "Step ${missing.single()} needs" else "Steps ${missing.joinToString()} need"
            throw BadArgs("$which text: pass text, e.g. {\"${missing.first()}\": \"…\"} (see textLeftOut in list_macros).")
        }
        val verb = "play ${macro.name.take(CHIP_NAME)}"
        // A macro an agent wrote or changed gets one prompt for this play alone, as run_action does.
        val gated = if (macro.source == ActionSource.Ai) confirmEveryTime(AgentSwitch.MacrosPlay, verb) else change(AgentSwitch.MacrosPlay, verb)
        val serial = gated.serialOr { return@tool it }
        val result = try {
            runner.play(serial, macro.steps, macro.timing, texts)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PlayResult.Failed(1, "Step 1: couldn't reach the phone (${e.message ?: e::class.simpleName})")
        }
        val failedAt = (result as? PlayResult.Failed)?.step
        val steps = macro.steps.mapIndexed { i, step ->
            val n = i + 1
            when {
                failedAt == null || n < failedAt -> MacroStepDto(n, agentSummary(step), "done")
                n == failedAt -> MacroStepDto(n, agentSummary(step), "failed", (result as PlayResult.Failed).reason)
                else -> MacroStepDto(n, agentSummary(step), "not run")
            }
        }
        val dto = MacroPlayDto(macro.name, if (failedAt == null) "done" else "failed", steps)
        ok(dto, "$serial · played ${macro.name.take(CHIP_NAME)}" + if (failedAt != null) " · failed at step $failedAt" else "")
    }
}

/** [stepSummary], without what a Type step types: it can be a password. */
private fun agentSummary(step: MacroStep): String = if (step is Type && step.text != null) "Type text" else stepSummary(step)

private fun leftOut(steps: List<MacroStep>): List<Int> = steps.mapIndexedNotNull { i, s -> (i + 1).takeIf { s is Type && s.text == null } }

/**
 * The macro whose id is `macro`, else whose name is (exactly, then ignoring case). Refuses a quick action, a name two
 * macros share, or no match, naming what there is.
 */
private fun AgentToolsImpl.Call.findMacro(actions: List<CustomAction>): StepsAction {
    val asked = string("macro") ?: throw BadArgs("Pass macro: an id or name from list_macros.")
    val macros = actions.filterIsInstance<StepsAction>()
    macros.firstOrNull { it.id == asked }?.let { return it }
    val exact = macros.filter { it.name == asked }
    val found = exact.ifEmpty { macros.filter { it.name.equals(asked, ignoreCase = true) } }
    if (found.size == 1) return found.single()
    if (found.size > 1) {
        throw BadArgs("${found.size} macros are named like \"${asked.take(CHIP_NAME)}\": pass one id (${found.joinToString { it.id }}).")
    }
    actions.firstOrNull { it !is StepsAction && (it.id == asked || it.name.equals(asked, ignoreCase = true)) }?.let {
        throw BadArgs("\"${it.name}\" is a quick action, not a macro. Use run_action.")
    }
    val names = macros.joinToString { "\"${it.name}\"" }.ifEmpty { "none yet" }
    throw BadArgs("No macro \"${asked.take(CHIP_NAME)}\". Macros: $names.")
}
