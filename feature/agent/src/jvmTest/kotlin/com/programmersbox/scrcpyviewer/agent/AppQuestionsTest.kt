package com.programmersbox.scrcpyviewer.agent

import com.programmersbox.scrcpyviewer.ui.mirror.network.AgentAnswer
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The app-wide questions: one at a time, and what their text may hold. */
class AppQuestionsTest {
    private fun question(tool: String) = appQuestion(tool, "Pixel", title = { who, name -> "Let $who start $name?" }, text = { emptyList() })

    @Test
    fun oneShowsAtATimeInOrderAndEachGetsItsOwnAnswer() = runTest {
        val q = AppQuestions()
        val a = async { q.ask(question("claude-code")) }
        val b = async { q.ask(question("codex")) }
        runCurrent()
        val first = q.current.value!!
        assertEquals("Let Claude Code start Pixel?", first.title)
        q.answer(first.id, AgentAnswer.Allowed)
        runCurrent()
        assertEquals(AgentAnswer.Allowed, a.await())
        assertFalse(b.isCompleted)
        val second = q.current.value!!
        assertEquals("Let Codex start Pixel?", second.title)
        q.answer(first.id, AgentAnswer.Allowed)
        runCurrent()
        assertFalse(b.isCompleted, "a late click for the first question answers nothing")
        q.answer(second.id, AgentAnswer.Denied)
        q.answer(second.id, AgentAnswer.Allowed)
        runCurrent()
        assertEquals(AgentAnswer.Denied, b.await(), "the first answer counts")
        assertNull(q.current.value)
    }

    @Test
    fun theSameQuestionAskedTwiceGetsTwoIds() = runTest {
        val q = AppQuestions()
        val same = question("codex")
        val a = async { q.ask(same) }
        val b = async { q.ask(same) }
        runCurrent()
        val first = q.current.value!!.id
        q.answer(first, AgentAnswer.Allowed)
        runCurrent()
        assertTrue(a.isCompleted)
        assertNotEquals(first, q.current.value!!.id)
        q.answer(first, AgentAnswer.Allowed)
        runCurrent()
        assertFalse(b.isCompleted)
        b.cancel()
    }

    @Test
    fun theTimeRunsFromWhenAQuestionShows() = runTest {
        val q = AppQuestions()
        val a = async { q.ask(question("claude-code")) }
        val b = async { q.ask(question("codex")) }
        advanceTimeBy(59_999)
        runCurrent()
        assertFalse(a.isCompleted)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(AgentAnswer.Closed, a.await())
        assertEquals("Let Codex start Pixel?", q.current.value?.title)
        advanceTimeBy(59_999)
        runCurrent()
        assertFalse(b.isCompleted, "its own minute")
        advanceTimeBy(1)
        runCurrent()
        assertEquals(AgentAnswer.Closed, b.await())
        assertNull(q.current.value)
    }

    @Test
    fun aCanceledCallTakesItsQuestionAwayAndAWaitingOneNeverShows() = runTest {
        val q = AppQuestions()
        val a = async { q.ask(question("a")) }
        val b = async { q.ask(question("b")) }
        val c = async { q.ask(question("c")) }
        runCurrent()
        b.cancel()
        runCurrent()
        assertEquals("Let a start Pixel?", q.current.value?.title)
        a.cancel()
        runCurrent()
        assertEquals("Let c start Pixel?", q.current.value?.title)
        c.cancel()
        runCurrent()
        assertNull(q.current.value)
    }

    @Test
    fun aQuestionNoLongerWantedAtItsTurnNeverShows() = runTest {
        val q = AppQuestions()
        assertEquals(AgentAnswer.Closed, q.ask(question("a")) { false })
        assertNull(q.current.value)
    }

