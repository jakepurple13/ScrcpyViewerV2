package com.programmersbox.scrcpyviewer.ui.devices

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.programmersbox.scrcpyviewer.capture.CompanionEdition
import com.programmersbox.scrcpyviewer.capture.CompanionStatus
import com.programmersbox.scrcpyviewer.remote.SetupProgress
import com.programmersbox.scrcpyviewer.remote.SetupStep
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The Simple view's Scrcpy Vwr Companion card, state by state (spec 5.2, 5.3; mockup "Desktop"). */
@OptIn(ExperimentalComposeUiApi::class)
class CompanionCardTest {
    private val phone = CompanionInfo(CompanionEdition.PhoneTablet, KindWord.Phone, CompanionEdition.PhoneTablet, CompanionStatus.Current)
    private val watch = CompanionInfo(CompanionEdition.Wear, KindWord.Watch, CompanionEdition.Wear, CompanionStatus.Current)

    private class Calls {
        val installs = mutableListOf<CompanionEdition>()
        var setUp = 0
        var retry = 0
        var off = 0
        var on = 0
        var recheck = 0
    }

    private fun SceneDriver.all(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) {
            out += n
            n.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out
    }

    private fun SceneDriver.texts() = all().flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
    private fun SceneDriver.described(label: String) =
        all().filter { n -> n.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true }

    /** The clickable node holding [label] (itself or a child). */
    private fun SceneDriver.clickable(label: String): SemanticsNode = all().first { n ->
        SemanticsActions.OnClick in n.config && (n.has(label))
    }

