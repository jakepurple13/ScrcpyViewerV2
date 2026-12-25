package com.programmersbox.scrcpyviewer.agent.tools

import com.programmersbox.scrcpyviewer.agent.AgentSwitch
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.bool
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.int
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.schema
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Companion.str
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl.Reply
import com.programmersbox.scrcpyviewer.agent.BadArgs
import com.programmersbox.scrcpyviewer.agent.QUESTION_NAME_CHARS
import com.programmersbox.scrcpyviewer.agent.createQuestion
import com.programmersbox.scrcpyviewer.agent.deleteQuestion
import com.programmersbox.scrcpyviewer.agent.oneLine
import com.programmersbox.scrcpyviewer.agent.questionName
import com.programmersbox.scrcpyviewer.agent.runQuestion
import com.programmersbox.scrcpyviewer.emulator.AvdKind
import com.programmersbox.scrcpyviewer.emulator.AvdState
import com.programmersbox.scrcpyviewer.emulator.CreatePlan
import com.programmersbox.scrcpyviewer.emulator.CreateRequest
import com.programmersbox.scrcpyviewer.emulator.EmulatorControl
import com.programmersbox.scrcpyviewer.emulator.EmulatorInfo
import com.programmersbox.scrcpyviewer.emulator.Outcome
import com.programmersbox.scrcpyviewer.emulator.PendingState
import com.programmersbox.scrcpyviewer.emulator.deviceProfiles
import com.programmersbox.scrcpyviewer.emulator.formatSize
import kotlinx.serialization.Serializable

/**
 * One emulator in `list_emulators`, or a new one on its way: that has no [id] yet. [state] is one of the words the tool's
 * description lists, [serial] is there while it starts, runs and stops, [percent] while it downloads, and [reason] says why
 * it failed or what it waits for.
 */
@Serializable
data class EmulatorDto(
    val id: String?,
    val name: String,
    val kind: String,
    val androidVersion: String?,
    val api: String?,
    val state: String,
    val serial: String? = null,
    val percent: Int? = null,
    val reason: String? = null,
)

/** [problem]: why emulators can be missing. */
@Serializable
data class EmulatorListDto(val emulators: List<EmulatorDto>, val problem: String? = null)

/** One Android version in `list_android_versions`. [downloadBytes] is left out for an installed one. */
@Serializable
data class AndroidVersionDto(
    val api: String,
    val name: String,
    val kinds: List<String>,
    val playStore: Boolean,
    val installed: Boolean,
    val downloadBytes: Long?,
    val licenseNeeded: Boolean,
)

/** [googleListLoaded] false: only installed versions are listed. [notices] is what the user has to do, or check. */
@Serializable
data class AndroidVersionListDto(val versions: List<AndroidVersionDto>, val googleListLoaded: Boolean, val notices: List<String>)

/** What a change did, with the [emulator] as it is now. [downloadBytes]: what a new one downloads first. */
@Serializable
data class EmulatorChangeDto(val message: String, val emulator: EmulatorDto? = null, val downloadBytes: Long? = null)

/** Longest reason in an answer: one can come from the emulator's own log. */
private const val REASON_CHARS = 300

/** How many emulators an error names. */
private const val NAMED = 20

private const val EMULATOR = "emulator"

private val emulatorProp = str("The emulator's id or name from list_emulators.")

private val AvdKind.word: String get() = name.lowercase()

/** "phones: Pixel 9, Pixel 9 Pro; tablets: …": what `device` takes. */
private val devicesByKind: String = AvdKind.entries.joinToString("; ") { kind ->
    "${kind.word}: " + deviceProfiles.filter { it.kind == kind }.joinToString { it.name }
}

/**
 * The emulators on this computer. They have no phone, so none takes a serial, and their questions show in the main window
 * ([AgentToolsImpl.Call.changeApp]). What would be refused anyway is refused before the user is asked, and [EmulatorControl]
 * checks everything again after they answered.
 */
internal fun AgentToolsImpl.emulatorTools(reg: AgentToolsImpl.Registrar) {
    listTools(reg)
    createTool(reg)
    runTools(reg)
    deleteTool(reg)
}

