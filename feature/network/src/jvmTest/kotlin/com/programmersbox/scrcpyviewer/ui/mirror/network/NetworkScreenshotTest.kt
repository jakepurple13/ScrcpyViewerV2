package com.programmersbox.scrcpyviewer.ui.mirror.network

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.capture.CompanionStatus
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.rememberListDetailPanes
import com.programmersbox.scrcpyviewer.ui.renderToPng
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import java.nio.file.Paths
import kotlinx.coroutines.launch
import kotlin.test.Test

/**
 * The Network tab's states at 360, 520, 700 and 1000 dp (into build/screenshots/network): setup, the list, and a
 * request's Headers, JSON Preview and websocket Messages, plus the 1000 dp list in dark. Runs with -Pscreenshots.
 */
class NetworkScreenshotTest {
    private val outDir = Paths.get(System.getProperty("user.dir")).resolve("build/screenshots/network")
    private val widths = listOf(360, 520, 700, 1000)
    private val height = 720

    private fun shot(name: String, width: Int, mode: ThemeMode = ThemeMode.Light, content: @Composable () -> Unit) {
        renderToPng(width, height, outDir.resolve("$name-$width.png"), settleMillis = 1_500) {
            val info = object : WindowInfo {
                override val isWindowFocused = true
                override val containerSize get() = IntSize(width, height)
            }
            ScrcpyViewerTheme(mode) {
                CompositionLocalProvider(LocalReduceMotion provides true, LocalWindowInfo provides info) {
                    Surface(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize()) { content() } }
                }
            }
        }
    }

    private fun detail(name: String, id: Long, tab: DetailTab, mode: ThemeMode = ThemeMode.Light, only: List<Int> = widths) {
        for (w in only) {
            val r = NetRig().watching()
            try {
                r.controller.sheet.selected = id
                r.controller.sheet.detailTab = tab
                shot(name, w, mode) {
                    val panes = rememberListDetailPanes().also { it.pushed = true }
                    NetworkPanel(r.controller, r.controller.sheet, w.dp, motion = false, inWindow = false, panes = panes)
                }
            } finally {
                r.close()
            }
        }
    }

    @Test
    fun `setup states`() {
        for (w in widths) {
            for ((name, status) in listOf("setup-missing" to CompanionStatus.Missing, "setup-ready" to CompanionStatus.Current)) {
                val r = NetRig(status)
                try {
                    r.controller.refreshCompanion()
                    r.advance()
                    shot(name, w) { NetworkSheetTab(r.controller, w.dp, motion = false) }
                } finally {
                    r.close()
                }
            }
        }
    }

    @Test
    fun `all apps list`() {
        for (w in widths) {
            for ((name, filter) in listOf("all-apps" to emptySet(), "all-apps-filtered" to setOf(CHROME.packageName, NOTES.packageName))) {
                val r = NetRig().watching()
                try {
                    r.controller.requestMode(com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode.All)
                    r.controller.confirmWholePhone()
                    r.advance()
                    r.capture.onExchange(exchange(20, 10_002, url = "https://news.example.com/item?id=1"))
                    r.capture.onExchange(exchange(21, -1, url = "udp://224.0.0.251:5353", kind = com.programmersbox.scrcpyviewer.capture.Kind.Udp, status = null))
                    r.advance()
                    r.controller.sheet.appFilter = filter
                    shot(name, w) { NetworkSheetTab(r.controller, w.dp, motion = false) }
                } finally {
                    r.close()
                }
            }
        }
    }

    @Test
    fun `watching list`() {
        for (w in widths) {
            val r = NetRig().watching()
            try {
                r.capture.onExchange(sampleExchanges().first().copy(id = 50, uid = 10_002))
                r.advance()
                shot("list", w) { NetworkSheetTab(r.controller, w.dp, motion = false) }
            } finally {
                r.close()
            }
        }
        val r = NetRig().watching()
        try {
            shot("list-dark", 1000, ThemeMode.Dark) { NetworkSheetTab(r.controller, 1000.dp, motion = false) }
        } finally {
            r.close()
        }
    }

    @Test
    fun `network conditions`() {
        val nc = com.programmersbox.scrcpyviewer.capture.NetworkCondition
        for (w in widths) {
            val r = NetRig().watching()
            try {
                r.controller.setCondition(nc.of(com.programmersbox.scrcpyviewer.capture.ConditionPreset.Slow3G))
                r.advance()
                shot("conditions-strip", w) { NetworkSheetTab(r.controller, w.dp, motion = false) }
                val est = LoadEstimate("Notes", 600, 3_300)
                shot("conditions-picker", w) { ConditionsPicker(r.controller, true, est, motion = false) {} }
                r.controller.setCondition(nc.custom(250, 1000, 500, 2))
                shot("conditions-custom", w) { ConditionsPicker(r.controller, true, est, motion = false) {} }
                r.controller.setCondition(nc.of(com.programmersbox.scrcpyviewer.capture.ConditionPreset.Offline))
                shot("conditions-offline", w) { ConditionsPicker(r.controller, true, null, motion = false) {} }
                r.advance()
                shot("conditions-offline-strip", w) { NetworkSheetTab(r.controller, w.dp, motion = false) }
            } finally {
                r.close()
            }
        }
    }

    @Test
    fun `agent prompt, banner and chips`() {
        for (w in widths) {
            val r = NetRig().watching()
            try {
                r.scope.launch {
                    r.controller.setAgentApps("claude-code", linkedSetOf(MAPS.packageName, CHROME.packageName))
                    r.controller.setAgentApps("codex", setOf(CHROME.packageName))
                    r.controller.noteAgentCall("codex", "read requests")
                    r.controller.noteAgentCall("claude-code", "read requests")
                }
                r.advance()
                shot("agent-banner", w) { withWindowBanner(r, w) }
                val ask = r.scope.launch { r.controller.askAgentChange("Gemini CLI", "start watching", "com.example.shop") }
                r.advance()
                shot("agent-prompt", w) {
                    withWindowBanner(r, w)
                    AgentPromptDialog(r.controller)
                }
                ask.cancel()
                r.advance()
                r.scope.launch { r.controller.askAgentChange("Gemini CLI", NetConfirm.AgentControl.WHOLE_PHONE_VERB, null) }
                r.advance()
                shot("agent-prompt-whole-phone", w) {
                    withWindowBanner(r, w)
                    AgentPromptDialog(r.controller)
                }
            } finally {
                r.close()
            }
        }
        val r = NetRig().watching()
        try {
            r.scope.launch {
                r.controller.setAgentMode("claude-code", com.programmersbox.scrcpyviewer.capture.protocol.CaptureMode.All)
                r.controller.noteAgentCall("claude-code", "read requests")
            }
            r.advance()
            shot("agent-all", 1000) { withWindowBanner(r, 1000) }
        } finally {
            r.close()
        }
    }

    /** The Network tab over the mirror window's agent banner, as the window stacks them. */
    @Composable
    private fun withWindowBanner(r: NetRig, w: Int) {
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) { NetworkSheetTab(r.controller, w.dp, motion = false) }
            AgentWindowBanner(r.controller)
        }
    }

    @Test
    fun `own windows and the sheet's card`() {
        for (w in widths) {
            val r = NetRig().watching()
            try {
                val view = r.controller.popOut()
                view.selected = 1
                shot("window", w) {
                    val panes = rememberListDetailPanes().also { it.pushed = w < 840 }
                    androidx.compose.material3.Surface(Modifier.fillMaxSize()) {
                        NetworkPanel(r.controller, view, w.dp, motion = false, inWindow = true, panes = panes)
                    }
                }
            } finally {
                r.close()
            }
        }
        for ((name, count) in listOf("card-one" to 1, "card-two" to 2)) {
            for (w in listOf(360, 560)) {
                val r = NetRig().watching()
                try {
                    repeat(count) { r.controller.popOut() }
                    shot(name, w) { NetworkSheetTab(r.controller, w.dp, motion = false) }
                } finally {
                    r.close()
                }
            }
        }
    }

    @Test
    fun `request details`() {
        detail("detail-headers", 1, DetailTab.Headers)
        detail("detail-preview", 1, DetailTab.Preview)
        detail("detail-messages", 2, DetailTab.Messages)
        detail("detail-encrypted", 3, DetailTab.Overview, only = listOf(520, 1000))
        detail("detail-timing", 4, DetailTab.Timing, only = listOf(520, 1000))
        detail("detail-preview-dark", 1, DetailTab.Preview, ThemeMode.Dark, only = listOf(1000))
    }

    /** The full tunnel's detail views: the MQTT timeline, a DNS lookup, raw TCP bytes and a flow of no known app. */
    @Test
    fun `flow details`() {
        val context = BodyWork.context
        // The screenshot renders a few frames: work the payloads and bytes out at once.
        BodyWork.context = kotlinx.coroutines.Dispatchers.Unconfined
        try {
            val flows = listOf(
                Triple("detail-mqtt", NetworkFlowDetailTest.mqtt(), ThemeMode.Light),
                Triple("detail-dns", NetworkFlowDetailTest.dns(), ThemeMode.Light),
                Triple("detail-raw", NetworkFlowDetailTest.tcp(), ThemeMode.Light),
                Triple("detail-unknown", NetworkFlowDetailTest.unknownUdp(), ThemeMode.Light),
                Triple("detail-mqtt-dark", NetworkFlowDetailTest.mqtt(), ThemeMode.Dark),
            )
            for ((name, e, mode) in flows) for (w in widths) {
                if (mode == ThemeMode.Dark && w != 1000) continue
                val r = NetRig().watching(listOf(e))
                try {
                    r.controller.sheet.selected = e.id
                    shot(name, w, mode) {
                        val panes = rememberListDetailPanes().also { it.pushed = true }
                        NetworkPanel(r.controller, r.controller.sheet, w.dp, motion = false, inWindow = false, panes = panes)
                    }
                } finally {
                    r.close()
                }
            }
        } finally {
            BodyWork.context = context
        }
    }
}
