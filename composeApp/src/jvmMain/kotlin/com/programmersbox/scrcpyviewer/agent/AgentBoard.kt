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

/** One agent controlling one phone right now. */
data class ControlRow(
    val serial: String,
    /** The phone's name. */
    val phone: String,
    /** The `clientInfo.name` the gate keys by. */
    val tool: String,
    /** [tool] as a person reads it ("Claude Code"). */
    val agent: String,
    val mode: RunMode,
    /** What the agent did last on this phone, or null before its first action. */
    val lastAction: String?,
    /** When (epoch millis) the agent's screen recording began, or null when it isn't recording. */
    val recordingSince: Long?,
)

/** What the Agents screen shows. */
data class BoardState(
    /** Who controls which phone, newest first. */
    val controlling: List<ControlRow> = emptyList(),
    /** Every connected agent session, newest connection first. */
    val connected: List<AgentSession> = emptyList(),
    /** Serials of background sessions with a question waiting on the user. */
    val asking: Set<String> = emptySet(),
)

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

    @OptIn(ExperimentalCoroutinesApi::class)
    private val asking: Flow<Set<String>> = background.flatMapLatest { bg ->
        if (bg.isEmpty()) {
            flowOf(emptySet())
        } else {
            combine(bg.map { (serial, session) -> session.activity.map { serial to it.asking } }) { pairs ->
                pairs.filter { it.second }.mapTo(LinkedHashSet()) { it.first }
            }
        }
    }

    val state: StateFlow<BoardState> = combine(rows, sessions, asking) { controlling, connected, asking ->
        BoardState(controlling, connected.sortedByDescending { it.connectedAt }, asking)
    }.stateIn(scope, SharingStarted.Eagerly, BoardState())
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