private fun AgentToolsImpl.listTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "list_emulators",
        "Lists the Android emulators on this computer: id, name, kind, Android version, API level and state (stopped, " +
            "starting, running, stopping, waiting, downloading, unpacking, creating or failed). serial is there while one " +
            "starts or runs, also when the user or another program started it: use it with the phone tools once the state is " +
            "running. percent says how far a download is, reason why one failed or what the user has to do. A new emulator " +
            "has no id until it is created. Only the user can wipe an emulator's data, in Scrcpy Vwr.",
        schema(), readOnly = true, switch = AgentSwitch.EmulatorsList,
    ) {
        val control = phone.emulators ?: return@tool noEmulators()
        val list = control.emulators()
        val problem = list.problem?.let { control.said(it) }
        // An empty list would say that there are none.
        if (problem != null && list.emulators.isEmpty()) return@tool problem(problem)
        ok(EmulatorListDto(list.emulators.map { control.dto(it) }, problem), "${list.emulators.size} emulators")
    }

    reg.tool(
        "list_android_versions",
        "Lists the Android versions an emulator can be created on, newest first: api (pass it to create_emulator), name, " +
            "the kinds it is for, whether it has the Play Store, whether it is installed, and else its download size. " +
            "licenseNeeded: the user has to accept Google's license first, by creating an emulator with that version in " +
            "Scrcpy Vwr once; you can't accept it. googleListLoaded false means that only installed versions are listed. " +
            "Only the user can delete an Android version.",
        schema("kind" to kindProp("Only versions for this kind.")),
        readOnly = true, switch = AgentSwitch.EmulatorsList,
    ) {
        val kind = kind()
        val control = phone.emulators ?: return@tool noEmulators()
        val list = control.versions(kind)
        val versions = list.versions.map {
            AndroidVersionDto(
                it.api, it.title, it.kinds.sorted().map(AvdKind::word), it.playStore, it.installed,
                it.downloadBytes.takeIf { _ -> !it.installed }, licenseNeeded = !it.licenseAccepted,
            )
        }
        val notices = listOfNotNull(
            "Couldn't load Google's list of downloads, so only installed versions are here. Ask the user to check the connection."
                .takeUnless { list.listLoaded },
            list.problem?.let { "Nothing can be downloaded: ${control.said(it)}" },
            "The user has to accept Google's license for the versions with licenseNeeded, by creating an emulator with one of them in Scrcpy Vwr once."
                .takeIf { versions.any { it.licenseNeeded } },
        )
        ok(AndroidVersionListDto(versions, list.listLoaded, notices), "${versions.size} Android versions")
    }
}

