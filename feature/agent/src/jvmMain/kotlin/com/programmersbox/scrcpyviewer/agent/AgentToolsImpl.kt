package com.programmersbox.scrcpyviewer.agent

import androidx.compose.ui.unit.IntSize
import com.programmersbox.scrcpyviewer.agent.tools.conditionTools
import com.programmersbox.scrcpyviewer.agent.tools.AgentRecordings
import com.programmersbox.scrcpyviewer.agent.tools.AgentSessions
import com.programmersbox.scrcpyviewer.agent.tools.PhoneDeps
import com.programmersbox.scrcpyviewer.agent.tools.actionRunTools
import com.programmersbox.scrcpyviewer.agent.tools.macroTools
import com.programmersbox.scrcpyviewer.agent.tools.reproTools
import com.programmersbox.scrcpyviewer.agent.tools.actionTools
import com.programmersbox.scrcpyviewer.agent.tools.appControlTools
import com.programmersbox.scrcpyviewer.agent.tools.inspectTools
import com.programmersbox.scrcpyviewer.agent.tools.sendTools
import com.programmersbox.scrcpyviewer.agent.tools.appTools
import com.programmersbox.scrcpyviewer.agent.tools.bugReportTools
import com.programmersbox.scrcpyviewer.agent.tools.databaseTools
import com.programmersbox.scrcpyviewer.agent.tools.deviceSettingTools
import com.programmersbox.scrcpyviewer.agent.tools.deviceTools
import com.programmersbox.scrcpyviewer.agent.tools.emulatorTools
import com.programmersbox.scrcpyviewer.agent.tools.fileTools
import com.programmersbox.scrcpyviewer.agent.tools.inputTools
import com.programmersbox.scrcpyviewer.agent.tools.logTools
import com.programmersbox.scrcpyviewer.agent.tools.parseWmSize
import com.programmersbox.scrcpyviewer.agent.tools.pushTools
import com.programmersbox.scrcpyviewer.agent.tools.recordingTools
import com.programmersbox.scrcpyviewer.agent.tools.resolvePhoneSerial
import com.programmersbox.scrcpyviewer.agent.tools.screenTools
import com.programmersbox.scrcpyviewer.agent.tools.screenshotTools
import com.programmersbox.scrcpyviewer.agent.tools.sessionTools
import com.programmersbox.scrcpyviewer.agent.tools.sweepAgentDbCache
import com.programmersbox.scrcpyviewer.agent.tools.sweepAgentPushCache
import com.programmersbox.scrcpyviewer.capture.Kind
import com.programmersbox.scrcpyviewer.capture.SessionState
import com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode
import com.programmersbox.scrcpyviewer.ui.mirror.network.AgentCaptureState
import com.programmersbox.scrcpyviewer.ui.mirror.network.CaptureRegistry
import com.programmersbox.scrcpyviewer.ui.mirror.network.NetworkController
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ImageContent
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.ToolAnnotations
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.serializer
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardOpenOption
import java.time.Instant
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/** What a control tool reports: what happened in words, and the capture's status after it. */
@Serializable
data class ControlDto(val message: String, val status: CaptureStatusDto? = null)

/** `wait_for_request`: the first matching request, or [timedOut] with a [message]. */
@Serializable
data class WaitDto(val request: RequestRowDto? = null, val timedOut: Boolean, val message: String? = null)

/** `clear_capture`: how many requests were deleted, and whether some stayed for the user or another tool. */
@Serializable
data class ClearDto(val removed: Int, val keptForOthers: Boolean, val message: String)

/** `save_har`: where the file went and how many requests it holds. */
@Serializable
data class SavedDto(val path: String, val entries: Int)

/** A wrong argument: answered as an error naming it. */
internal class BadArgs(message: String) : Exception(message)

/** The phone the gate approved, or [stop] with the refusal (`change(…).serialOr { return@tool it }`). */
internal inline fun AgentToolsImpl.Gated.serialOr(stop: (AgentToolsImpl.Reply) -> Nothing): String = when (this) {
    is AgentToolsImpl.Gated.Go -> serial
    is AgentToolsImpl.Gated.Stop -> stop(reply)
}

/** What the agent receives for [this] reply. */
internal fun AgentToolsImpl.Reply.toCallToolResult(): CallToolResult = when (this) {
    is AgentToolsImpl.Reply.Ok -> CallToolResult(content = listOf(TextContent(text = text)))
    is AgentToolsImpl.Reply.Error -> CallToolResult(content = listOf(TextContent(text = message)), isError = true)
    is AgentToolsImpl.Reply.Refused -> CallToolResult(content = listOf(TextContent(text = message)), isError = true)
    is AgentToolsImpl.Reply.Image -> CallToolResult(
        content = listOfNotNull(
            ImageContent(Base64.getEncoder().encodeToString(bytes), mime),
            caption?.let { TextContent(text = it) },
        ),
    )
}

/**
 * The MCP tools agents call (names are the contract): reading captures ([AgentCaptures]) at any time while the
 * server is on, and controlling them (start, stop, apps, mode) through [gate]; clearing and saving per "Clear and save
 * captures". A tool is the session's MCP client name ([AgentSessionContext.toolName]); sessions of one tool share its
 * watch list per device. Every call lands in the activity list with a short summary (never a header value or body).
 */