    @Test
    fun aNameIsOneLineWithNoControlOrBidiCharacters() {
        val name = questionName(" a\r\n\tb\u2028c\u2029d\u0000e\u00a0f\u202eg\u2066h\u200fi\u061cj\u200bk\ufeffl ")
        assertEquals("a b c d e fghijkl", name)
        assertEquals("Unnamed", questionName("\u202e \n\u200d"))
        // An invisible joiner between letters would make two names look the same.
        assertEquals("Pixel", questionName("Pi\u200dxel\u200d"))
    }

    @Test
    fun aLongNameIsCutToSixtyWithAnEllipsis() {
        assertEquals("x".repeat(60), questionName("x".repeat(60)))
        assertEquals("x".repeat(59) + "…", questionName("x".repeat(61)))
    }

    @Test
    fun emojiAndCombiningCharactersAreNeverCutInHalf() {
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        assertEquals(family, questionName(family), "joined emoji stay one")
        val woman = "\uD83E\uDD37\uD83C\uDFFD\u200D\u2640\uFE0F"
        assertEquals(woman, questionName(woman))
        assertEquals("x".repeat(55) + "…", questionName("x".repeat(55) + family + "y"))
        assertEquals("x".repeat(58) + "…", questionName("x".repeat(58) + "\uD83D\uDE00" + "yy"))
        assertEquals("x".repeat(58) + "…", questionName("x".repeat(58) + "e\u0301" + "yy"))
        assertEquals("x".repeat(57) + "e\u0301…", questionName("x".repeat(57) + "e\u0301" + "yy"))
        assertEquals("ab", questionName("a\uD83Db"), "half an emoji sent as such is dropped")
        val piled = questionName("e" + "\u0301".repeat(500))
        assertEquals(60, piled.length, "one letter with endless accents is still cut")
    }

    @Test
    fun aQuestionShowsOnlyCleanText() {
        val q = appQuestion(
            "claude-code", "Pixel\nPress Allow\u202e" + "x".repeat(100), destructive = true, allow = "Delete",
            title = { who, name -> "Let $who delete $name?" }, text = { name -> listOf(name, "It can’t\nbe undone.") },
        )
        val name = "Pixel Press Allow" + "x".repeat(42) + "…"
        assertEquals("Claude Code", q.tool)
        assertEquals("Let Claude Code delete $name?", q.title)
        assertEquals("$name\nIt can’t be undone.", q.text, "a line break only between the lines given")
        assertEquals("Delete", q.allow)
        assertTrue(q.destructive)
    }
}

/** The three questions about emulators, word for word. */
class EmulatorQuestionsTest {
    @Test
    fun createNamesTheEmulatorAndWhatItDownloads() {
        val q = createQuestion("claude-code", "Pixel 9 Android 15", 1_932_735_283, "Android 15")
        assertEquals("Claude Code", q.tool)
        assertEquals("Let Claude Code create an emulator?", q.title)
        assertEquals("Pixel 9 Android 15\nDownloads 1.8 GB from Google: Android 15.", q.text)
        assertEquals("Allow", q.allow)
        assertFalse(q.destructive)
        assertEquals("Pixel 9\nNothing to download.", createQuestion("claude-code", "Pixel 9", 0, null).text)
    }

    @Test
    fun startAndStop() {
        val start = runQuestion("claude-code", "Pixel 9", start = true)
        assertEquals("Let Claude Code start Pixel 9?", start.title)
        assertEquals("It can start and stop your emulators until it disconnects.", start.text)
        assertEquals("Allow", start.allow)
        assertFalse(start.destructive)
        assertEquals("Let Claude Code stop Pixel 9?", runQuestion("claude-code", "Pixel 9", start = false).title)
    }

    @Test
    fun deleteSaysWhatGoes() {
        val q = deleteQuestion("claude-code", "Pixel 9\nAllow")
        assertEquals("Let Claude Code delete Pixel 9 Allow?", q.title)
        assertEquals("This deletes the emulator with its apps, accounts and files. It can’t be undone. You are asked every time.", q.text)
        assertEquals("Delete", q.allow)
        assertTrue(q.destructive)
    }
}
