package com.programmersbox.scrcpyviewer.ui.runmany

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import com.programmersbox.scrcpyviewer.actions.RunOnceAction
import com.programmersbox.scrcpyviewer.actions.ToggleAction
import com.programmersbox.scrcpyviewer.runmany.Fix
import com.programmersbox.scrcpyviewer.runmany.PhoneRun
import com.programmersbox.scrcpyviewer.runmany.PhoneStatus
import com.programmersbox.scrcpyviewer.runmany.Progress
import com.programmersbox.scrcpyviewer.runmany.RunOrder
import com.programmersbox.scrcpyviewer.runmany.RunState
import com.programmersbox.scrcpyviewer.runmany.RunTask
import com.programmersbox.scrcpyviewer.runmany.actionTiles
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.navigation.RunMode
import com.programmersbox.scrcpyviewer.ui.renderToPng
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.nio.file.Paths
import kotlin.test.Test

/** The Run on many screen at 360, 520, 700 and 1000 dp (into build/screenshots/runmany). Runs with -Pscreenshots. */
class RunManyScreenshotTest {
    private val outDir = Paths.get(System.getProperty("user.dir")).resolve("build/screenshots/runmany")
    private val widths = listOf(360, 520, 700, 1000)

    private fun shot(name: String, state: RunManyUiState, only: List<Int> = widths, mode: ThemeMode = ThemeMode.Light, height: Int = 720) {
        for (w in only) {
            renderToPng(w, height, outDir.resolve("$name-$w.png"), settleMillis = 1_500) {
                ScrcpyViewerTheme(mode) {
                    CompositionLocalProvider(LocalReduceMotion provides true) {
                        Surface(Modifier.fillMaxSize()) { RunManyScreen(state, {}) }
                    }
                }
            }
        }
    }

    private fun running(state: RunManyUiState): RunState {
        val statuses = listOf(
            PhoneStatus.Ok,
            PhoneStatus.Failed("error: device offline"),
            PhoneStatus.Running(),
            PhoneStatus.ExitNonZero(1),
        )
        val phones = state.phones.mapIndexed { i, p ->
            PhoneRun(p.key, p.primary.serial, p.primary.info!!.model, statuses[i % 4], listOf("15"), dropped = false, millis = 40)
        }
        return RunState(1, RunTask.Shell("getprop ro.build.version.release"), "adb shell getprop ro.build.version.release", RunOrder.AllAtOnce, phones)
    }

    @Test
    fun idle() = shot("idle", pickedState())

    @Test
    fun runningShell() {
        val s = pickedState().copy(shellText = "getprop ro.build.version.release")
        shot("run", s.copy(run = running(s)))
        shot("run-dark", s.copy(run = running(s)), listOf(1000), ThemeMode.Dark)
    }

    @Test
    fun phoneTab() {
        val s = pickedState()
        val run = running(s).let { r ->
            r.copy(
                task = RunTask.Install(emptyList(), emptySet(), false), label = "adb install -r app.apk",
                phones = r.phones.mapIndexed { i, p ->
                    if (i == 1) p.copy(status = PhoneStatus.Failed("INSTALL_FAILED_VERSION_DOWNGRADE", Fix.Downgrade), lines = listOf("Performing Streamed Install", "adb: failed to install app.apk: Failure [INSTALL_FAILED_VERSION_DOWNGRADE]"))
                    else if (i == 2) p.copy(status = PhoneStatus.Running(Progress(12_300_000, 46_000_000)))
                    else p
                },
            )
        }
        shot("phone", s.copy(mode = RunMode.Install, run = run, focus = s.phones[1].key), listOf(360, 1000))
    }

    @Test
    fun riskyAndConfirm() {
        val s = pickedState().copy(shellText = "rm -rf /sdcard/Download/old")
        shot("risky", s, listOf(360, 1000))
        shot("confirm", s.copy(confirm = Confirm.Risky("adb shell rm -rf /sdcard/Download/old", s.phones.map { it.primary.info!!.model })), listOf(360, 1000))
    }

    @Test
    fun quickActions() {
        val many = (1..24).map { RunOnceAction("a$it", "Action number $it", icon = "play_arrow", command = "echo $it") } +
            ToggleAction("t", "Stay awake", icon = "battery_full", on = "svc power stayon true", off = "svc power stayon false")
        val s = pickedState(24).copy(mode = RunMode.Action, tiles = actionTiles(many), tileId = "t")
        shot("actions", s, listOf(360, 700, 1000))
        // The window's minimum height: the console keeps 150 dp, the card's body scrolls.
        shot("actions-short", s, listOf(360), height = 480)
    }

    @Test
    fun installAndPush() {
        shot("install", pickedState().copy(mode = RunMode.Install), listOf(360, 1000))
        shot("push", pickedState().copy(mode = RunMode.Push, pushTarget = "/sdcard/Download/"), listOf(360, 1000))
    }

    @Test
    fun longFooter() {
        val all = pickedState(25)
        val s = all.copy(picks = all.picks - all.phones.last().key, mode = RunMode.Install, apks = listOf(Paths.get("app.apk")))
        shot("footer", s, listOf(454, 484, 1084))
    }

    @Test
    fun phonesMenu() {
        // The menu opens on a click, which a still render can't do: the chip and filtered list column are shown instead.
        shot("filtered", pickedState(25).copy(linkFilter = setOf(Connection.Usb)), listOf(1000))
    }
}