private fun AgentToolsImpl.createTool(reg: AgentToolsImpl.Registrar) = reg.tool(
    "create_emulator",
    "Creates an Android emulator, stopped. What you leave out is chosen as Scrcpy Vwr's own New emulator dialog does: the " +
        "first device, the newest Android version, the Play Store where there is one. When that version isn't installed it is " +
        "downloaded first: this answers at once with the size, and list_emulators says how far it is, by name until it has an " +
        "id. The download carries on if you disconnect, and the user can cancel it. Then call start_emulator. You can't accept " +
        "Google's licenses, nor install or update the Android Emulator: when that is needed this is refused and says what the " +
        "user has to do. May wait for the user to allow it, for each emulator.",
    schema(
        "kind" to kindProp("What to emulate."),
        "device" to str("The device, by name. $devicesByKind."),
        "api" to str("The API level from list_android_versions, e.g. \"36.1\", or \"36\" for the newest Android 16."),
        "play_store" to bool("With the Play Store or not (phones and tablets only)."),
        "name" to str("Its name, at most $QUESTION_NAME_CHARS characters: a longer one is cut."),
        "storage_gb" to int("Storage in GB: 6, 16 or 32."),
        "memory_gb" to int("Memory in GB: 2, 4 or 8 (at least 4 from API 37)."),
        required = listOf("kind"),
    ),
    readOnly = false, switch = AgentSwitch.EmulatorsCreate,
) {
    val request = CreateRequest(
        kind = kind() ?: throw BadArgs("Pass kind: ${kindWords()}."),
        device = string("device"),
        // It comes back in the reason when there is no such version.
        api = string("api")?.let(::questionName),
        playStore = bool("play_store"),
        // Cut here, so that the user is asked about the very name it gets.
        name = string("name")?.let(::questionName),
        storageGb = int("storage_gb"),
        memoryGb = int("memory_gb"),
    )
    val control = phone.emulators ?: return@tool noEmulators()
    val plan = when (val p = control.plan(request)) {
        is CreatePlan.Ready -> p
        is CreatePlan.Refused -> return@tool problem(control.said(p.reason))
    }
    val name = plan.new.name
    changeApp(AgentSwitch.EmulatorsCreate, createQuestion(tool, name, plan.downloadBytes, plan.downloadName))?.let { return@tool it }
    (control.create(plan) as? Outcome.Refused)?.let { return@tool problem(control.said(it.reason)) }
    val new = control.emulators().emulators.firstOrNull { it.name == name }
    // Another emulator can have brought the version while the user was asked.
    val downloads = plan.downloadName != null && new?.id == null
    val message = if (downloads) {
        "${questionName(name)} is being created. ${plan.downloadName} is downloaded first (${formatSize(plan.downloadBytes)}). " +
            "Follow it with list_emulators, then call start_emulator."
    } else {
        "${questionName(name)} was created. Call start_emulator to start it."
    }
    ok(
        EmulatorChangeDto(message, new?.let { control.dto(it) }, plan.downloadBytes.takeIf { downloads }),
        "${questionName(name)} · " + if (downloads) "downloads ${formatSize(plan.downloadBytes)}" else "created",
    )
}

private fun AgentToolsImpl.runTools(reg: AgentToolsImpl.Registrar) {
    reg.tool(
        "start_emulator",
        "Starts an emulator, with neither its own window nor a mirror window, and returns once it is starting. Call " +
            "list_emulators until its state is running, then use its serial with the phone tools and start_session. One that " +
            "is running already is answered with its serial. You can't install or update the Android Emulator: when it is " +
            "missing this is refused and says what the user has to do. May wait for the user to allow it; their yes also " +
            "covers stop_emulator, until you disconnect.",
        schema(EMULATOR to emulatorProp, required = listOf(EMULATOR)),
        readOnly = false, switch = AgentSwitch.EmulatorsRun,
    ) {
        val control = phone.emulators ?: return@tool noEmulators()
        val target = when (val f = find(control)) {
            is Found.One -> f
            is Found.None -> return@tool f.reply
        }
        val asked = target.emulator
        if (asked.isUp) return@tool started(control, asked, already = true)
        control.startRefusal(asked)?.let { return@tool problem(control.said(it, asked)) }
        changeApp(AgentSwitch.EmulatorsRun, runQuestion(tool, target.shown, start = true), remember = true)?.let { return@tool it }
        val outcome = control.start(target.id, quiet = true, asked)
        val now = control.now(asked)
        val state = now?.state
        when {
            // Also when the user started it while they were asked.
            now != null && now.isUp -> started(control, now, already = outcome is Outcome.Refused)
            outcome is Outcome.Refused -> problem(control.said(outcome.reason, asked))
            state is AvdState.Failed -> problem("${questionName(asked.name)} didn't start: ${control.said(state.reason, asked)}")
            else -> problem("${questionName(asked.name)} was stopped while it started.")
        }
    }

    reg.tool(
        "stop_emulator",
        "Stops a running or starting emulator, also one that the user or another program started, and returns once it is " +
            "stopping: list_emulators says when it is stopped. May wait for the user to allow it; their yes also covers " +
            "start_emulator, until you disconnect.",
        schema(EMULATOR to emulatorProp, required = listOf(EMULATOR)),
        readOnly = false, switch = AgentSwitch.EmulatorsRun,
    ) {
        val control = phone.emulators ?: return@tool noEmulators()
        val target = when (val f = find(control)) {
            is Found.One -> f
            is Found.None -> return@tool f.reply
        }
        val asked = target.emulator
        val name = questionName(asked.name)
        if (asked.state is AvdState.Stopping) return@tool ok(EmulatorChangeDto("$name is stopping already.", control.dto(asked)), "$name · stopping")
        if (!asked.isUp) return@tool problem("$name isn't running.")
        changeApp(AgentSwitch.EmulatorsRun, runQuestion(tool, target.shown, start = false), remember = true)?.let { return@tool it }
        (control.stop(target.id, asked) as? Outcome.Refused)?.let { return@tool problem(control.said(it.reason, asked)) }
        val now = control.now(asked)
        val done = now?.state == AvdState.Stopped
        val message = if (done) "$name was stopped." else "$name is stopping. list_emulators says when it is stopped."
        ok(EmulatorChangeDto(message, now?.let { control.dto(it) }), "$name · " + if (done) "stopped" else "stopping")
    }
}

