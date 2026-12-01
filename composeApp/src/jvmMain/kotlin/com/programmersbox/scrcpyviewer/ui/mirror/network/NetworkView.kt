package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.capture.Kind

/** The filter chips over the request list. */
enum class NetFilter { All, Http, WebSocket, Errors }

/** The detail pane's tabs; [tabsFor] picks the ones an exchange has. */
enum class DetailTab { Headers, Payload, Preview, Response, Timing, Messages, Overview }

/** What the HTTPS chip says for a view. */
enum class HttpsMode {
    /** Rooted with our CA installed as a system certificate: every app's HTTPS is readable. */
    AllApps,

    /** This app trusts the user CA (a debug build, say): its HTTPS was read. */
    Decrypted,

    /** Only hosts, sizes and timing of HTTPS are known. */
    HostOnly,
}

/** Encrypted: Overview, Timing. Websocket: Messages, Headers, Timing. Otherwise the HTTP tabs, Payload only with a body. */
fun tabsFor(e: Exchange): List<DetailTab> = when (e.kind) {
    // Raw TCP and MQTT get their own views later (full tunnel tasks 8 and 12); until then, like a tunnel.
    Kind.Encrypted, Kind.Tcp, Kind.Mqtt, Kind.Udp, Kind.Dns -> listOf(DetailTab.Overview, DetailTab.Timing)
    Kind.WebSocket -> listOf(DetailTab.Messages, DetailTab.Headers, DetailTab.Timing)
    Kind.Http -> buildList {
        add(DetailTab.Headers)
        if (e.requestBody != null) add(DetailTab.Payload)
        add(DetailTab.Preview)
        add(DetailTab.Response)
        add(DetailTab.Timing)
    }
}

/** Whether [e] shows under [filter]. HTTP covers encrypted tunnels too: everything that is not a websocket. */
fun NetFilter.matches(e: Exchange): Boolean = when (this) {
    NetFilter.All -> true
    NetFilter.Http -> e.kind != Kind.WebSocket
    NetFilter.WebSocket -> e.kind == Kind.WebSocket
    NetFilter.Errors -> e.error != null || (e.status ?: 0) >= 400
}

private fun Exchange.matchesQuery(q: String): Boolean =
    q.isBlank() || url.contains(q, ignoreCase = true) || host.contains(q, ignoreCase = true) || method.equals(q, ignoreCase = true)

/**
 * One place the Network tab shows: the sheet's tab or an own window. Each keeps its own app, filter, selection and
 * pause. [NetworkController] fills [appRows] with its app's exchanges, at most every [NetworkController.FLUSH_MS],
 * except while [paused]: then the rows stay as they were, and resuming shows everything since.
 */
@Stable
class NetworkView(val id: Int) {
    /** Set by the controller: runs after [app] or [paused] changes. */
    internal var onAppChange: (NetworkView) -> Unit = {}
    internal var onPauseChange: (NetworkView) -> Unit = {}

    private var appState by mutableStateOf<DeviceApp?>(null)
    private var pausedState by mutableStateOf(false)

    /** The app this view watches; its package is part of the watched set. */
    var app: DeviceApp?
        get() = appState
        set(value) {
            if (value == appState) return
            appState = value
            selected = null
            onAppChange(this)
        }

    var filter by mutableStateOf(NetFilter.All)
    var query by mutableStateOf("")

    var paused: Boolean
        get() = pausedState
        set(value) {
            if (value == pausedState) return
            pausedState = value
            onPauseChange(this)
        }

    /** The selected exchange's id. */
    var selected by mutableStateOf<Long?>(null)
    var detailTab by mutableStateOf(DetailTab.Headers)

    /** Counts [NetworkController.raise] calls; this view's own window comes to the front on each. */
    var raiseRequests by mutableIntStateOf(0)
        internal set

    /** Every stored exchange of [app], oldest first; frozen while [paused]. */
    var appRows by mutableStateOf<List<Exchange>>(emptyList())
        internal set

    /** [appRows] narrowed by [filter] and [query]. */
    val rows: List<Exchange> by derivedStateOf {
        val f = filter
        val q = query
        appRows.filter { f.matches(it) && it.matchesQuery(q) }
    }

    /** How many of [appRows] (narrowed by [query]) each filter chip would show. */
    val counts: Map<NetFilter, Int> by derivedStateOf {
        val q = query
        val queried = appRows.filter { it.matchesQuery(q) }
        NetFilter.entries.associateWith { f -> queried.count { f.matches(it) } }
    }

    /** Takes [other]'s app, filter, query, pause, selection and rows, without running the change hooks. */
    internal fun copyFrom(other: NetworkView) {
        appState = other.appState
        pausedState = other.pausedState
        filter = other.filter
        query = other.query
        selected = other.selected
        detailTab = other.detailTab
        appRows = other.appRows
    }

    /** Back to an empty view, without running the change hooks. */
    internal fun reset() {
        appState = null
        pausedState = false
        filter = NetFilter.All
        query = ""
        selected = null
        detailTab = DetailTab.Headers
        appRows = emptyList()
    }
}
