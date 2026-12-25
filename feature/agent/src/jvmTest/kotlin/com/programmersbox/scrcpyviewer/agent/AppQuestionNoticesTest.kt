package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.ui.mirror.network.AgentAnswer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** When a question in the main window also goes to the system's notifications, and what that notice can do. */
class AppQuestionNoticesTest {
    private class FakeNotifier : Notifier {
        val notices = mutableListOf<Notice>()
        val dismissed = mutableListOf<Notice>()
        var prepared = 0

        override fun prepare() {
            prepared++
        }

        override fun show(notice: Notice): (() -> Unit) {
            notices += notice
            return { if (notice !in dismissed) dismissed += notice }
        }

        fun press(label: String) = notices.last().buttons.single { it.label == label }.onClick()
    }

    private val notifier = FakeNotifier()
    private val answers = mutableListOf<Pair<Long, AgentAnswer>>()
    private var opened = 0
    private val current = MutableStateFlow<AppQuestion?>(null)
    private val notices = AppQuestionNotices(notifier, { id, a -> answers += id to a }, { opened++ })

    private val create = createQuestion("claude-code", "Pixel 9", 0, null).copy(id = 1)
    private val start = runQuestion("claude-code", "Pixel 9", start = true).copy(id = 2)
    private val delete = deleteQuestion("claude-code", "Pixel 9").copy(id = 3)

    private fun following(block: TestScope.() -> Unit) = runTest {
        backgroundScope.launch { notices.follow(current) }
        block()
    }

    private fun TestScope.ask(q: AppQuestion?) {
        current.value = q
        runCurrent()
    }

    private fun TestScope.front(front: Boolean) {
        notices.setInFront(front)
        runCurrent()
    }

    @Test
    fun nothingWhileTheMainWindowIsInFront() = following {
        front(true)
        ask(create)
        ask(null)
        assertEquals(emptyList(), notifier.notices)
        assertEquals(0, opened)
    }

    @Test
    fun aQuestionBehindAnotherAppCanBeAnsweredOnItsNotice() = following {
        for ((question, label, answer) in listOf(
            Triple(create, "Allow", AgentAnswer.Allowed),
            Triple(start, "Don't allow", AgentAnswer.Denied),
        )) {
            ask(question)
            val notice = notifier.notices.last()
            assertEquals(question.title, notice.title)
            assertEquals(question.text, notice.message)
            assertEquals(listOf("Don't allow", "Allow"), notice.buttons.map { it.label })
            notifier.press(label)
            assertEquals(question.id to answer, answers.last())
            ask(null)
            assertEquals(notice, notifier.dismissed.last())
        }
        assertEquals(0, opened, "nothing comes to the front by itself")
        assertEquals(2, notifier.prepared.coerceAtMost(2))
    }

    @Test
    fun aDeleteCanOnlyBeAnsweredInTheApp() = following {
        ask(delete)
        val notice = notifier.notices.single()
        assertEquals("Let Claude Code delete Pixel 9?", notice.title)
        assertEquals("Answer in Scrcpy Vwr. Click to open the question.", notice.message)
        assertEquals(emptyList(), notice.buttons)
        notice.onClick()
        assertEquals(1, opened)
        assertEquals(emptyList(), answers)
    }

    @Test
    fun theBodyOpensTheQuestionAndAnOldOneDoesNothing() = following {
        ask(create)
        val notice = notifier.notices.single()
        notice.onClick()
        assertEquals(1, opened)
        ask(start)
        assertEquals(listOf(notice), notifier.dismissed, "gone once the next question takes its place")
        notice.onClick()
        assertEquals(1, opened)
    }

    @Test
    fun comesWhenTheWindowStopsBeingInFrontAndOnlyOnce() = following {
        front(true)
        ask(create)
        front(false)
        front(true)
        front(false)
        assertEquals(1, notifier.notices.size)
        assertEquals(emptyList(), notifier.dismissed, "it stays until the question is over")
        ask(null)
        assertEquals(notifier.notices, notifier.dismissed)
    }
}
