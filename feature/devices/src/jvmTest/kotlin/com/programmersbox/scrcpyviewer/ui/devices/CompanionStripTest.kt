package com.programmersbox.scrcpyviewer.ui.devices

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.capture.CompanionEdition
import com.programmersbox.scrcpyviewer.capture.CompanionStatus
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.devices.info.DeviceInfoPane
import com.programmersbox.scrcpyviewer.ui.devices.info.DeviceInfoUiState
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The companion line at the top of the Devices Info tab: its status and Install, Update or Reinstall. */
@OptIn(ExperimentalComposeUiApi::class)
class CompanionStripTest {
    private fun info(status: CompanionStatus) =
        CompanionInfo(CompanionEdition.PhoneTablet, KindWord.Phone, CompanionEdition.PhoneTablet, status)

    @Test
    fun stripSaysWhatCanBeDone() {
        assertEquals(
            CompanionStripModel("Up to date · Phone & tablet", "Reinstall", CompanionEdition.PhoneTablet),
            companionStrip(CompanionCardState.Installed(info(CompanionStatus.Current), RemoteRow.Available)),
        )
        assertEquals(
            CompanionStripModel("Older than this Scrcpy Vwr", "Update", CompanionEdition.PhoneTablet),
            companionStrip(CompanionCardState.Installed(info(CompanionStatus.Outdated), RemoteRow.Available)),
        )
        assertEquals(
            CompanionStripModel("Newer than this Scrcpy Vwr: update Scrcpy Vwr", null, null),
            companionStrip(CompanionCardState.Installed(info(CompanionStatus.Newer), RemoteRow.Available)),
        )
        assertEquals(
            CompanionStripModel("Not installed", "Install", CompanionEdition.Wear),
            companionStrip(CompanionCardState.NotInstalled(CompanionEdition.Wear, KindWord.Watch)),
        )
        assertEquals(
            CompanionStripModel("Installing…", null, null),
            companionStrip(CompanionCardState.Installing(CompanionEdition.Wear, KindWord.Watch)),
        )
        assertNull(companionStrip(CompanionCardState.Loading))
        assertNull(companionStrip(null))
    }

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(n: SemanticsNode) {
            out += n
            n.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    @Test
    fun infoTabStripReinstalls() = onEdt {
        val installs = mutableListOf<CompanionEdition>()
        val state = CompanionCardState.Installed(info(CompanionStatus.Current), RemoteRow.Available)
        val d = SceneDriver(ImageComposeScene(700, 700, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                Surface {
                    Box(Modifier.width(700.dp)) {
                        DeviceInfoPane(
                            DeviceInfoUiState(serial = "R5CX12GDWPZ"), onRetry = {}, reduceMotion = true,
                            header = { CompanionStrip(state, onInstall = { installs += it }, motion = false) },
                        )
                    }
                }
            }
        })
        try {
            d.frames(30)
            assertTrue(d.nodes().any { "Up to date · Phone & tablet" in it.texts() }, "status shows")
            fun SemanticsNode.has(): Boolean = "Reinstall" in texts() || children.any { it.has() }
            val button = assertNotNull(d.nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.has() }, "no Reinstall")
            button.config[SemanticsActions.OnClick].action?.invoke()
            assertEquals(listOf(CompanionEdition.PhoneTablet), installs)
        } finally {
            d.scene.close()
        }
    }

    @Test
    fun stripFitsEveryWidth() {
        // The Info pane at window widths 360, 520, 700 and 1000 (minus the 60 dp rail and the pane's 36 dp padding).
        for (window in listOf(360, 520, 700, 1000)) onEdt {
            val pane = window - 60 - 36
            val state = CompanionCardState.Installed(info(CompanionStatus.Outdated), RemoteRow.Available)
            val d = SceneDriver(ImageComposeScene(pane, 700, Density(1f)) {
                ScrcpyViewerTheme(ThemeMode.Light) {
                    Surface {
                        Box(Modifier.width(pane.dp)) {
                            DeviceInfoPane(
                                DeviceInfoUiState(serial = "R5CX12GDWPZ"), onRetry = {}, reduceMotion = true,
                                header = { CompanionStrip(state, onInstall = {}, motion = false) },
                            )
                        }
                    }
                }
            })
            try {
                d.frames(30)
                val placed = d.nodes().filter { it.layoutInfo.isPlaced }
                fun SemanticsNode.has(): Boolean = "Update" in texts() || children.any { it.has() }
                val button = assertNotNull(placed.lastOrNull { SemanticsActions.OnClick in it.config && it.has() }, "Update at $window")
                assertTrue(button.boundsInRoot.left >= 0f && button.boundsInRoot.right <= pane + 0.5f, "Update inside $pane at $window: ${button.boundsInRoot}")
                val stripTexts = setOf("Companion", "Older than this Scrcpy Vwr", "Update")
                val squeezed = placed.filter { n -> n.size.width in 1..39 && n.texts().any { it in stripTexts } }
                assertTrue(squeezed.isEmpty(), "squeezed text at $window: ${squeezed.map { it.texts() }}")
            } finally {
                d.scene.close()
            }
        }
    }
}
