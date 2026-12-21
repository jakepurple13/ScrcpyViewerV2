package com.programmersbox.scrcpyviewer.send

import com.programmersbox.scrcpyviewer.state.JsonFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.nio.file.Path

/** How many recent sends each segment keeps per phone. */
const val RECENT_PER_SEGMENT = 20

enum class SendKind { Notification, Broadcast, Activity }

/** A request as stored: one shape for every kind, so later kinds only add fields with defaults. */
@Serializable
data class StoredRequest(
    val title: String = "",
    val text: String = "",
    val style: String = NotificationStyle.BigText.name,
) {
    /** The request this row sends again. */
    fun toRequest(kind: SendKind): SendRequest = when (kind) {
        SendKind.Notification -> NotificationRequest(
            title, text, NotificationStyle.entries.firstOrNull { it.name == style } ?: NotificationStyle.BigText,
        )
        SendKind.Broadcast, SendKind.Activity -> error("$kind arrives in a later change")
    }

    companion object {
        fun of(r: SendRequest): StoredRequest = when (r) {
            is NotificationRequest -> StoredRequest(title = r.title, text = r.text, style = r.style.name)
        }
    }
}

/** One send. [at] is epoch millis; [agent] names the AI tool that sent it, null for the user. */
@Serializable
data class SendEntry(val kind: SendKind, val request: StoredRequest, val at: Long, val agent: String? = null)

/** Recent sends per phone serial, newest first. */
@Serializable
data class SendData(val recent: Map<String, List<SendEntry>> = emptyMap())

/** Recent sends per phone and kind (capped at [RECENT_PER_SEGMENT]), persisted synchronously to [file]. */
class SendStore(file: Path) {
    private val file = JsonFile(file, SendData.serializer()) { SendData() }
    private val lock = Any()
    private val _state = MutableStateFlow(this.file.load())

    val state: StateFlow<SendData> get() = _state

    /** Non-null when the file on disk could not be read or backed up, or the last write failed. */
    val error: StateFlow<String?> get() = this.file.error

    fun recent(serial: String, kind: SendKind): List<SendEntry> = _state.value.recent[serial].orEmpty().filter { it.kind == kind }

    /** Puts [entry] at the top of [serial]'s list, replacing the same request sent before, and trims its kind. */
    fun record(serial: String, entry: SendEntry) = mutate { data ->
        val old = data.recent[serial].orEmpty().filterNot { it.kind == entry.kind && it.request == entry.request }
        val sameKind = (listOf(entry) + old.filter { it.kind == entry.kind }).take(RECENT_PER_SEGMENT)
        val next = (sameKind + old.filter { it.kind != entry.kind }).sortedByDescending { it.at }
        data.copy(recent = data.recent + (serial to next))
    }

    fun clear(serial: String) = mutate { it.copy(recent = it.recent - serial) }

    private fun mutate(block: (SendData) -> SendData) = synchronized(lock) {
        _state.value = block(_state.value)
        file.save(_state.value)
    }
}
