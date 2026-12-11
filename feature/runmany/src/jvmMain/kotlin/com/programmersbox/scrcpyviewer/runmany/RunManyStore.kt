package com.programmersbox.scrcpyviewer.runmany

import com.programmersbox.scrcpyviewer.files.DEFAULT_PUSH_TARGET
import com.programmersbox.scrcpyviewer.state.JsonFile
import com.programmersbox.scrcpyviewer.ui.navigation.RunMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import java.nio.file.Path

/** How many shell commands, adb commands and recent actions Run on many keeps. */
private const val HISTORY_SIZE = 8

/** Quick actions built into the app have ids with this prefix; they never go missing. */
private const val BUILT_IN_PREFIX = "builtin:"

/** What Run on many remembers between launches (`run-many.json`). Histories and recents are newest first. */
@Serializable
data class RunManyData(
    val shellHistory: List<String> = emptyList(),
    val adbHistory: List<String> = emptyList(),
    val recentActions: List<String> = emptyList(),
    val favoriteActions: List<String> = emptyList(),
    val lastMode: RunMode = RunMode.Shell,
    val pushTarget: String = DEFAULT_PUSH_TARGET,
)

/** [RunManyData] persisted synchronously to [file]; starts empty when the file is missing or corrupt. */
class RunManyStore(file: Path) {
    private val file = JsonFile(file, RunManyData.serializer()) { RunManyData() }
    private val lock = Any()
    private val _data = MutableStateFlow(this.file.load())

    val data: StateFlow<RunManyData> = _data.asStateFlow()

    /** Adds [text] to the front of [mode]'s history (Shell and Adb only), keeping 8 distinct entries. */
    fun remember(mode: RunMode, text: String) {
        if (text.isBlank()) return
        when (mode) {
            RunMode.Shell -> update { it.copy(shellHistory = it.shellHistory.pushFront(text)) }
            RunMode.Adb -> update { it.copy(adbHistory = it.adbHistory.pushFront(text)) }
            else -> Unit
        }
    }

    /** Puts action [id] first among the recent actions. */
    fun ranAction(id: String) = update { it.copy(recentActions = it.recentActions.pushFront(id)) }

    fun toggleFavorite(id: String) = update {
        it.copy(favoriteActions = if (id in it.favoriteActions) it.favoriteActions - id else it.favoriteActions + id)
    }

    fun setLastMode(mode: RunMode) = update { it.copy(lastMode = mode) }

    fun setPushTarget(target: String) = update { it.copy(pushTarget = target) }

    /** Forgets recent and favorite actions whose ids are not in [actionIds]; built-in ids are always kept. */
    fun dropMissing(actionIds: Set<String>) {
        fun keep(id: String) = id.startsWith(BUILT_IN_PREFIX) || id in actionIds
        update { it.copy(recentActions = it.recentActions.filter(::keep), favoriteActions = it.favoriteActions.filter(::keep)) }
    }

    private fun update(change: (RunManyData) -> RunManyData) = synchronized(lock) {
        val next = change(_data.value)
        if (next == _data.value) return@synchronized
        _data.value = next
        file.save(next)
    }

    private fun List<String>.pushFront(item: String): List<String> = (listOf(item) + (this - item)).take(HISTORY_SIZE)
}