private fun AgentToolsImpl.deleteTool(reg: AgentToolsImpl.Registrar) = reg.tool(
    "delete_emulator",
    "Deletes an emulator with its apps, accounts and files. It can't be undone. It has to be stopped first (stop_emulator). " +
        "Its Android version stays on this computer: only the user can delete that, in Scrcpy Vwr. The user is asked every " +
        "time, also under Allow, and only Scrcpy Vwr's main window can allow it.",
    schema(EMULATOR to emulatorProp, required = listOf(EMULATOR)),
    readOnly = false, switch = AgentSwitch.EmulatorsDelete,
) {
    val control = phone.emulators ?: return@tool noEmulators()
    val target = when (val f = find(control)) {
        is Found.One -> f
        is Found.None -> return@tool f.reply
    }
    val asked = target.emulator
    val name = questionName(asked.name)
    control.deleteRefusal(asked)?.let { return@tool problem(control.said(it, asked)) }
    changeApp(AgentSwitch.EmulatorsDelete, deleteQuestion(tool, target.shown), always = true)?.let { return@tool it }
    (control.delete(target.id, asked) as? Outcome.Refused)?.let { return@tool problem(control.said(it.reason, asked)) }
    ok(EmulatorChangeDto("$name was deleted. Its Android version stays on this computer."), "$name · deleted")
}

/** What [EMULATOR] names. */
private sealed interface Found {
    /** [shown]: its name for a question, with its id when another emulator has the same name. */
    class One(val id: String, val emulator: EmulatorInfo, val shown: String) : Found

    class None(val reply: Reply) : Found
}

/** The emulator whose id is `emulator`, else whose name is (exactly, then ignoring case). A name two share is refused. */
private suspend fun AgentToolsImpl.Call.find(control: EmulatorControl): Found {
    val asked = string(EMULATOR) ?: throw BadArgs("Pass emulator: an id or name from list_emulators.")
    val list = control.emulators()
    val all = list.emulators
    // As it is, or as an answer showed it.
    fun named(ignoreCase: Boolean) = all.filter { it.name.equals(asked, ignoreCase) || questionName(it.name).equals(asked, ignoreCase) }
    val found = all.filter { it.id == asked }.ifEmpty { named(ignoreCase = false) }.ifEmpty { named(ignoreCase = true) }
    val said = questionName(asked)
    if (found.size > 1) {
        throw BadArgs("${found.size} emulators are named like \"$said\": pass one id (${found.mapNotNull { it.id }.joinToString()}).")
    }
    val one = found.singleOrNull() ?: run {
        list.problem?.let { return Found.None(problem(control.said(it))) }
        val names = all.take(NAMED).joinToString { "\"${questionName(it.name)}\"" }.ifEmpty { "none yet" }
        val more = if (all.size > NAMED) " and ${all.size - NAMED} more (see list_emulators)" else ""
        throw BadArgs("No emulator \"$said\". Emulators: $names$more.")
    }
    val name = questionName(one.name)
    val id = one.id ?: return Found.None(
        problem("$name isn't created yet: list_emulators says how far it is. Only the user can cancel it, in Scrcpy Vwr."),
    )
    val isShared = all.any { it !== one && questionName(it.name).equals(name, ignoreCase = true) }
    val shown = if (isShared) "$name ($id)".takeIf { it.length <= QUESTION_NAME_CHARS } ?: id else name
    return Found.One(id, one, shown)
}

