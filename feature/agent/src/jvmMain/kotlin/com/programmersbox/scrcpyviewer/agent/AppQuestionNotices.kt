package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.ui.mirror.network.AgentAnswer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine

/**
 * An [AppQuestion] as a system notification too, when the main window isn't in front to show it. Like a phone's
 * question it comes whatever the control notifications switch says (Settings › AI), since it waits for the user.
 *
 * One per question, when it comes or when the window stops being in front, until it is answered or gone. Create, start
 * and stop can be answered on it. A destructive one can't: it opens the question in the app.
 */
class AppQuestionNotices(
    private val notifier: Notifier,
    private val answer: (id: Long, answer: AgentAnswer) -> Unit,
    /** Opens the main window, where the question is. */
    private val showQuestion: () -> Unit,
) {
    private val inFront = MutableStateFlow(false)

    /** Whether the main window has the focus: not while hidden or minimized. */
    fun setInFront(front: Boolean) {
        inFront.value = front
    }

    /** Notifies for [current] until canceled. */
    suspend fun follow(current: StateFlow<AppQuestion?>) {
        var noticed: Long? = null
        var dismiss: (() -> Unit)? = null
        try {
            combine(current, inFront, ::Pair).collect { (question, front) ->
                if (question?.id != noticed) {
                    dismiss?.invoke()
                    dismiss = null
                    noticed = null
                }
                if (question != null && !front && noticed == null) {
                    noticed = question.id
                    dismiss = post(question, current)
                }
            }
        } finally {
            dismiss?.invoke()
        }
    }

    private fun post(question: AppQuestion, current: StateFlow<AppQuestion?>): (() -> Unit)? {
        notifier.prepare()
        // A click on a notice that stayed behind opens nothing.
        val open = { if (current.value?.id == question.id) showQuestion() }
        if (question.destructive) return notifier.show(Notice(question.title, ANSWER_IN_APP, onClick = open))
        return notifier.ask(Notice(question.title, question.text, onClick = open)) { allowed ->
            answer(question.id, if (allowed) AgentAnswer.Allowed else AgentAnswer.Denied)
        }
    }

    companion object {
        const val ANSWER_IN_APP = "Answer in Scrcpy Vwr. Click to open the question."
    }
}
