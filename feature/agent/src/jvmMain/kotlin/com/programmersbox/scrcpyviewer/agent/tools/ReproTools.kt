package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.serialProp
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.str
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.strList
import com.programmersbox.scrcpyviewer.agent.BadArgs
import com.programmersbox.scrcpyviewer.agent.PermissionGate
import com.programmersbox.scrcpyviewer.agent.serialOr
import com.programmersbox.scrcpyviewer.repro.ReproPart
import kotlinx.serialization.Serializable

@Serializable
data class SavedReproDto(val file: String, val parts: List<String>, val skipped: Map<String, String>, val bytes: Long)

/** The sources an agent may name, and their parts. A bug report is not one: it takes minutes. */
private val SOURCES = mapOf(
    "video" to ReproPart.Video,
    "steps" to ReproPart.Steps,
    "logcat" to ReproPart.Logcat,
    "network" to ReproPart.Network,
    "screenshot" to ReproPart.Screenshot,
    "device" to ReproPart.Device,
    "layout" to ReproPart.Layout,
)

/** `save_repro`: a repro of a phone's mirror window, as the Repro button saves one. */
internal fun AgentToolsImpl.reproTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "save_repro",
        "Saves a repro of the phone's mirror window to Downloads/Scrcpy Vwr: the last minute of screen video, the " +
            "taps and keys, the log, the captured requests, a screenshot and device info, as Settings › Repro keeps " +
            "them. Typed text is always left out. include narrows the parts; note says what happened. Answers the " +
            "file, the parts in it, and the parts left out with why. Needs the phone's mirror window open.",
        schema(
            AgentToolsImpl.SERIAL to serialProp,
            "note" to str("What happened, saved with the repro."),
            "include" to strList("Only these parts: ${SOURCES.keys.joinToString()}. Omit for every part that is on."),
        ),
        readOnly = false, switch = AgentSwitch.SaveRepros,
    ) {
        val repros = phone.repros ?: return@tool AgentToolsImpl.Reply.Error("Repros can't be saved here.", "unavailable")
        val include = strings("include")?.map { name ->
            when (val key = name.lowercase()) {
                "bugreport", "bug_report", "bug report" ->
                    throw BadArgs("save_repro can't add a bug report: it takes minutes. Take one with bugreport_start.")
                else -> SOURCES[key] ?: throw BadArgs("Unknown source: $name")
            }
        }?.toSet()
        if (include != null && include.isEmpty()) throw BadArgs("include is empty: name at least one of ${SOURCES.keys.joinToString()}, or leave it out for every part that is on.")
        val asked = phoneSerial()
        // A background session keeps no repro: the window it needs is the user's to open.
        if (!repros.isOpen(asked)) return@tool AgentToolsImpl.Reply.Refused(PermissionGate.noWindow(asked))
        val serial = change(AgentSwitch.SaveRepros, "save a repro").serialOr { return@tool it }
        val saved = repros.save(serial, string("note")?.takeIf { it.isNotBlank() }, include, hideTypedText = true)
            ?: return@tool AgentToolsImpl.Reply.Refused(PermissionGate.noWindow(serial))
        val dto = SavedReproDto(
            saved.file.toAbsolutePath().toString(), saved.parts.map { it.name }.sorted(),
            saved.skipped.mapKeys { it.key.name }, saved.bytes,
        )
        ok(dto, "$serial · saved ${saved.file.fileName}")
    }
}
