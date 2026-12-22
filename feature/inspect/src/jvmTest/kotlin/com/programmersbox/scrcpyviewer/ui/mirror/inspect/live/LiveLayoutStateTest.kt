package com.programmersbox.scrcpyviewer.ui.mirror.inspect.live

import com.programmersbox.scrcpyviewer.inspect.live.CompanionLayoutStatus
import com.programmersbox.scrcpyviewer.inspect.live.LiveState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class LiveLayoutStateTest {
    private val fake = FakeLiveControl()

    private fun TestScope.state() = LiveLayoutState(fake, backgroundScope).also { runCurrent() }

    @Test
    fun makeItLiveOpensTheOfferWhenTheCompanionIsReady() = runTest {
        val s = state()
        s.openSheet()
        runCurrent()
        assertEquals(LiveSheet.Offer, s.sheet.value)
    }

    @Test
    fun missingAndOutdatedCompanionsGetTheirSheet() = runTest {
        val s = state()
        fake.companion = CompanionLayoutStatus.Missing
        s.openSheet(); runCurrent()
        assertEquals(LiveSheet.NeedsCompanion(outdated = false), s.sheet.value)
        fake.companion = CompanionLayoutStatus.Outdated
        s.openSheet(); runCurrent()
        assertEquals(LiveSheet.NeedsCompanion(outdated = true), s.sheet.value)
    }

    @Test
    fun turnOnGoesLiveAndClosesTheSheet() = runTest {
        val s = state()
        s.openSheet(); runCurrent()
        val gate = CompletableDeferred<Unit>().also { fake.turnOnGate = it }
        s.turnOn(); runCurrent()
        assertEquals(LiveBusy.TurningOn, s.busy.value)
        gate.complete(Unit); runCurrent()
        assertNull(s.sheet.value)
        assertNull(s.busy.value)
    }

    @Test
    fun turnOnTwiceRunsOnce() = runTest {
        val s = state()
        fake.turnOnGate = CompletableDeferred()
        s.turnOn(); s.turnOn(); runCurrent()
        assertEquals(1, fake.turnOns)
    }

    @Test
    fun blockedShowsTheBlockedSheet() = runTest {
        val s = state()
        fake.turnOnResult = LiveState.Blocked
        s.openSheet(); runCurrent()
        s.turnOn(); runCurrent()
        assertEquals(LiveSheet.Blocked, s.sheet.value)
        assertNull(s.busy.value)
    }

    @Test
    fun installThenTurnOn() = runTest {
        val s = state()
        fake.companion = CompanionLayoutStatus.Missing
        val gate = CompletableDeferred<Unit>().also { fake.installGate = it }
        s.openSheet(); runCurrent()
        s.installAndTurnOn(); runCurrent()
        assertEquals(LiveBusy.Installing, s.busy.value)
        gate.complete(Unit); runCurrent()
        assertEquals(1, fake.turnOns)

        val outdated = FakeLiveControl().apply { companion = CompanionLayoutStatus.Outdated; installGate = CompletableDeferred() }
        val s2 = LiveLayoutState(outdated, backgroundScope); runCurrent()
        s2.openSheet(); runCurrent()
        s2.installAndTurnOn(); runCurrent()
        assertEquals(LiveBusy.Updating, s2.busy.value)
    }

    @Test
    fun installFailureKeepsTheSheetWithTheNote() = runTest {
        val s = state()
        fake.companion = CompanionLayoutStatus.Missing
        fake.installResult = false
        s.openSheet(); runCurrent()
        s.installAndTurnOn(); runCurrent()
        assertEquals(LiveSheet.NeedsCompanion(outdated = false, installFailed = true), s.sheet.value)
        assertEquals(0, fake.turnOns)
        assertNull(s.busy.value)
    }

    @Test
    fun waitingPollsEverySecondUntilOn() = runTest {
        val s = state()
        s.openSettingsAndWait(); runCurrent()
        assertEquals(1, fake.settingsOpened)
        assertEquals(LiveSheet.Waiting, s.sheet.value)
        assertEquals(LiveBusy.Waiting, s.busy.value)
        advanceTimeBy(2_500)
        assertEquals(2, fake.probes)
        fake.onAtProbe = 3
        advanceTimeBy(1_000); runCurrent()
        assertNull(s.sheet.value)
        assertNull(s.busy.value)
    }

    @Test
    fun waitingStopsWhenThePhoneLeaves() = runTest {
        val s = state()
        s.openSettingsAndWait(); runCurrent()
        advanceTimeBy(1_500)
        fake.present.value = false
        runCurrent()
        val before = fake.probes
        advanceTimeBy(5_000)
        assertEquals(before, fake.probes, "no polling a phone that left")
        assertEquals(LiveSheet.NoAnswer, s.sheet.value)
        assertNull(s.busy.value)
    }

    @Test
    fun anotherWindowsTurnOnShowsBusyHere() = runTest {
        val s = state()
        fake.state.value = com.programmersbox.scrcpyviewer.inspect.live.LiveState.TurningOn
        runCurrent()
        assertEquals(LiveBusy.TurningOn, s.busy.value)
        fake.state.value = com.programmersbox.scrcpyviewer.inspect.live.LiveState.On(null, 0)
        runCurrent()
        assertNull(s.busy.value)
    }

    @Test
    fun cancelStopsTheWaitingPoll() = runTest {
        val s = state()
        s.openSettingsAndWait(); runCurrent()
        advanceTimeBy(1_500)
        val before = fake.probes
        s.closeSheet()
        advanceTimeBy(5_000)
        assertEquals(before, fake.probes)
        assertNull(s.busy.value)
    }

    @Test
    fun waitingGivesUpAfterTwoMinutes() = runTest {
        val s = state()
        s.openSettingsAndWait(); runCurrent()
        advanceTimeBy(LIVE_WAIT_LIMIT_MS + 1_500)
        assertIs<LiveSheet.NoAnswer>(s.sheet.value)
        assertNull(s.busy.value)
        val before = fake.probes
        advanceTimeBy(5_000)
        assertEquals(before, fake.probes)
    }

    @Test
    fun stateOffWhileMenuOpenClosesTheMenu() = runTest {
        fake.state.value = LiveState.On(12, 3)
        val s = state()
        s.menuOpen.value = true
        fake.state.value = LiveState.Off; runCurrent()
        assertFalse(s.menuOpen.value)
    }

    @Test
    fun probeOnStartFindsAServiceTurnedOnOnThePhone() = runTest {
        val s = state()
        fake.probeSoonFinds = true
        s.onShown(); runCurrent()
        assertEquals(1, fake.probeSoons)
        assertIs<LiveState.On>(fake.state.value)
    }

    @Test
    fun hintShowsOnceForAnAnimatingFailure() = runTest {
        val s = state()
        s.onSnapshotFailed("null root node"); runCurrent()
        assertFalse(s.hintShown.value)
        s.onSnapshotFailed("ERROR: could not get idle state."); runCurrent()
        assertTrue(s.hintShown.value)
        fake.state.value = LiveState.On(null, 0); runCurrent()
        assertFalse(s.hintShown.value, "not while live")
        fake.state.value = LiveState.Off; runCurrent()
        assertTrue(s.hintShown.value)
        s.dismissHint(); runCurrent()
        assertFalse(s.hintShown.value)
        assertTrue(fake.hintDismissed.value)
    }

    @Test
    fun seeWhatItDoesDismissesAndOpensTheSheet() = runTest {
        val s = state()
        s.onSnapshotFailed("could not get idle state"); runCurrent()
        s.seeWhatItDoes(); runCurrent()
        assertTrue(fake.hintDismissed.value)
        assertEquals(LiveSheet.Offer, s.sheet.value)
    }

    @Test
    fun reachingOnElsewhereDoesNotCancelATurnOn() = runTest {
        val s = state()
        val gate = CompletableDeferred<Unit>().also { fake.turnOnGate = it }
        s.turnOn(); runCurrent()
        fake.state.value = LiveState.On(null, 0); runCurrent() // another window connected
        assertFalse(fake.turnOnCancelled, "cancelling a turn on marks the phone Off in LiveLayout")
        gate.complete(Unit); runCurrent()
        assertNull(s.busy.value)
        assertNull(s.sheet.value)
    }

    @Test
    fun adbFailuresStayInsideTheState() = runTest {
        fake.failing = setOf("turnOff", "openSettings", "status", "install")
        fake.state.value = LiveState.On(1, 1)
        val s = state()
        s.turnOff(); runCurrent()
        fake.state.value = LiveState.Off; runCurrent()
        s.openSheet(); runCurrent()
        assertNull(s.sheet.value, "no card when the phone can't be asked")
        s.openSettingsAndWait(); runCurrent()
        assertNull(s.busy.value)
        fake.companion = CompanionLayoutStatus.Missing
        s.installAndTurnOn(); runCurrent()
        assertNull(s.busy.value)
        // backgroundScope fails the test on an uncaught exception, so reaching here is the check.
    }

    @Test
    fun closingTheCardDuringAnInstallKeepsItClosed() = runTest {
        val s = state()
        fake.companion = CompanionLayoutStatus.Missing
        fake.installResult = false
        val gate = CompletableDeferred<Unit>().also { fake.installGate = it }
        s.openSheet(); runCurrent()
        s.installAndTurnOn(); runCurrent()
        s.closeSheet(); runCurrent()
        gate.complete(Unit); runCurrent()
        assertNull(s.sheet.value, "the card the user closed doesn't come back")
        assertNull(s.busy.value)
    }

    @Test
    fun ageTextRules() {
        assertEquals("just now", ageText(400))
        assertEquals("1.4 s ago", ageText(1_400))
        assertEquals("12 s ago", ageText(12_300))
        assertEquals("3 min ago", ageText(185_000))
    }
}