/** [asked] as it is by now, or null when it is gone or another one has its id. */
private suspend fun EmulatorControl.now(asked: EmulatorInfo): EmulatorInfo? = emulators().emulators.firstOrNull(asked::isSame)

private val EmulatorInfo.isUp: Boolean get() = state is AvdState.Booting || state is AvdState.Running

private suspend fun AgentToolsImpl.started(control: EmulatorControl, emulator: EmulatorInfo, already: Boolean): Reply {
    val name = questionName(emulator.name)
    val isRunning = emulator.state is AvdState.Running
    val message = if (isRunning) {
        "$name is running" + (if (already) " already" else "") + ". Use its serial with the phone tools and start_session."
    } else {
        "$name is starting" + (if (already) " already" else "") + ". Call list_emulators until it is running, then use its serial."
    }
    return ok(EmulatorChangeDto(message, control.dto(emulator)), "$name · " + if (isRunning) "running" else "starting")
}

private suspend fun EmulatorControl.dto(e: EmulatorInfo): EmulatorDto {
    val (state, reason) = stateWords(e)
    return EmulatorDto(
        id = e.id, name = questionName(e.name), kind = e.kind.word, androidVersion = e.version, api = e.api, state = state,
        serial = e.serial, percent = (e.install as? PendingState.Downloading)?.let(::percent), reason = reason?.let { said(it, e) },
    )
}

/** Its state in one word, and what there is to say about it. What it waits for comes first: it is stopped until then. */
private fun stateWords(e: EmulatorInfo): Pair<String, String?> = when (val install = e.install) {
    PendingState.Waiting -> "waiting" to null
    is PendingState.Downloading -> "downloading" to null
    is PendingState.Unpacking -> "unpacking" to null
    PendingState.WaitingForStop -> "waiting" to "Stop all emulators to update Android Emulator."
    PendingState.Creating -> "creating" to null
    is PendingState.Failed -> "failed" to install.reason
    null -> when (val state = e.state) {
        AvdState.Stopped -> "stopped" to when {
            e.deleting -> "It is being deleted."
            e.wiping -> "Its data is being wiped."
            else -> null
        }
        is AvdState.Booting -> "starting" to null
        is AvdState.Running -> "running" to null
        is AvdState.Stopping -> "stopping" to null
        is AvdState.Failed -> "failed" to state.reason
    }
}

/** Rounded down, so that 100 is only said once all of it is there. */
private fun percent(d: PendingState.Downloading): Int = if (d.total <= 0) 0 else (d.bytes * 100 / d.total).toInt().coerceIn(0, 100)

/** [reason] on one line, without where things are on this computer. [of]: the emulator whose name can be in it. */
private suspend fun EmulatorControl.said(reason: String, of: EmulatorInfo? = null): String {
    val named = if (of == null) reason else reason.replace(of.name, questionName(of.name))
    val line = oneLine(withoutFolders(named))
    return if (line.length <= REASON_CHARS) line else line.take(REASON_CHARS - 1).trimEnd() + "…"
}

private fun problem(reason: String): Reply = Reply.Error(reason, reason.substringBefore('.').take(AgentToolsImpl.SUMMARY_CHARS))

private fun noEmulators(): Reply = Reply.Error("Emulators aren't available here.", "unavailable")

private fun kindProp(description: String) = str("$description One of ${kindWords()}.", AvdKind.entries.map { it.word })

private fun kindWords(): String = AvdKind.entries.map { it.word }.let { it.dropLast(1).joinToString() + " or ${it.last()}" }

private fun AgentToolsImpl.Call.kind(): AvdKind? = string("kind")?.let { asked ->
    AvdKind.entries.firstOrNull { it.word.equals(asked, ignoreCase = true) }
        ?: throw BadArgs("There is no kind \"${questionName(asked)}\": use ${kindWords()}.")
}
