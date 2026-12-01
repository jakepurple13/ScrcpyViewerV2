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

/**
 * The traffic-kind chips (full tunnel): any combination of them, or [All] alone. [Http] covers encrypted tunnels too;
 * [Errors] is a failed exchange (a DNS query that got no answer too), an HTTP status of 400 and up, or a DNS answer
 * other than NOERROR (NXDOMAIN, SERVFAIL, ...).
 */
enum class KindChip { All, Http, Ws, Mqtt, Dns, Tcp, Udp, Errors }

/** Whether [e] shows under this chip alone. */
fun KindChip.matches(e: Exchange): Boolean = when (this) {
    KindChip.All -> true
    KindChip.Http -> e.kind == Kind.Http || e.kind == Kind.Encrypted
    KindChip.Ws -> e.kind == Kind.WebSocket
    KindChip.Mqtt -> e.kind == Kind.Mqtt
    KindChip.Dns -> e.kind == Kind.Dns
    KindChip.Tcp -> e.kind == Kind.Tcp
    KindChip.Udp -> e.kind == Kind.Udp
    KindChip.Errors -> e.error != null || (e.status ?: 0) >= 400 || (e.dns?.rcode ?: 0) != 0
}

/** Whether [e] shows under these chips: any of them matches. */
fun Set<KindChip>.matches(e: Exchange): Boolean = KindChip.All in this || any { it.matches(e) }

/** [kinds] as stored: nothing, or [KindChip.All] with others, is [KindChip.All] alone. */
private fun normalized(kinds: Set<KindChip>): Set<KindChip> =
    if (kinds.isEmpty() || KindChip.All in kinds) setOf(KindChip.All) else kinds

/**
 * The detail pane's tabs; [tabsFor] picks the ones an exchange has. [Mqtt] is the MQTT packet timeline, [Dns] the
 * question and its answers, [Data] the hex and text of a raw TCP or UDP flow.
 */
enum class DetailTab { Headers, Payload, Preview, Response, Timing, Messages, Overview, Mqtt, Dns, Data }

/** What the HTTPS chip says for a view. */
enum class HttpsMode {
    /** Rooted with our CA installed as a system certificate: every app's HTTPS is readable. */
    AllApps,

    /** This app trusts the user CA (a debug build, say): its HTTPS was read. */
    Decrypted,

    /** Only hosts, sizes and timing of HTTPS are known. */
    HostOnly,
}

/**
 * Encrypted: Overview, Timing. Websocket: Messages (and MQTT when it speaks MQTT), Headers, Timing. MQTT: its packets,
 * Overview, Timing. DNS: the lookup, Overview, Timing. Raw TCP and UDP: Data, Overview, Timing. Otherwise the HTTP
 * tabs, Payload only with a body. A flow Android tied to no app ([unattributed]) opens on Overview, which says why.
 */
fun tabsFor(e: Exchange): List<DetailTab> {
    val tabs = when (e.kind) {
        Kind.Encrypted -> listOf(DetailTab.Overview, DetailTab.Timing)
        Kind.Mqtt -> listOf(DetailTab.Mqtt, DetailTab.Overview, DetailTab.Timing)
        Kind.Dns -> listOf(DetailTab.Dns, DetailTab.Overview, DetailTab.Timing)
        Kind.Tcp, Kind.Udp -> listOf(DetailTab.Data, DetailTab.Overview, DetailTab.Timing)
        Kind.WebSocket -> listOfNotNull(
            DetailTab.Messages, DetailTab.Mqtt.takeIf { e.mqtt.isNotEmpty() }, DetailTab.Headers, DetailTab.Timing,
        )
        Kind.Http -> buildList {
            add(DetailTab.Headers)
            if (e.requestBody != null) add(DetailTab.Payload)
            add(DetailTab.Preview)
            add(DetailTab.Response)
            add(DetailTab.Timing)
        }
    }
    return if (unattributed(e) && DetailTab.Overview in tabs) listOf(DetailTab.Overview) + (tabs - DetailTab.Overview) else tabs
}

/** A full-tunnel flow the phone couldn't tie to an app (stored under [UNKNOWN_APP] or [UNKNOWN_ANY]). */
internal fun unattributed(e: Exchange): Boolean = e.uid < 0 && e.uidReason != null

