package com.programmersbox.scrcpyviewer.agent

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable

/** How much an AI agent may do on its own. */
enum class AgentControl { Off, Ask, Allow }

/** Settings for the local MCP server that lets AI agents use Scrcpy Vwr. Off by default. */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class AgentSettings(
    val enabled: Boolean = false,
    /** Read and private-data switches by [AgentSwitch.id]; a missing id means the switch's default. */
    val switches: Map<String, Boolean> = emptyMap(),
    /** Change tools' levels by [AgentSwitch.id]; a missing id means its [defaultLevel], Allow read as [newToolLevel]. */
    val changeLevels: Map<String, ChangeLevel> = emptyMap(),
    /** Where a change tool added later starts when its default is Allow: Allow on new installs, the old mode on migrated ones. */
    val newToolLevel: ChangeLevel = ChangeLevel.Allow,
    /** Where an agent's session runs: asked in its chat, or set here ([SessionMode]). */
    val sessionMode: SessionMode = SessionMode.Ask,
    /** A system notification when an agent takes control of a phone or loses it ([ControlNotices]). */
    val notifyControl: Boolean = true,
    /**
     * Legacy fields, read only to migrate old files in [normalized]; null afterwards and never written (an older build
     * decodes a null `control` as invalid and resets the whole file).
     */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val control: AgentControl? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val allApps: Boolean? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER) val clearAndSave: Boolean? = null,
    /** The old global Ask me / Allow, read only to migrate ([migrateLevels]); null afterwards and never written. */
    @EncodeDefault(EncodeDefault.Mode.NEVER) val changeMode: ChangeMode? = null,
    val hideSecrets: Boolean = true,
    val extraSecretNames: List<String> = emptyList(),
    val bodyLimitKb: Int = DEFAULT_BODY_LIMIT_KB,
    val port: Int = DEFAULT_PORT,
    val portFallback: Boolean = true,
    /** The access key (a secret): never log it. Null until first generated. */
    val key: String? = null,
) {
    /** Port and body limit back to defaults when a hand-edited file holds an unsupported value. */
    fun normalized(): AgentSettings = migrateLegacy().migrateLevels().copy(
        port = if (validPort(port)) port else DEFAULT_PORT,
        bodyLimitKb = if (bodyLimitKb in BODY_LIMITS_KB) bodyLimitKb else DEFAULT_BODY_LIMIT_KB,
    )

    /** Old Off turns every Changes switch off (Ask mode), old Allow is change mode Allow; copies allApps and clearAndSave. */
    private fun migrateLegacy(): AgentSettings {
        if (control == null && allApps == null && clearAndSave == null) return this
        val next = switches.toMutableMap()
        var mode = changeMode ?: ChangeMode.Ask
        when (control) {
            AgentControl.Off -> {
                mode = ChangeMode.Ask
                AgentSwitch.entries.filter { it.kind == SwitchKind.Changes }.forEach { next.putIfAbsent(it.id, false) }
            }
            AgentControl.Allow -> mode = ChangeMode.Allow
            AgentControl.Ask, null -> Unit
        }
        allApps?.let { next.putIfAbsent(AgentSwitch.AllApps.id, it) }
        clearAndSave?.let { next.putIfAbsent(AgentSwitch.ClearSave.id, it) }
        return copy(switches = next, changeMode = mode, control = null, allApps = null, clearAndSave = null)
    }

    /**
     * Once, for a file from before levels, which always holds [changeMode] (older builds wrote every default): the
     * install keeps its settings, so each change tool that was on takes the old mode and one that was off is Off, and
     * tools added later start at the old mode. A file without it (a new install, or one saved by this build, whose
     * [changeLevels] may be empty) keeps the new defaults.
     */
    private fun migrateLevels(): AgentSettings {
        if (changeMode == null) return this
        if (changeLevels.isNotEmpty()) return copy(changeMode = null)
        val mode = if (changeMode == ChangeMode.Allow) ChangeLevel.Allow else ChangeLevel.Ask
        val changes = AgentSwitch.entries.filter { it.kind == SwitchKind.Changes }
        val levels = changes.associate { s ->
            s.id to when {
                !(switches[s.id] ?: s.default) -> ChangeLevel.Off
                // Newer than the old mode: its Allow was never about downloading an Android version.
                s == AgentSwitch.EmulatorsCreate -> ChangeLevel.Ask
                else -> mode
            }
        }
        return copy(switches = switches - changes.map { it.id }.toSet(), changeLevels = levels, newToolLevel = mode, changeMode = null)
    }

    /** Never includes [key]. */
    override fun toString(): String =
        "AgentSettings(enabled=$enabled, switches=$switches, changeLevels=$changeLevels, newToolLevel=$newToolLevel, sessionMode=$sessionMode, notifyControl=$notifyControl, " +
            "hideSecrets=$hideSecrets, extraSecretNames=$extraSecretNames, bodyLimitKb=$bodyLimitKb, " +
            "port=$port, portFallback=$portFallback, key=${if (key == null) "null" else "***"})"
}

const val DEFAULT_PORT = 47321
const val DEFAULT_BODY_LIMIT_KB = 64
val BODY_LIMITS_KB = listOf(16, 64, 256)

fun validPort(p: Int) = p in 1024..65535
