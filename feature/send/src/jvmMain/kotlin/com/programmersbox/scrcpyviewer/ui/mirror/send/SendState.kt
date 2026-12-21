package com.programmersbox.scrcpyviewer.ui.mirror.send

import com.programmersbox.scrcpyviewer.send.NOTIFICATION_MIN_SDK
import com.programmersbox.scrcpyviewer.send.NotificationRequest
import com.programmersbox.scrcpyviewer.send.NotificationStyle
import com.programmersbox.scrcpyviewer.send.SendEntry
import com.programmersbox.scrcpyviewer.send.SendKind
import com.programmersbox.scrcpyviewer.send.SendOutcome
import com.programmersbox.scrcpyviewer.send.SendRequest
import com.programmersbox.scrcpyviewer.send.SendRunner
import com.programmersbox.scrcpyviewer.send.SendStore
import com.programmersbox.scrcpyviewer.send.StoredRequest
import com.programmersbox.scrcpyviewer.send.previewCommand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The Send tab's segments, in order. */
enum class SendSegment(val title: String) {
    Link("Link"),
    Notification("Notification"),
    Broadcast("Broadcast"),
    Activity("Activity"),
}

/** What the Notification form holds. */
data class NotificationForm(
    val title: String = "",
    val text: String = "",
    val style: NotificationStyle = NotificationStyle.BigText,
) {
    fun request(): NotificationRequest = NotificationRequest(title, text, style)
}

/**
 * One mirror window's Send tab: the forms (kept while the window is open), the last outcome and the phone's recent
 * sends. [runner] is null without adb: nothing can be sent.
 */
class SendState(
    val serial: String,
    private val runner: SendRunner?,
    private val store: SendStore,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val _segment = MutableStateFlow(SendSegment.Link)

    /** The segment showing; kept while the window is open, across tab switches. */
    val segment: StateFlow<SendSegment> get() = _segment

    fun pick(s: SendSegment) {
        _segment.value = s
    }

    private val _notification = MutableStateFlow(NotificationForm())
    val notification: StateFlow<NotificationForm> get() = _notification

    private val _outcome = MutableStateFlow<SendOutcome?>(null)
    val outcome: StateFlow<SendOutcome?> get() = _outcome

    /** Bumped on every send that ends, so the strip can replay its motion for an equal outcome. */
    private val _sends = MutableStateFlow(0)
    val sends: StateFlow<Int> get() = _sends

    private val _sending = MutableStateFlow(false)
    val sending: StateFlow<Boolean> get() = _sending

    private val _sdk = MutableStateFlow<Int?>(null)

    /** The phone's SDK level, null until read (or when it can't be). */
    val sdk: StateFlow<Int?> get() = _sdk

    val recent: StateFlow<List<SendEntry>> =
        store.state.map { it.recent[serial].orEmpty() }.stateIn(scope, SharingStarted.Eagerly, store.state.value.recent[serial].orEmpty())

    init {
        runner?.let { r -> scope.launch { _sdk.value = r.sdk() } }
    }

    /** Android 10 or newer, or not known yet: the Notification form is usable. */
    val notificationsSupported: Boolean get() = (_sdk.value ?: NOTIFICATION_MIN_SDK) >= NOTIFICATION_MIN_SDK

    fun preview(r: SendRequest): String = previewCommand(serial, r)

    fun edit(f: NotificationForm) {
        _notification.value = f
    }

    fun canSend(f: NotificationForm): Boolean =
        runner != null && notificationsSupported && f.title.isNotBlank() && f.text.isNotBlank()

    fun send() {
        val f = _notification.value
        if (canSend(f) && !_sending.value) run(SendKind.Notification, f.request())
    }

    /** A Recent row's click: its request goes into the form. */
    fun fill(e: SendEntry) {
        val r = e.request.toRequest(e.kind)
        if (r is NotificationRequest) _notification.value = NotificationForm(r.title, r.text, r.style)
    }

    /** A Recent row's send again. */
    fun sendAgain(e: SendEntry) {
        if (runner != null && !_sending.value) run(e.kind, e.request.toRequest(e.kind))
    }

    fun clearRecent() = store.clear(serial)

    private fun run(kind: SendKind, r: SendRequest) {
        val runner = runner ?: return
        _sending.value = true
        scope.launch {
            try {
                val o = runner.send(r)
                if (o.ok) store.record(serial, SendEntry(kind, StoredRequest.of(r), clock()))
                _outcome.value = o
                _sends.value++
            } finally {
                _sending.value = false
            }
        }
    }
}
