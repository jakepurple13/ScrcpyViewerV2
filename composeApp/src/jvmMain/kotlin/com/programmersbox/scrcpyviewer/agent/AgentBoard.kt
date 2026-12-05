package com.programmersbox.scrcpyviewer.agent

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/** Where a controlled phone runs: in a mirror window, or as a background session with none. */
enum class RunMode { Window, Background }

/** What a row of the Agents screen's "Controlling a phone" stands for. */
enum class RowKind {
    /** An agent controls the phone. */
    Controlling,

    /** A background session's question waits for the user: the row answers it. */
    Asking,

    /** A background session no agent controls any more (control ended some other way): show it or end it. */
    NoAgent,
}

/** One agent controlling one phone right now; or, by [kind], one asking to, or a background session with none. */
data class ControlRow(
    val serial: String,
    /** The phone's name. */
    val phone: String,
    /**
     * The `clientInfo.name` the gate keys by. An [RowKind.Asking] row holds the asking agent's label (what its
     * question knows); a [RowKind.NoAgent] row holds "".
     */
    val tool: String,
    /** [tool] as a person reads it ("Claude Code"). */
    val agent: String,
    val mode: RunMode,
    /** What the agent did last on this phone, or null before its first action. */
    val lastAction: String?,
    /** When (epoch millis) the agent's screen recording began, or null when it isn't recording. */
    val recordingSince: Long?,
    /** Control, a waiting question, or a background session with no agent. */
    val kind: RowKind = RowKind.Controlling,
)

/** What the Agents screen shows. */
data class BoardState(
    /** Who controls which phone, newest first. */
    val controlling: List<ControlRow> = emptyList(),
    /** Every connected agent session, newest connection first. */
    val connected: List<AgentSession> = emptyList(),
    /** Serials of background sessions with a question waiting on the user. */
    val asking: Set<String> = emptySet(),
    /** One [RowKind.Asking] row per question a background session waits on, oldest first per phone. */
    val waiting: List<ControlRow> = emptyList(),
    /** One [RowKind.NoAgent] row per background session no agent controls or asks about. */
    val idle: List<ControlRow> = emptyList(),
) {
    /** The rows of "Controlling a phone": questions first, then control, then sessions with no agent. */
    val rows: List<ControlRow> get() = waiting + controlling + idle
}

/**
 * What every agent controls right now. It hears [ControlEvents] from the permission gate (a start adds a row, an end
 * removes it) and combines them with the connected [sessions], the [background] sessions and each phone's activity
 * ([windowActivity] for a phone in a mirror window; a background session's own [BackgroundSession.activity]).
 */
class AgentBoard(
    sessions: Flow<List<AgentSession>>,
    private val background: StateFlow<Map<String, BackgroundSession>>,
    /** Activity of a phone that runs in a mirror window; empty when it has none. */
    private val windowActivity: (serial: String) -> Flow<SessionActivity>,
    private val deviceName: (serial: String) -> String,
    scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) : ControlEvents {
    private data class Start(val serial: String, val tool: String, val at: Long, val order: Long)

    private val starts = MutableStateFlow<List<Start>>(emptyList())
    private var counter = 0L

    override fun started(serial: String, tool: String, askedUser: Boolean) {
        val at = clock()
        starts.update { list ->
            list.filterNot { it.serial == serial && it.tool == tool } + Start(serial, tool, at, counter++)
        }
    }

    override fun ended(serial: String, tool: String, end: ControlEnd) {
        starts.update { list -> list.filterNot { it.serial == serial && it.tool == tool } }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val rows: Flow<List<ControlRow>> = combine(starts, background) { list, bg -> list to bg }
        .flatMapLatest { (list, bg) ->
            val sorted = list.sortedWith(compareByDescending<Start> { it.at }.thenByDescending { it.order })
            if (sorted.isEmpty()) {
                flowOf(emptyList())
            } else {
                combine(
                    sorted.map { start ->
                        val session = bg[start.serial]
                        val activity = session?.activity ?: windowActivity(start.serial).onStart { emit(SessionActivity()) }
                        activity.map { act ->
                            ControlRow(
                                serial = start.serial,
                                phone = deviceName(start.serial),
                                tool = start.tool,
                                agent = AgentLabels.label(start.tool),
                                mode = if (session != null) RunMode.Background else RunMode.Window,
                                lastAction = act.lastAction[start.tool],
                                recordingSince = act.recording?.takeIf { it.tool == start.tool }?.startedAtMillis,
                            )
                        }
                    },
                ) { it.toList() }
            }
        }

    /** Each background session's activity, by serial. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val backgroundActivity: Flow<Map<String, SessionActivity>> = background.flatMapLatest { bg ->
        if (bg.isEmpty()) {
            flowOf(emptyMap())
        } else {
            combine(bg.map { (serial, session) -> session.activity.map { serial to it } }) { pairs -> pairs.toMap() }
        }
    }

    val state: StateFlow<BoardState> = combine(rows, sessions, backgroundActivity) { controlling, connected, bg ->
        val controlled = controlling.mapTo(HashSet()) { it.serial }
        val waiting = bg.flatMap { (serial, act) ->
            act.askingAgents.distinct().map { agent ->
                ControlRow(serial, deviceName(serial), agent, agent, RunMode.Background, null, null, RowKind.Asking)
            }
        }
        val idle = bg.filter { (serial, act) -> serial !in controlled && !act.asking }.map { (serial, act) ->
            ControlRow(
                serial, deviceName(serial), tool = "", agent = NO_AGENT, mode = RunMode.Background, lastAction = null,
                recordingSince = act.recording?.startedAtMillis, kind = RowKind.NoAgent,
            )
        }
        BoardState(
            controlling,
            connected.sortedByDescending { it.connectedAt },
            asking = bg.filterValues { it.asking }.keys,
            waiting = waiting,
            idle = idle,
        )
    }.stateIn(scope, SharingStarted.Eagerly, BoardState())

    companion object {
        /** An idle background session's agent. */
        const val NO_AGENT = "No agent"
    }
}

/**
 * Activity source for phones in mirror windows: follows [controllers] (a window registers after a Show window and
 * leaves when it closes), so a row picks up its window's [activity] whenever one is open for its serial.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun <C> windowActivityFrom(
    controllers: Flow<Map<String, C>>,
    activity: (C) -> Flow<SessionActivity>,
): (serial: String) -> Flow<SessionActivity> = { serial ->
    controllers.map { it[serial] }.distinctUntilChanged().flatMapLatest { c ->
        if (c == null) flowOf(SessionActivity()) else activity(c)
    }
}