/** What a detail tab says: "Messages 3" for a websocket's messages or an MQTT connection's packets, else its name. */
internal fun tabLabel(t: DetailTab, e: Exchange): String = when (t) {
    DetailTab.Messages -> "Messages ${e.wsMessages.size}"
    DetailTab.Mqtt -> if (e.kind == Kind.Mqtt) "Messages ${e.mqtt.size}" else "MQTT ${e.mqtt.size}"
    DetailTab.Dns -> "Lookup"
    else -> t.name
}

private fun Exchange.matchesQuery(q: String): Boolean =
    q.isBlank() || url.contains(q, ignoreCase = true) || host.contains(q, ignoreCase = true) || method.equals(q, ignoreCase = true)

/**
 * One place the Network tab shows: the sheet's tab or an own window. Each keeps its own app, filters, selection and
 * pause. [NetworkController] fills [appRows] with its app's exchanges (in All apps mode, every app's narrowed by
 * [appFilter]), at most every [NetworkController.FLUSH_MS], except while [paused]: then the rows stay as they were,
 * and resuming shows everything since. Filtering runs once per change of rows or filters, never per frame.
 */
@Stable
class NetworkView(val id: Int) {
    /** Set by the controller: runs after [app] or [paused] changes. */
    internal var onAppChange: (NetworkView) -> Unit = {}
    internal var onPauseChange: (NetworkView) -> Unit = {}
    internal var onAppFilterChange: (NetworkView) -> Unit = {}

    private var appState by mutableStateOf<DeviceApp?>(null)
    private var pausedState by mutableStateOf(false)
    private var appFilterState by mutableStateOf<Set<String>>(emptySet())
    private var kindsState by mutableStateOf(setOf(KindChip.All))

    /** The app this view watches; its package is part of the watched set. */
    var app: DeviceApp?
        get() = appState
        set(value) {
            if (value == appState) return
            appState = value
            selected = null
            onAppChange(this)
        }

    /**
     * All apps mode: the packages this view shows ([UNKNOWN_APP] included); empty shows every app. Starts empty at
     * each session start, never remembered. Picked apps mode ignores it and shows [app].
     */
    var appFilter: Set<String>
        get() = appFilterState
        set(value) {
            if (value == appFilterState) return
            appFilterState = value
            onAppFilterChange(this)
        }

    /** The selected kind chips; [KindChip.All] is exclusive, and nothing left selected means it. */
    var kinds: Set<KindChip>
        get() = kindsState
        set(value) {
            kindsState = normalized(value)
        }

    /** A chip's tap: [KindChip.All] selects it alone; another chip toggles, dropping [KindChip.All]. */
    fun toggleKind(k: KindChip) {
        kinds = if (k == KindChip.All) {
            setOf(KindChip.All)
        } else {
            val rest = kinds - KindChip.All
            if (k in rest) rest - k else rest + k
        }
    }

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

    /** [appRows] narrowed by [kinds] and [query]. */
    val rows: List<Exchange> by derivedStateOf {
        val k = kinds
        val q = query
        appRows.filter { k.matches(it) && it.matchesQuery(q) }
    }

    /** How many of [appRows] (narrowed by [query]) each kind chip would show. */
    val kindCounts: Map<KindChip, Int> by derivedStateOf {
        val q = query
        val counts = IntArray(KindChip.entries.size)
        for (e in appRows) {
            if (!e.matchesQuery(q)) continue
            for (c in KindChip.entries) if (c.matches(e)) counts[c.ordinal]++
        }
        KindChip.entries.associateWith { counts[it.ordinal] }
    }

    /** Takes [other]'s app, kinds, app filter, query, pause, selection and rows, without running the change hooks. */
    internal fun copyFrom(other: NetworkView) {
        appState = other.appState
        pausedState = other.pausedState
        kindsState = other.kindsState
        appFilterState = other.appFilterState
        query = other.query
        selected = other.selected
        detailTab = other.detailTab
        appRows = other.appRows
    }

    /** Back to an empty view, without running the change hooks. */
    internal fun reset() {
        appState = null
        pausedState = false
        kindsState = setOf(KindChip.All)
        appFilterState = emptySet()
        query = ""
        selected = null
        detailTab = DetailTab.Headers
        appRows = emptyList()
    }
}
