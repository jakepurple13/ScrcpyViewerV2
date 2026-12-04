package com.programmersbox.scrcpyviewer.capture.remote

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

private const val KEEP = 20
private val recentJson = Json { ignoreUnknownKeys = true }

/** One finished session, newest first in [RecentSessions]. */
@Serializable
data class PastSession(val computer: String, val start: Long, val end: Long)

/** `sessions.json` beside linked.json; keeps the last 20. Same atomic write and keep-aside rules as [LinkedComputers]. */
class RecentSessions(dir: File) {
    private val file = File(dir, "sessions.json")
    private val serializer = ListSerializer(PastSession.serializer())
    private val _all = MutableStateFlow(load())
    val all: StateFlow<List<PastSession>> = _all.asStateFlow()

    /** Missing: empty. Unreadable: empty too, with the file kept aside as `sessions.json.bad`, never overwritten. */
    private fun load(): List<PastSession> {
        if (!file.exists()) return emptyList()
        return runCatching { recentJson.decodeFromString(serializer, file.readText()) }.getOrElse {
            keepAside(file)
            emptyList()
        }
    }

    @Synchronized
    fun add(session: PastSession) {
        val next = (listOf(session) + _all.value).take(KEEP)
        writeAtomically(file, recentJson.encodeToString(serializer, next))
        _all.value = next
    }
}

private val sharedRecent = HashMap<String, RecentSessions>()

/** The one [RecentSessions] for [dir] in this process, shared by the service and the screens. */
fun sharedRecentSessions(dir: File): RecentSessions = synchronized(sharedRecent) {
    sharedRecent.getOrPut(dir.canonicalPath) { RecentSessions(dir) }
}