class AgentToolsImpl(
    private val captures: AgentCaptures,
    private val gate: PermissionGate,
    internal val registry: CaptureRegistry,
    internal val settings: () -> AgentSettings,
    private val appVersion: String,
    private val downloads: () -> Path = { Paths.get(System.getProperty("user.home"), "Downloads") },
    private val now: () -> LocalDateTime = LocalDateTime::now,
    /** How long a start waits to say how it went (watching, failed, or waiting for the user). */
    private val settleMs: Long = SETTLE_MS,
    /** What the phone tools (logcat, bug reports, screen, apps, device) read. */
    internal val phone: PhoneDeps = PhoneDeps.None,
    /** Where the user oversees each phone (mirror windows, background sessions): what a call did shows there. */
    private val windows: DeviceWindows = registry,
    /** The screen recordings agents started; null: one set for this server, shown in [windows]. */
    recordings: AgentRecordings? = null,
    /** The phones' scrcpy sessions `start_session` opens and `stop_session` ends. */
    internal val sessions: AgentSessions = AgentSessions.None,
) : AgentTools {
    internal val recordings: AgentRecordings = recordings ?: AgentRecordings(
        phone.mirror, System::currentTimeMillis, CoroutineScope(SupervisorJob() + Dispatchers.IO), windows = windows,
    )

    /** The tool that started each phone's background session: only it may end it with `stop_session`. */
    internal val sessionOwners = ConcurrentHashMap<String, String>()

    /** Each phone's screen size from `wm size`, read once while its mirror window stays open. */
    private val deviceSizes = ConcurrentHashMap<String, IntSize>()

    init {
        // A session ends (its window closed, or its background session ended): what was read of it goes too.
        windows.onClosed {
            deviceSizes.remove(it)
            sessionOwners.remove(it)
        }
    }

    /**
     * [serial]'s screen size in device pixels, as `wm size` prints it (an override beats the physical size), the
     * natural orientation. Read once and kept until the phone's mirror window closes.
     */
    internal suspend fun deviceSize(serial: String): IntSize = deviceSizes[serial] ?: withContext(Dispatchers.IO) {
        parseWmSize(phone.adb.shell(serial, "wm size")) ?: throw IllegalStateException("Couldn't read the screen size of $serial.")
    }.also { deviceSizes[serial] = it }

    /** `db_query`'s private copies go with the server, as the Data tab's go with its window. */
    override fun serverStopped() {
        sweepAgentDbCache(phone.dbCacheDir())
        sweepAgentPushCache(phone.pushCacheDir())
    }

    override fun register(server: Server, session: AgentSessionContext) {
        val reg = Registrar(server, session)
        reg.readTools()
        logTools(reg)
        bugReportTools(reg)
        screenTools(reg)
        screenshotTools(reg)
        recordingTools(reg)
        inputTools(reg)
        sessionTools(reg)
        appTools(reg)
        appControlTools(reg)
        sendTools(reg)
        inspectTools(reg)
        databaseTools(reg)
        fileTools(reg)
        pushTools(reg)
        deviceSettingTools(reg)
        deviceTools(reg)
        actionTools(reg)
        actionRunTools(reg)
        macroTools(reg)
        reproTools(reg)
        emulatorTools(reg)
        reg.controlTools()
        conditionTools(reg)
        reg.clearAndSaveTools()
    }

    /** One tool call's outcome: the text the agent gets and the activity list's line. */
    internal sealed interface Reply {
        val summary: String

        class Ok(val text: String, override val summary: String) : Reply

        class Error(val message: String, override val summary: String) : Reply

        /** A picture: [bytes] of [mime], then [caption] as text when given (what was cut or scaled). */
        class Image(val bytes: ByteArray, val mime: String, override val summary: String, val caption: String? = null) : Reply

        class Refused(val message: String) : Reply {
            override val summary: String get() = "Refused: ${message.substringBefore('.').take(SUMMARY_CHARS)}"
        }
    }

    /** What the gate decided for a change: go ahead on [Go.serial] (the phone it approved), or answer [Stop.reply]. */
    internal sealed interface Gated {
        class Go(val serial: String) : Gated

        class Stop(val reply: Reply) : Gated
    }

    /** A call's arguments and the calling tool. */
    internal inner class Call(val tool: String, private val args: JsonObject, internal val session: AgentSessionContext) {
        /** The device this call named ([serial]), for the mirror window's agent banner. */
        var device: String? = null
            private set

        /** The agent chip's words for this call when they depend on it (`tapped “Save”`); else [ACTION_WORDS]. */
        var actionWords: String? = null

        fun string(name: String): String? = (args[name] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull
            ?.trim()?.ifEmpty { null }

        /** [name] exactly as sent (no trimming, empty kept): for content whose whitespace matters. */
        fun rawString(name: String): String? = (args[name] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull

        fun long(name: String): Long? {
            val p = args[name] as? JsonPrimitive ?: return null
            if (p is JsonNull) return null
            return p.longOrNull ?: p.contentOrNull?.trim()?.toLongOrNull() ?: throw BadArgs("$name must be a whole number.")
        }

        fun int(name: String): Int? = long(name)?.let {
            if (it < Int.MIN_VALUE || it > Int.MAX_VALUE) throw BadArgs("$name is out of range.") else it.toInt()
        }

        fun bool(name: String): Boolean? {
            val p = args[name] as? JsonPrimitive ?: return null
            if (p is JsonNull) return null
            return p.booleanOrNull ?: throw BadArgs("$name must be true or false.")
        }

        fun strings(name: String): List<String>? = when (val v = args[name]) {
            null, JsonNull -> null
            is JsonArray -> v.map { (it as? JsonPrimitive)?.contentOrNull?.trim() ?: throw BadArgs("$name must list strings.") }
                .filter { it.isNotEmpty() }
            is JsonPrimitive -> v.contentOrNull?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }
            else -> throw BadArgs("$name must list strings.")
        }

        /** [name] as a list of objects (each field read as text), or null when left out. */
        fun objects(name: String): List<Map<String, String?>>? = when (val v = args[name]) {
            null, JsonNull -> null
            is JsonArray -> v.map { e ->
                (e as? JsonObject)?.mapValues { (_, f) -> (f as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull }
                    ?: throw BadArgs("$name must list objects.")
            }
            else -> throw BadArgs("$name must list objects.")
        }

        /** The device: [SERIAL], or the only one with a mirror window open when it is left out. */
        fun serial(): String {
            val s = string(SERIAL) ?: return registry.controllers.value.keys.singleOrNull()?.also { device = it }
                ?: throw BadArgs("Pass serial: call list_devices for the serials (the one to use has mirrorWindowOpen true).")
            if (s.length > MAX_SERIAL_CHARS || s.any { Character.isISOControl(it) || Character.isWhitespace(it) }) {
                throw BadArgs("That serial isn't valid. Call list_devices for the serials.")
            }
            return s.also { device = it }
        }

        /**
         * The phone for a phone tool: [serial]'s checks on a given serial, else the only mirrored or attached one;
         * refuses unauthorized and offline phones.
         */
        fun phoneSerial(): String {
            val given = string(SERIAL)
            if (given != null) serial()
            return resolvePhoneSerial(given, registry.controllers.value.keys, phone.devices()).also { device = it }
        }

        /**
         * The checks before a change on the phone, in spec 6.3's order: [switch] on, then the phone ([serial] when
         * the tool resolved it already, else [phoneSerial]), then the gate, which needs its mirror window open (even
         * under Allow) and under Ask me asks "Let <tool> <[AgentSwitch.promptPhrase]> <device>?" for [action].
         * [Gated.Go] carries the phone the gate approved: act on that one, never resolve the phone again.
         */
        suspend fun change(switch: AgentSwitch, action: String, serial: String? = null): Gated {
            val phrase = changePhrase(switch)
            if (!settings().isOn(switch)) return Gated.Stop(Reply.Refused(switchOff(switch)))
            val phone = serial ?: phoneSerial()
            return when (val g = gate.allowChange(tool, phone, action, null, switch = switch, phrase = phrase)) {
                // The user may have turned the switch off while the prompt waited, then pressed Allow.
                Gate.Allowed -> if (settings().isOn(switch)) Gated.Go(phone) else Gated.Stop(Reply.Refused(switchOff(switch)))
                is Gate.Refused -> Gated.Stop(Reply.Refused(sessionRefusal(switch, phone, g.message)))
            }
        }

        /**
         * [change] for a change the user wants asked about every time (a quick action marked confirm, or one an
         * agent wrote): [switch] on, then the phone, then one prompt for this [action] alone, even under Allow or a
         * grant. The ask checks the window and the Don't allow minute itself.
         */
        suspend fun confirmEveryTime(switch: AgentSwitch, action: String, serial: String? = null): Gated {
            val phrase = changePhrase(switch)
            if (!settings().isOn(switch)) return Gated.Stop(Reply.Refused(switchOff(switch)))
            val phone = serial ?: phoneSerial()
            return when (val g = gate.askEveryTime(tool, phone, action, phrase)) {
                // The user may have turned the switch off while the prompt waited, then pressed Allow.
                Gate.Allowed -> if (settings().isOn(switch)) Gated.Go(phone) else Gated.Stop(Reply.Refused(switchOff(switch)))
                is Gate.Refused -> Gated.Stop(Reply.Refused(sessionRefusal(switch, phone, g.message)))
            }
        }

        /**
         * [change] for one with no phone (an emulator): null to go ahead, else the refusal. Asks [question] in the main
         * window, as [PermissionGate.allowAppChange] does with [remember] and [always].
         */
        suspend fun changeApp(switch: AgentSwitch, question: AppQuestion, remember: Boolean = false, always: Boolean = false): Reply? {
            val g = gate.allowAppChange(tool, switch, question, remember, always)
            if (g is Gate.Refused) return Reply.Refused(g.message)
            // The user may have turned the switch or all access off just after they pressed Allow.
            val now = settings()
            return when {
                !now.enabled -> Reply.Refused(PermissionGate.RELEASED)
                !now.isOn(switch) -> Reply.Refused(switchOff(switch))
                else -> null
            }
        }

        /**
         * The gate's refusal [message], with "no mirror window" said as "no session" for a phone change: those work in
         * a window or a background session, and the agent asks the user which. Capture needs a window and keeps its own.
         */
        private fun sessionRefusal(switch: AgentSwitch, phone: String, message: String): String =
            if (switch.group != AgentGroup.Capture && message == PermissionGate.noWindow(phone)) PermissionGate.noSession(phone) else message

        /** The refusal [change] would give for [switch] on [serial] in this tool's Don't allow minute, else null; never asks. */
        fun denied(switch: AgentSwitch, serial: String): Reply? =
            gate.deniedChange(tool, serial, switch, changePhrase(switch))?.let { Reply.Refused(it.message) }

        /** This tool's Don't allow minute on [serial] outlives the session about to end ([PermissionGate.keepDenial]). */
        fun keepDenial(serial: String) = gate.keepDenial(tool, serial)

        private fun changePhrase(switch: AgentSwitch): String {
            require(switch.kind == SwitchKind.Changes) { "${switch.id} isn't a Changes switch" }
            return requireNotNull(switch.promptPhrase) { "${switch.id} has no prompt phrase" }
        }

        /**
         * Why a change already under way on [serial] must stop, or null to go on: its session ended (its mirror window
         * closed, or its background session ended), or (with [switch] at Ask) the user took back this tool's grant.
         * Checked between the pieces of a long input.
         */
        fun interrupted(serial: String, switch: AgentSwitch = AgentSwitch.Input): String? = when {
            !phone.mirror.isOpen(serial) || windows.window(serial) == null -> PermissionGate.closed(serial)
            settings().level(switch) == ChangeLevel.Ask && !gate.granted(serial, tool) -> PermissionGate.takenBackChange(serial)
            else -> null
        }

        /** [name] as an object of names to text (numbers and booleans as written); null when left out. */
        fun stringMap(name: String): Map<String, String>? = when (val v = args[name]) {
            null, JsonNull -> null
            is JsonObject -> v.mapValues { (key, value) ->
                (value as? JsonPrimitive)?.takeUnless { it is JsonNull }?.contentOrNull
                    ?: throw BadArgs("$name.$key must be text, a number or true/false.")
            }
            else -> throw BadArgs("$name must be an object of names to values.")
        }

        /** Package names to watch: Android package syntax only, at most [MAX_APPS] a call. */
        fun packages(name: String): List<String>? {
            val list = strings(name) ?: return null
            if (list.size > MAX_APPS) throw BadArgs("At most $MAX_APPS apps a call.")
            list.firstOrNull { !PACKAGE.matches(it) }?.let { bad ->
                throw BadArgs("\"${bad.take(60)}\" isn't an Android package name (like com.example.shop). See apps_seen.")
            }
            return list.distinct()
        }

        fun filter(): RequestFilter = RequestFilter(
            apps = strings("apps").orEmpty().toSet(),
            kinds = strings("kinds").orEmpty().map { k ->
                Kind.entries.firstOrNull { it.name.equals(k, ignoreCase = true) }
                    ?: throw BadArgs("Unknown kind \"$k\": use ${Kind.entries.joinToString { it.name.lowercase() }}.")
            }.toSet(),
            text = string("text"),
            method = string("method"),
            statusMin = int("status_min"),
            statusMax = int("status_max"),
            errorsOnly = bool("errors_only") ?: false,
            sinceId = long("since_id"),
            sinceMs = string("since")?.let(::parseSince),
        )

        fun mode(): CaptureMode? = when (string("mode")?.lowercase()) {
            null -> null
            "all" -> CaptureMode.All
            "picked" -> CaptureMode.Picked
            else -> throw BadArgs("mode must be \"picked\" or \"all\".")
        }
    }

    internal inner class Registrar(private val server: Server, internal val session: AgentSessionContext) {
        /**
         * Adds a tool. The description ends with the switch's name: [describesSwitch], which is [switch] unless the
         * tool checks its switches itself (then [switch] is null).
         */
        fun tool(
            name: String, description: String, schema: ToolSchema, readOnly: Boolean, switch: AgentSwitch?,
            describesSwitch: AgentSwitch? = switch,
            block: suspend Call.() -> Reply,
        ) {
            val described = describesSwitch?.let { "$description ${switchLine(it)}" } ?: description
            server.addTool(name, described, schema, null, null, ToolAnnotations(readOnlyHint = readOnly)) { request ->
                val call = Call(session.toolName, request.arguments ?: JsonObject(emptyMap()), session)
                val reply = try {
                    if (switch != null && !settings().isOn(switch)) Reply.Refused(switchOff(switch)) else call.block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: BadArgs) {
                    Reply.Error(e.message.orEmpty(), "Bad arguments")
                } catch (e: Exception) {
                    log.log(System.Logger.Level.WARNING, "Agent tool $name failed", e)
                    Reply.Error("Something went wrong in Scrcpy Vwr: ${e.message ?: e::class.simpleName}", "Failed")
                }
                session.record(name, reply.summary, refused = reply is Reply.Refused)
                // The mirror window's banner (or the background session's activity): this tool read or controlled the
                // device just now.
                if (reply is Reply.Ok || reply is Reply.Image) call.device?.let { windows.window(it)?.noteAgentCall(call.tool, call.actionWords ?: ACTION_WORDS[name] ?: name) }
                reply.toCallToolResult()
            }
        }

        fun readTools() {
            tool(
                "list_devices",
                "Lists the connected Android phones: serial, name, model, Android version, whether a mirror window is " +
                    "open (capture needs one), its session (window, background, or left out with none), capture " +
                    "state, mode, watched apps and companion status.",
                schema(), readOnly = true, switch = null,
            ) {
                val list = captures.listDevices()
                ok(list, "${list.size} devices")
            }
            tool(
                "capture_status",
                "A phone's capture: state, mode, watched apps (and yours), requests stored per kind, and notices of " +
                    "anything the user must do.",
                schema(SERIAL to serialProp), readOnly = true, switch = AgentSwitch.CaptureRead,
            ) {
                val serial = serial()
                result(captures.captureStatus(tool, serial)) { "$serial · ${it.state}" }
            }
            tool(
                "apps_seen",
                "The apps with captured requests on a phone, most requests first: package, label, count, system app.",
                schema(SERIAL to serialProp), readOnly = true, switch = AgentSwitch.CaptureRead,
            ) {
                val serial = serial()
                result(captures.appsSeen(serial)) { "$serial · ${it.size} apps" }
            }
            tool(
                "list_requests",
                "Captured requests on a phone, newest first, paged: pass next_cursor back as cursor for older ones. " +
                    "Filters combine. Rows: id, time, app, kind, method, host, path/topic/name, status, duration, sizes.",
                schema(SERIAL to serialProp, *filterProps, "limit" to int("Rows per page, 1 to 200 (default 50).", 1, 200),
                    "cursor" to str("next_cursor from the previous page.")),
                readOnly = true, switch = AgentSwitch.CaptureRead,
            ) {
                val serial = serial()
                val page = captures.listRequests(tool, serial, filter(), limit = int("limit") ?: 50, cursor = string("cursor"))
                result(page) { "$serial · ${it.rows.size} rows" }
            }
            tool(
                "get_request",
                "One request in full: headers, bodies (text, pretty JSON, or base64 when binary; cut at the body " +
                    "limit), timing, websocket/MQTT messages (paged by message_offset), DNS answers, raw bytes as hex.",
                schema(
                    SERIAL to serialProp, "id" to int("The request's id from list_requests."),
                    "parts" to strList("Parts to return: headers, body, timing, messages (default all)."),
                    "message_offset" to int("First websocket/MQTT message to return (next_message_offset).", 0),
                    required = listOf("id"),
                ),
                readOnly = true, switch = AgentSwitch.CaptureRead,
            ) {
                val serial = serial()
                val id = long("id") ?: throw BadArgs("Pass id: a request id from list_requests.")
                val parts = strings("parts")?.map { p ->
                    Part.entries.firstOrNull { it.name.equals(p, ignoreCase = true) }
                        ?: throw BadArgs("Unknown part \"$p\": use headers, body, timing or messages.")
                }?.toSet()
                result(captures.getRequest(tool, serial, id, parts, int("message_offset") ?: 0)) { "$serial · #$id" }
            }
            tool(
                "wait_for_request",
                "Waits for the first request after this call that matches the filters (or, with since/since_id, one " +
                    "already captured), up to timeout_s (max 120). A timeout is a normal result, not an error.",
                schema(SERIAL to serialProp, *filterProps, "timeout_s" to int("Seconds to wait, 1 to 120 (default 30).", 1, 120)),
                readOnly = true, switch = AgentSwitch.CaptureRead,
            ) {
                val serial = serial()
                val timeout = (int("timeout_s") ?: 30).coerceIn(1, AgentCaptures.MAX_WAIT_S)
                when (val r = captures.waitForRequest(tool, serial, filter(), timeout)) {
                    is AgentError -> Reply.Error(r.message, "$serial · ${r.message.take(SUMMARY_CHARS)}")
                    is AgentResult.Ok -> {
                        val row = r.value
                        if (row == null) {
                            ok(WaitDto(timedOut = true, message = "No matching request in $timeout s."), "$serial · timed out")
                        } else {
                            ok(WaitDto(request = row, timedOut = false), "$serial · #${row.id}")
                        }
                    }
                }
            }
            tool(
                "export_curl",
                "A cURL (bash) command that repeats an HTTP request, as the Copy menu makes it; secrets masked per " +
                    "the user's setting.",
                schema(SERIAL to serialProp, "id" to int("The request's id."), required = listOf("id")),
                readOnly = true, switch = AgentSwitch.Export,
            ) {
                val serial = serial()
                val id = long("id") ?: throw BadArgs("Pass id: a request id from list_requests.")
                result(captures.exportCurl(tool, serial, id)) { "$serial · #$id" }
            }
            tool(
                "export_mosquitto_pub",
                "A mosquitto_pub command that repeats an MQTT PUBLISH (the last one, or packet_index from get_request). " +
                    "The password is never included.",
                schema(
                    SERIAL to serialProp, "id" to int("The MQTT request's id."),
                    "packet_index" to int("The PUBLISH packet's index from get_request (default the last PUBLISH).", 0),
                    required = listOf("id"),
                ),
                readOnly = true, switch = AgentSwitch.Export,
            ) {
                val serial = serial()
                val id = long("id") ?: throw BadArgs("Pass id: a request id from list_requests.")
                result(captures.exportMosquittoPub(tool, serial, id, int("packet_index"))) { "$serial · #$id" }
            }
        }

        fun controlTools() {
            tool(
                "start_capture",
                "Starts watching apps on a phone (adds them to your own watch list; the user's views don't change). " +
                    "Needs an open mirror window and the installed companion. mode \"all\" watches every app if the " +
                    "user allows it. May wait for the user to allow it.",
                schema(
                    SERIAL to serialProp,
                    "apps" to strList("Package names to watch, e.g. [\"com.example.shop\"]."),
                    "mode" to str("\"picked\" (the apps given, default) or \"all\" (every app).", listOf("picked", "all")),
                ),
                readOnly = false, switch = AgentSwitch.CaptureControl,
            ) { start(this, string("mode")?.let { mode() }, packages("apps").orEmpty().toSet(), replace = false) }
            tool(
                "stop_capture",
                "Stops watching your apps on a phone and lets go of All apps. Capture keeps running if the user or " +
                    "another tool still watches something.",
                schema(SERIAL to serialProp), readOnly = false, switch = null,
            ) {
                // Releasing never asks and is never refused: the tool only lets go.
                val serial = serial()
                val c = registry.controller(serial) ?: return@tool missing(serial)
                c.removeAgent(tool)
                val st = c.agentState()
                val stops = st.watched.isEmpty() && st.holdingAll.isEmpty() && !st.userStarted
                val rest = if (stops) " Capture stops: nothing else watches." else " Capture keeps running for the user or other tools."
                // The reply's status shows the capture after the stop, not the moment before it.
                if (stops) settleStop(c)
                control("You no longer watch any app on $serial.$rest", tool, serial, "$serial · stopped", stopping = stops)
            }
            tool(
                "set_apps",
                "Replaces your watch list on a phone with these apps (an empty list watches none). Starts capture if " +
                    "needed. May wait for the user to allow it.",
                schema(SERIAL to serialProp, "apps" to strList("Package names to watch."), required = listOf("apps")),
                readOnly = false, switch = null, describesSwitch = AgentSwitch.CaptureControl,
            ) {
                val apps = packages("apps") ?: throw BadArgs("Pass apps: a list of package names (may be empty).")
                start(this, null, apps.toSet(), replace = true)
            }
            tool(
                "set_mode",
                "Switches a phone's capture between \"picked\" (watched apps only) and \"all\" (every app; needs the " +
                    "user's \"Watch every app\" setting). Picked lets go of your All apps.",
                schema(
                    SERIAL to serialProp,
                    "mode" to str("\"picked\" or \"all\".", listOf("picked", "all")),
                    required = listOf("mode"),
                ),
                readOnly = false, switch = null, describesSwitch = AgentSwitch.CaptureControl,
            ) {
                val mode = mode() ?: throw BadArgs("Pass mode: \"picked\" or \"all\".")
                if (mode == CaptureMode.All) return@tool start(this, CaptureMode.All, emptySet(), replace = false)
                // Releasing All apps never asks and is never refused.
                val serial = serial()
                val c = registry.controller(serial) ?: return@tool missing(serial)
                c.setAgentMode(tool, CaptureMode.Picked)
                control(pickedMessage(c.agentState(), tool), tool, serial, "$serial · picked")
            }
        }

        fun clearAndSaveTools() {
            tool(
                "clear_capture",
                "Deletes the captured requests of your own apps on a phone (in All apps without a list: those captured " +
                    "since you switched). Requests of apps the user or another tool also watches stay for them; you " +
                    "stop seeing them.",
                schema(SERIAL to serialProp), readOnly = false, switch = AgentSwitch.ClearSave,
            ) {
                val serial = serial()
                gate.blocked(tool, serial)?.let { return@tool Reply.Refused(it.message) }
                val c = registry.controller(serial) ?: return@tool missing(serial)
                val r = c.clearAgentRows(tool)
                if (r.kept) captures.setReadBaseline(tool, serial, r.lastId)
                val message = buildString {
                    append("Deleted ${r.removed} requests.")
                    if (r.kept) {
                        append(" Requests of apps the user or another tool also watches stay for them; you won't see ")
                        append("those or older requests any more.")
                    }
                }
                ok(ClearDto(r.removed, r.kept, message), "$serial · deleted ${r.removed}")
            }
            tool(
                "save_har",
                "Saves the captured requests (filtered like list_requests) as a HAR file in the user's Downloads " +
                    "folder and returns its path. Secrets are masked per the user's setting.",
                schema(SERIAL to serialProp, *filterProps), readOnly = false, switch = AgentSwitch.ClearSave,
            ) {
                val serial = serial()
                val filter = filter()
                gate.blocked(tool, serial)?.let { return@tool Reply.Refused(it.message) }
                when (val r = captures.harExport(tool, serial, filter, appVersion)) {
                    is AgentError -> Reply.Error(r.message, "$serial · ${r.message.take(SUMMARY_CHARS)}")
                    is AgentResult.Ok -> {
                        val label = filter.apps.singleOrNull()?.let { pkg ->
                            (captures.appsSeen(serial) as? AgentResult.Ok)?.value?.firstOrNull { it.pkg == pkg }?.label ?: pkg
                        }
                        val path = withContext(Dispatchers.IO) { writeHar(label, r.value.json) }
                        ok(SavedDto(path.toString(), r.value.count), "$serial · ${r.value.count} requests to ${path.fileName}")
                    }
                }
            }
        }
    }

    /**
     * start_capture, set_apps and set_mode(all): checks the window and companion, asks the gate, then sets [apps]
     * (added to the tool's list, or replacing it with [replace]) and [mode], and reports how the start went.
     */
    private suspend fun start(call: Call, mode: CaptureMode?, apps: Set<String>, replace: Boolean): Reply = with(call) {
        val serial = serial()
        val c = registry.controller(serial) ?: return missing(serial)
        if (apps.size > MAX_APPS) throw BadArgs("At most $MAX_APPS apps a call.")
        val before = c.agentState()
        val mine = before.agentApps[tool].orEmpty()
        if (replace && mode == null && apps.size < mine.size && mine.containsAll(apps)) {
            // Only dropping apps: a release, never asked or refused (even with Start, stop and pick apps off), never starting a capture.
            c.setAgentApps(tool, apps, start = false)
            val names = apps.sorted().joinToString(", ")
            val message = if (apps.isEmpty()) "You watch no apps on $serial now." else "Watching $names on $serial."
            return control(message, tool, serial, "$serial · " + names.ifEmpty { "no apps" }.take(SUMMARY_CHARS))
        }
        if (!settings().isOn(AgentSwitch.CaptureControl)) return Reply.Refused(switchOff(AgentSwitch.CaptureControl))
        if (mode == CaptureMode.All && !settings().isOn(AgentSwitch.AllApps)) return Reply.Refused(switchOff(AgentSwitch.AllApps))
        if (replace && mode == null && apps.isEmpty() && mine.isEmpty()) {
            // Nothing to let go of: no prompt for a no-op (a tool in its Don't allow minute is still refused).
            gate.blocked(tool, serial)?.let { return Reply.Refused(it.message) }
            return control("You watch no apps on $serial now.", tool, serial, "$serial · no apps")
        }
        // Read before the gate: a Take back or Stop while this call waits drops its change.
        val epoch = c.agentEpoch(tool)
        companionProblem(before, serial)?.let { return Reply.Error(it, "$serial · companion ${before.companion}") }
        val all = mode == CaptureMode.All
        if (all && !before.tunnelAvailable) return Reply.Error(NetworkController.NO_TUNNEL, "$serial · no full tunnel")
        if (!all && !replace && apps.isEmpty()) {
            throw BadArgs("Pass apps (package names, see apps_seen or the phone's apps), or mode \"all\".")
        }
        val newApps = if (replace) apps else mine + apps
        if (newApps.size > MAX_WATCHED) throw BadArgs("At most $MAX_WATCHED apps in your watch list.")
        // Every call asks the gate (a granted tool passes at once; Don't allow's minute is honoured): even an
        // unchanged list may start a capture the user stopped.
        val verb = when {
            newApps.isEmpty() -> "stop watching its apps"
            else -> "start watching"
        }
        if (all) {
            // One prompt for a tool without a grant: control and the whole phone together.
            val g = gate.allowAllAppsControl(tool, serial)
            if (g is Gate.Refused) return Reply.Refused(g.message)
        } else {
            gated(tool, serial, verb, namesForPrompt((newApps - mine).ifEmpty { newApps }))?.let { return it }
        }
        // The user may have turned a switch off while the prompt waited, then pressed Allow.
        if (!settings().isOn(AgentSwitch.CaptureControl)) return Reply.Refused(switchOff(AgentSwitch.CaptureControl))
        if (all && !settings().isOn(AgentSwitch.AllApps)) return Reply.Refused(switchOff(AgentSwitch.AllApps))
        // Also when unchanged but not empty: a stopped capture starts again.
        val applied = (!(newApps != mine || newApps.isNotEmpty()) || c.setAgentApps(tool, newApps, epoch = epoch)) &&
            (mode == null || c.setAgentMode(tool, mode, epoch = epoch))
        if (!applied) {
            // The epoch's high half counts the user's Stops: if it moved, Stop dropped the call, else Take back did.
            val stopped = c.userStops != (epoch ushr 32).toInt()
            return Reply.Refused(if (stopped) PermissionGate.stopped(serial) else PermissionGate.takenBack(serial))
        }
        val st = settle(c)
        companionProblem(st, serial)?.let {
            c.removeAgent(tool)
            return Reply.Error(it, "$serial · companion ${st.companion}")
        }
        val otherVpn = st.otherVpn
        val session = st.session
        val message = when {
            otherVpn != null -> AgentCaptures.waitingOnOtherVpn(otherVpn) + " Call capture_status to see when it's watching."
            session is SessionState.Failed -> "Capture didn't start: ${session.message}"
            st.starting || st.session is SessionState.Starting -> "Capture is starting. Call capture_status to see when it's watching."
            mode == CaptureMode.Picked && st.mode == CaptureMode.All -> pickedMessage(st, tool)
            all -> "Watching every app on $serial."
            newApps.isEmpty() -> "You watch no apps on $serial now."
            else -> "Watching ${newApps.sorted().joinToString(", ")} on $serial."
        }
        val summary = "$serial · " + when {
            all -> "all apps"
            else -> newApps.sorted().joinToString(", ").ifEmpty { "no apps" }.take(SUMMARY_CHARS)
        }
        return control(message, tool, serial, summary)
    }

    /** The gate's refusal for [tool] doing [verb] (on [app]) on [serial], or null when it may. */
    private suspend fun gated(tool: String, serial: String, verb: String, app: String? = null): Reply? =
        (gate.allowChange(tool, serial, verb, app) as? Gate.Refused)?.let { Reply.Refused(it.message) }

    /** Up to [PROMPT_NAMES] package names for the prompt, then "and N more"; null when none. */
    private fun namesForPrompt(apps: Set<String>): String? {
        if (apps.isEmpty()) return null
        val sorted = apps.sorted()
        val shown = sorted.take(PROMPT_NAMES).joinToString(", ")
        return if (sorted.size > PROMPT_NAMES) "$shown and ${sorted.size - PROMPT_NAMES} more" else shown
    }

    /** Waits up to [settleMs] for a start to finish its checks, then returns the state. */
    private suspend fun settle(c: NetworkController): AgentCaptureState {
        var st = c.agentState()
        withTimeoutOrNull(settleMs) {
            while (st.starting || st.session is SessionState.Starting) {
                delay(SETTLE_POLL_MS)
                st = c.agentState()
            }
        }
        return st
    }

    private fun pickedMessage(st: AgentCaptureState, tool: String): String {
        if (st.mode != CaptureMode.All) return "Watching picked apps only."
        val others = st.holdingAll - tool
        return if (others.isEmpty()) {
            "The user chose All apps; it stays on."
        } else {
            "${others.joinToString { AgentLabels.label(it) }} still watches every app; All apps stays on until it lets go."
        }
    }

    private fun companionProblem(st: AgentCaptureState, serial: String): String? = when (st.companion) {
        com.programmersbox.scrcpyviewer.capture.CompanionStatus.Missing ->
            "The companion app (Scrcpy Vwr Capture) isn't installed on $serial. Ask the user to press Install in the " +
                "mirror window's Network tab; never install it yourself."
        com.programmersbox.scrcpyviewer.capture.CompanionStatus.Outdated ->
            "The companion app on $serial is out of date. Ask the user to press Update in the mirror window's Network tab."
        com.programmersbox.scrcpyviewer.capture.CompanionStatus.Newer ->
            "The companion app on $serial is newer than Scrcpy Vwr. Ask the user to update Scrcpy Vwr."
        else -> null
    }

    /** [stopping]: the capture is stopping, so a status still running says "stopping" (the stop didn't settle yet). */
    private suspend fun control(message: String, tool: String, serial: String, summary: String, stopping: Boolean = false): Reply {
        val status = (captures.captureStatus(tool, serial) as? AgentResult.Ok)?.value
            ?.let { if (stopping && (it.state == "watching" || it.state == "starting")) it.copy(state = "stopping") else it }
        return ok(ControlDto(message, status), summary)
    }

    /** Waits up to [STOP_SETTLE_MS] (and at most [settleMs]) for a stopping capture to leave Watching and Starting. */
    private suspend fun settleStop(c: NetworkController) {
        withTimeoutOrNull(minOf(settleMs, STOP_SETTLE_MS)) {
            while (c.agentState().let { it.starting || it.session is SessionState.Watching || it.session is SessionState.Starting }) {
                delay(SETTLE_POLL_MS)
            }
        }
    }

    internal fun missing(serial: String): Reply {
        val e = captures.missing(serial)
        return Reply.Error(e.message, "$serial · ${e.message.substringBefore('.').take(SUMMARY_CHARS)}")
    }

    /** `<app or capture>-<yyyyMMdd-HHmmss>.har` in Downloads; a name already taken gets -2, -3, … */
    private fun writeHar(label: String?, json: String): Path {
        val dir = downloads()
        Files.createDirectories(dir)
        val app = label?.replace(Regex("""[^\p{L}\p{N} ._-]"""), "_")?.trim()?.ifEmpty { null } ?: "capture"
        val base = "$app-${now().format(STAMP)}"
        var path = dir.resolve("$base.har")
        var n = 2
        while (true) {
            try {
                Files.writeString(path, json, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
                return path
            } catch (_: FileAlreadyExistsException) {
                path = dir.resolve("$base-${n++}.har")
            }
        }
    }

    internal inline fun <reified T> ok(value: T, summary: String): Reply =
        Reply.Ok(json.encodeToString(serializer<T>(), value), summary)

    internal inline fun <reified T> result(r: AgentResult<T>, summary: (T) -> String): Reply = when (r) {
        is AgentError -> Reply.Error(r.message, r.message.substringBefore('.').take(SUMMARY_CHARS))
        is AgentResult.Ok -> ok(r.value, summary(r.value))
    }

    companion object {
        /** A few words for the agent chip's "last action", per tool name. */
        private val ACTION_WORDS: Map<String, String> = mapOf(
            "list_devices" to "listed devices",
            "capture_status" to "checked capture",
            "apps_seen" to "listed apps",
            "list_requests" to "read requests",
            "get_request" to "read a request",
            "wait_for_request" to "waited for a request",
            "export_curl" to "exported curl",
            "export_mosquitto_pub" to "exported mosquitto_pub",
            "start_capture" to "started watching",
            "stop_capture" to "stopped watching",
            "set_apps" to "changed apps",
            "set_mode" to "changed mode",
            "set_network_conditions" to "set network conditions",
            "clear_network_conditions" to "cleared network conditions",
            "clear_capture" to "cleared requests",
            "save_har" to "saved a HAR",
            "logcat_query" to "read logcat",
            "logcat_wait_for" to "waited for a log line",
            "bugreport_start" to "started a bug report",
            "bugreport_status" to "checked a bug report",
            "bugreport_summary" to "read a bug report",
            "ui_tree" to "read the screen layout",
            "screenshot" to "took a screenshot",
            "check_accessibility" to "checked accessibility",
            "performance_stats" to "measured performance",
            "recording_start" to "started recording",
            "recording_stop" to "stopped recording",
            "list_apps" to "listed apps",
            "app_info" to "read an app",
            "list_databases" to "listed databases",
            "db_query" to "queried a database",
            "list_dir" to "listed a folder",
            "pull_file" to "copied a file",
            "device_state" to "read device state",
            "list_actions" to "listed quick actions",
            "tap" to "tapped",
            "swipe" to "swiped",
            "type_text" to "typed text",
            "press_key" to "pressed a key",
            "launch_app" to "opened an app",
            "stop_app" to "stopped an app",
            "clear_app_data" to "cleared app data",
            "set_permission" to "changed a permission",
            "open_link" to "opened a link",
            "post_notification" to "posted a notification",
            "send_broadcast" to "sent a broadcast",
            "start_activity" to "started an activity",
            "push_file" to "copied a file to the phone",
            "set_device_setting" to "changed a setting",
            "run_action" to "ran a quick action",
            "list_macros" to "listed macros",
            "play_macro" to "played a macro",
            "save_repro" to "saved a repro",
            "list_emulators" to "listed emulators",
            "list_android_versions" to "listed Android versions",
            "create_emulator" to "created an emulator",
            "start_emulator" to "started an emulator",
            "stop_emulator" to "stopped an emulator",
            "delete_emulator" to "deleted an emulator",
            "logcat_clear" to "cleared logcat",
            "start_session" to "started a session",
            "stop_session" to "ended its session",
        )

        /** The last line of a tool's description: the switch that governs it. */
        fun switchLine(s: AgentSwitch): String = "Switch: ${s.title} (Settings › AI › ${s.group.tab.title})."

        /** The refusal for a call whose switch [s] is off: names the switch and the tab to find it on. */
        fun switchOff(s: AgentSwitch): String = if (s.kind == SwitchKind.Changes) {
            "\"${s.title}\" is Off in Scrcpy Vwr Settings › AI › ${s.group.tab.title}. Ask the user to set it to Ask or Allow."
        } else {
            "\"${s.title}\" is off in Scrcpy Vwr Settings › AI › ${s.group.tab.title}. Ask the user to turn it on."
        }

        /** The tool names: the contract with agents and the AI skill. */
        val TOOL_NAMES = listOf(
            "list_devices", "capture_status", "apps_seen", "list_requests", "get_request", "wait_for_request",
            "export_curl", "export_mosquitto_pub", "start_capture", "stop_capture", "set_apps", "set_mode",
            "clear_capture", "save_har", "set_network_conditions", "clear_network_conditions",
            "logcat_query", "logcat_wait_for",
            "bugreport_start", "bugreport_status", "bugreport_summary",
            "ui_tree", "screenshot", "recording_start", "recording_stop",
            "check_accessibility", "performance_stats",
            "list_apps", "app_info", "list_databases", "db_query",
            "list_dir", "pull_file", "device_state", "list_actions",
            "tap", "swipe", "type_text", "press_key",
            "launch_app", "stop_app", "clear_app_data", "set_permission", "open_link",
            "post_notification", "send_broadcast", "start_activity",
            "push_file", "set_device_setting", "run_action", "logcat_clear", "list_macros", "play_macro", "save_repro",
            "start_session", "stop_session",
            "list_emulators", "list_android_versions", "create_emulator", "start_emulator", "stop_emulator", "delete_emulator",
        )

        const val SETTLE_MS = 5_000L

        /** How long stop_capture waits for the capture to stop before answering "stopping". */
        const val STOP_SETTLE_MS = 2_000L

        /** Most apps one control call may name, and most in one tool's watch list. */
        const val MAX_APPS = 20
        const val MAX_WATCHED = 50

        /** Package names the permission prompt names before "and N more". */
        const val PROMPT_NAMES = 3

        /** Android package syntax: two or more dot-separated parts, each starting with a letter. */
        val PACKAGE = Regex("""^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z][A-Za-z0-9_]*)+$""")
        private const val MAX_SERIAL_CHARS = 128
        private const val SETTLE_POLL_MS = 50L
        internal const val SUMMARY_CHARS = 80
        internal const val SERIAL = "serial"
        private val STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
        internal val json = Json { encodeDefaults = true; explicitNulls = false }
        private val log = System.getLogger("scrcpyviewer.AgentTools")

        private fun parseSince(s: String): Long = s.toLongOrNull() ?: try {
            Instant.parse(s).toEpochMilli()
        } catch (_: Exception) {
            throw BadArgs("since must be an ISO-8601 time (2026-12-01T10:00:00Z) or epoch milliseconds.")
        }

        internal fun str(description: String, enum: List<String>? = null) = buildJsonObject {
            put("type", "string")
            put("description", description)
            enum?.let { put("enum", JsonArray(it.map(::JsonPrimitive))) }
        }

        internal fun int(description: String, min: Int? = null, max: Int? = null) = buildJsonObject {
            put("type", "integer")
            put("description", description)
            min?.let { put("minimum", it) }
            max?.let { put("maximum", it) }
        }

        internal fun bool(description: String) = buildJsonObject {
            put("type", "boolean")
            put("description", description)
        }

        internal fun strList(description: String) = buildJsonObject {
            put("type", "array")
            put("items", buildJsonObject { put("type", "string") })
            put("description", description)
        }

        internal val serialProp = str("The phone's serial from list_devices; may be left out when one mirror window is open; phone tools also use the only attached phone.")

        private val filterProps: Array<Pair<String, JsonObject>> = arrayOf(
            "apps" to strList("Only these apps (package names)."),
            "kinds" to strList("Only these kinds: http, websocket, mqtt, dns, tcp, udp, encrypted."),
            "text" to str("Case-insensitive search of URL, host, MQTT topic and DNS name."),
            "method" to str("HTTP method, e.g. POST."),
            "status_min" to int("Lowest HTTP status."),
            "status_max" to int("Highest HTTP status."),
            "errors_only" to bool("Only failures: an error, HTTP 400 or more, or a failed DNS answer."),
            "since_id" to int("Only requests with a higher id."),
            "since" to str("Only requests started at or after this time (ISO-8601 or epoch milliseconds)."),
        )

        internal fun schema(vararg props: Pair<String, JsonElement>, required: List<String> = emptyList()) =
            ToolSchema(properties = buildJsonObject { props.forEach { (k, v) -> put(k, v) } }, required = required)
    }
}