    private fun SemanticsNode.has(label: String): Boolean =
        config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label } ||
            config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it == label } ||
            children.any { it.has(label) }

    private fun SceneDriver.click(label: String) {
        clickable(label).config[SemanticsActions.OnClick].action?.invoke()
        frames(10)
    }

    private fun SemanticsNode.enabled() = SemanticsProperties.Disabled !in config

    private fun scene(state: () -> CompanionCardState, calls: Calls = Calls(), motion: Boolean = false, width: Int = 460) =
        SceneDriver(ImageComposeScene(width, 900, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    Column {
                        CompanionCard(
                            state(),
                            onInstall = { calls.installs += it },
                            onSetUp = { calls.setUp++ },
                            onRetry = { calls.retry++ },
                            onTurnOff = { calls.off++ },
                            onTurnOn = { calls.on++ },
                            onRecheck = { calls.recheck++ },
                            motion = motion,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        })

    private fun <T> SceneDriver.use(block: SceneDriver.() -> T): T = try {
        frames(20)
        block()
    } finally {
        scene.close()
    }

    @Test
    fun notInstalledShowsDetectedEdition() = onEdt {
        val calls = Calls()
        scene({ CompanionCardState.NotInstalled(CompanionEdition.Wear, KindWord.Watch) }, calls).use {
            assertTrue("Install companion app (Wear OS)" in texts(), "${texts()}")
            assertTrue(texts().any { it.startsWith("A small app for this watch.") }, "${texts()}")
            click("Choose which companion to install")
            assertTrue("DETECTED: WATCH (WEAR OS)" in texts(), "${texts()}")
            assertTrue("For a watch without Wear OS, or one set up like a phone." in texts(), "${texts()}")
            click("Install the phone & tablet version")
            assertEquals(listOf(CompanionEdition.PhoneTablet), calls.installs)
        }
    }

    @Test
    fun mainPartInstallsDetected() = onEdt {
        val calls = Calls()
        scene({ CompanionCardState.NotInstalled(CompanionEdition.PhoneTablet, KindWord.Tablet) }, calls).use {
            click("Install companion app")
            assertEquals(listOf(CompanionEdition.PhoneTablet), calls.installs)
        }
    }

    @Test
    fun installedShowsEditionChipAndRows() = onEdt {
        scene({ CompanionCardState.Installed(watch, RemoteRow.Available) }).use {
            val t = texts()
            assertTrue("Installed · Wear OS" in t, "$t")
            assertTrue("Set up remote access" in t, "$t")
            assertTrue(clickable("Set up remote access").enabled())
        }
        scene({ CompanionCardState.Installed(phone, RemoteRow.Available) }).use {
            assertTrue("Ready. Start it from the mirror window's Network tab." in texts(), "${texts()}")
        }
    }

    @Test
    fun currentCompanionCanBeReinstalled() = onEdt {
        // A fresh Scrcpy Vwr build can carry a new companion with the same version: Reinstall pushes it anyway.
        val calls = Calls()
        scene({ CompanionCardState.Installed(watch, RemoteRow.Available) }, calls).use {
            click("Reinstall companion app")
            assertEquals(listOf(CompanionEdition.Wear), calls.installs)
        }
        scene({ CompanionCardState.Installed(phone.copy(status = CompanionStatus.Outdated), RemoteRow.Available) }).use {
            assertFalse("Reinstall companion app" in texts(), "Outdated shows Update instead: ${texts()}")
        }
        scene({ CompanionCardState.Installed(phone.copy(status = CompanionStatus.Newer), RemoteRow.Available) }).use {
            assertFalse("Reinstall companion app" in texts(), "a newer one can't be replaced with an older one: ${texts()}")
        }
    }

    @Test
    fun setUpNeedsCurrentCompanion() = onEdt {
        scene({ CompanionCardState.Installed(phone.copy(status = CompanionStatus.Outdated), RemoteRow.Available) }).use {
            assertTrue("Update companion app" in texts(), "${texts()}")
            assertFalse(clickable("Set up remote access").enabled())
        }
    }

    @Test
    fun stepsShowCheckMarks() = onEdt {
        scene({ CompanionCardState.Installed(phone, RemoteRow.SettingUp(SetupProgress.Running(SetupStep.Testing, false))) }).use {
            val t = texts()
            assertTrue("Turning on wireless debugging" in t, "$t")
            assertTrue("Linking to this computer (the cable proves it's yours, so no code)" in t, "$t")
            assertTrue("Testing the connection" in t, "$t")
            assertEquals(2, described("Done").size)
            assertEquals(1, described("In progress").size)
        }
    }

    @Test
    fun wirelessSetupSaysLinking() = onEdt {
        scene({ CompanionCardState.Installed(phone, RemoteRow.SettingUp(SetupProgress.Running(SetupStep.Linking, true))) }).use {
            assertTrue("Linking to this computer" in texts(), "${texts()}")
        }
    }

    @Test
    fun failedStepShowsTryAgain() = onEdt {
        val calls = Calls()
        val failed = SetupProgress.Failed(SetupStep.Linking, "The companion app didn't answer. Open it once on the phone, then try again.")
        scene({ CompanionCardState.Installed(phone, RemoteRow.SettingUp(failed)) }, calls).use {
            assertTrue(failed.message in texts(), "${texts()}")
            assertEquals(1, described("Failed").size)
            click("Try again")
            assertEquals(1, calls.retry)
        }
    }

    @Test
    fun onPluggedInSaysUnplug() = onEdt {
        val calls = Calls()
        scene({ CompanionCardState.Installed(phone, RemoteRow.On(unplugged = false)) }, calls).use {
            assertTrue("Remote access is on" in texts(), "${texts()}")
            assertTrue("You can unplug it now. It stays reachable over Wi-Fi or mobile data." in texts(), "${texts()}")
            click("Turn off remote access")
            assertEquals(1, calls.off)
        }
    }

    @Test
    fun onUnpluggedSaysInternet() = onEdt {
        scene({ CompanionCardState.Installed(watch, RemoteRow.On(unplugged = true)) }).use {
            assertTrue("Connected over the internet" in texts(), "${texts()}")
            assertTrue(
                "Mirroring uses the Remote (low data) preset. The watch shows a notification while you are connected." in texts(),
                "${texts()}",
            )
        }
    }

    @Test
    fun offShowsTurnOn() = onEdt {
        val calls = Calls()
        scene({ CompanionCardState.Installed(phone, RemoteRow.Off(canTurnOn = true)) }, calls).use {
            click("Turn on remote access")
            assertEquals(1, calls.on)
        }
        scene({ CompanionCardState.Installed(phone, RemoteRow.Off(canTurnOn = false)) }).use {
            assertFalse(clickable("Turn on remote access").enabled())
        }
    }

    @Test
    fun emulatorHasNoRemoteRow() = onEdt {
        scene({ CompanionCardState.Installed(phone, RemoteRow.None) }).use {
            assertFalse(texts().any { "Remote access" in it }, "${texts()}")
        }
    }

    /** The card's height each frame after it goes from [from] to [to] (by default, Installed to SettingUp). */
    private fun heights(
        motion: Boolean,
        from: CompanionCardState = CompanionCardState.Installed(phone, RemoteRow.Available),
        // A failed step (its reason and Try again) is clearly taller than the offer, whatever fonts the runner has;
        // a running step can come out the same height as the offer on CI.
        to: CompanionCardState = CompanionCardState.Installed(
            phone, RemoteRow.SettingUp(SetupProgress.Failed(SetupStep.Testing, "The companion app didn't answer.")),
        ),
    ): List<Float> {
        var state by mutableStateOf(from)
        return scene({ state }, motion = motion).use {
            val card = { described("Scrcpy Vwr Companion card").first().boundsInRoot.height }
            val before = card()
            state = to
            listOf(before) + (1..60).map { frame(); card() }
        }
    }

    private fun assertGlides(h: List<Float>) {
        val (from, to) = h.first() to h.last()
        assertTrue(to != from, "the height changes: $h")
        assertTrue(h.drop(1).any { it > minOf(from, to) + 0.5f && it < maxOf(from, to) - 0.5f }, "strictly between, then settled: $h")
    }

    @Test
    fun failedStepHeightAnimates() = onEdt {
        val running = CompanionCardState.Installed(phone, RemoteRow.SettingUp(SetupProgress.Running(SetupStep.Linking, false)))
        val failed = CompanionCardState.Installed(phone, RemoteRow.SettingUp(SetupProgress.Failed(SetupStep.Linking, "The companion app didn't answer.")))
        assertGlides(heights(motion = true, running, failed))
    }

    @Test
    fun updatedCompanionHeightAnimates() = onEdt {
        // Update runs through Installing; the card then grows into the installed rows. (Outdated to Current swaps the
        // Update line for the Reinstall line, so the height barely changes.)
        val installing = CompanionCardState.Installing(CompanionEdition.PhoneTablet, KindWord.Phone)
        assertGlides(heights(motion = true, installing, CompanionCardState.Installed(phone, RemoteRow.Available)))
    }

    @Test
    fun failedWirelessStepKeepsWirelessWording() = onEdt {
        val failed = SetupProgress.Failed(SetupStep.Testing, "relay unreachable", wireless = true)
        scene({ CompanionCardState.Installed(phone, RemoteRow.SettingUp(failed)) }).use {
            assertTrue("Linking to this computer" in texts(), "${texts()}")
            assertFalse(texts().any { "cable" in it }, "${texts()}")
        }
    }

    @Test
    fun unreadableOffersCheckAgain() = onEdt {
        val calls = Calls()
        scene({ CompanionCardState.Unreadable }, calls).use {
            assertTrue("Couldn't check the companion app on this device." in texts(), "${texts()}")
            assertFalse("Checking the companion app…" in texts(), "${texts()}")
            click("Check again")
            assertEquals(1, calls.recheck)
        }
    }

    @Test
    fun wearEditionSaysCaptureNeedsThePhoneEdition() = onEdt {
        scene({ CompanionCardState.Installed(watch, RemoteRow.None) }).use {
            assertTrue("Needs the phone & tablet edition. Install it from the mirror window's Network tab." in texts(), "${texts()}")
            assertFalse(texts().any { it.startsWith("Ready.") }, "${texts()}")
        }
    }

    @Test
    fun cardHeightAnimates() = onEdt {
        val h = heights(motion = true)
        val (from, to) = h.first() to h.last()
        assertTrue(to != from, "the height changes: $h")
        assertTrue(h.drop(1).any { it > minOf(from, to) + 0.5f && it < maxOf(from, to) - 0.5f }, "strictly between, then settled: $h")
        val snapped = heights(motion = false)
        assertEquals(snapped.last(), snapped[2], 0.5f, "lands at once without motion: $snapped")
    }
}
