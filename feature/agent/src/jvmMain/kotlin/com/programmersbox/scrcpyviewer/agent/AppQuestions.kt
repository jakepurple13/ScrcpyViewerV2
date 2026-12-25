package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.emulator.formatSize
import com.programmersbox.scrcpyviewer.ui.mirror.network.AgentAnswer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

/**
 * An agent's question about something with no phone (an emulator), for the main window. Plain text: [tool] is the
 * agent's shown name, [text] may have line breaks. Make one with [appQuestion]; [AppQuestions.ask] gives it its [id].
 */
data class AppQuestion(
    val id: Long,
    val tool: String,
    val title: String,
    val text: String,
    /** The button that allows it. */
    val allow: String,
    val destructive: Boolean,
)

/**
 * A question from [tool] (its MCP client name) about [name]. [title] and [text] (a list of lines) get both already
 * made safe to show, so a name an agent picked can't add a line, reorder the text or push it out of the dialog.
 */
fun appQuestion(
    tool: String,
    name: String,
    allow: String = "Allow",
    destructive: Boolean = false,
    title: (who: String, name: String) -> String,
    text: (name: String) -> List<String>,
): AppQuestion {
    val who = AgentLabels.label(tool)
    val shown = questionName(name)
    return AppQuestion(
        id = 0, tool = who, title = oneLine(title(who, shown)), text = text(shown).joinToString("\n", transform = ::oneLine),
        allow = allow, destructive = destructive,
    )
}

/** May [tool] create the emulator [name]? [downloadName] is the Android version it fetches first, null when it is here already. */
fun createQuestion(tool: String, name: String, downloadBytes: Long, downloadName: String?): AppQuestion = appQuestion(
    tool, name,
    title = { who, _ -> "Let $who create an emulator?" },
    text = {
        val download = if (downloadName == null) "Nothing to download." else "Downloads ${formatSize(downloadBytes)} from Google: $downloadName."
        listOf(it, download)
    },
)

/** May [tool] start (or stop, without [start]) emulators? Asked about [name]; Allow holds for both until it leaves. */
fun runQuestion(tool: String, name: String, start: Boolean): AppQuestion = appQuestion(
    tool, name,
    title = { who, shown -> "Let $who ${if (start) "start" else "stop"} $shown?" },
    text = { listOf("It can start and stop your emulators until it disconnects.") },
)

/** May [tool] delete the emulator [name]? Asked every time. */
fun deleteQuestion(tool: String, name: String): AppQuestion = appQuestion(
    tool, name, allow = "Delete", destructive = true,
    title = { who, shown -> "Let $who delete $shown?" },
    text = { listOf("This deletes the emulator with its apps, accounts and files. It can’t be undone. You are asked every time.") },
)

/** Longest name a question shows, its ellipsis included. */
const val QUESTION_NAME_CHARS = 60

private const val ZERO_WIDTH_JOINER = 0x200D
private const val EMOJI_STYLE = 0xFE0F

/** What a reader sees as one character: a letter with its accents, or a joined emoji. */
private val SEEN_CHARACTER = Regex("\\X")

/** [raw] on one line without control or bidi characters, cut between characters to [QUESTION_NAME_CHARS]; blank gives "Unnamed". */
fun questionName(raw: String): String {
    val line = oneLine(raw).ifEmpty { return "Unnamed" }
    if (line.length <= QUESTION_NAME_CHARS) return line
    val room = QUESTION_NAME_CHARS - 1
    var end = SEEN_CHARACTER.findAll(line).map { it.range.last + 1 }.takeWhile { it <= room }.lastOrNull() ?: 0
    // One letter with endless accents: it is cut all the same, only never inside a code point.
    if (end == 0) end = if (line[room - 1].isHighSurrogate()) room - 1 else room
    return line.take(end).trimEnd() + "…"
}

/** [raw] with every space or line break as one space, and without control, format (bidi) and broken characters. */
internal fun oneLine(raw: String): String {
    val points = raw.codePoints().toArray()
    val out = StringBuilder()
    var space = false
    points.forEachIndexed { i, c ->
        val type = Character.getType(c).toByte()
        when {
            Character.isISOControl(c) || Character.isWhitespace(c) || Character.isSpaceChar(c) -> space = true
            // Kept inside an emoji only: between letters it is invisible, and two names would look the same.
            c == ZERO_WIDTH_JOINER && isEmojiPart(points.getOrNull(i - 1)) && isEmojiPart(points.getOrNull(i + 1)) -> out.appendCodePoint(c)
            type == Character.FORMAT || type == Character.SURROGATE -> Unit
            else -> {
                if (space && out.isNotEmpty()) out.append(' ')
                space = false
                out.appendCodePoint(c)
            }
        }
    }
    return out.toString()
}

private fun isEmojiPart(c: Int?): Boolean = c != null &&
    (c == EMOJI_STYLE || Character.getType(c).toByte().let { it == Character.OTHER_SYMBOL || it == Character.MODIFIER_SYMBOL })

/**
 * The questions agents ask in the main window, one at a time in the order they came. The window shows [current] and
 * gives the user's answer to [answer].
 */
class AppQuestions(private val answerTimeoutMs: Long = PermissionGate.ANSWER_TIMEOUT_MS) {
    private class Open(val id: Long) {
        val answer = CompletableDeferred<AgentAnswer>()
    }

    private val turn = Mutex()
    private val ids = AtomicLong()

    @Volatile
    private var open: Open? = null

    private val _current = MutableStateFlow<AppQuestion?>(null)

    /** The question to show, with its own id; null when none is open. */
    val current: StateFlow<AppQuestion?> = _current.asStateFlow()

    /**
     * Shows [question] when its turn comes and waits for the answer: [AgentAnswer.Closed] when none comes in
     * [answerTimeoutMs] from then, or when it is no longer [wanted] at its turn (it never shows). Canceling the call
     * takes the question away. Each asking gets a new id, whatever [question] holds, so a late click never answers
     * another one.
     */
    suspend fun ask(question: AppQuestion, wanted: () -> Boolean = { true }): AgentAnswer = turn.withLock {
        if (!wanted()) return@withLock AgentAnswer.Closed
        val mine = Open(ids.incrementAndGet())
        open = mine
        _current.value = question.copy(id = mine.id)
        try {
            withTimeoutOrNull(answerTimeoutMs) { mine.answer.await() } ?: AgentAnswer.Closed
        } finally {
            open = null
            _current.value = null
        }
    }

    /** The user's [answer] to the question [id], the one that was on screen when they clicked. Only its first counts. */
    fun answer(id: Long, answer: AgentAnswer) {
        open?.takeIf { it.id == id }?.answer?.complete(answer)
    }
}
