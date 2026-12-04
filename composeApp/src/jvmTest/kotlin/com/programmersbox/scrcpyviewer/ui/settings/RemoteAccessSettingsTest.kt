package com.programmersbox.scrcpyviewer.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.remote.RelayCheckResult
import com.programmersbox.scrcpyviewer.remote.RelayConfig
import com.programmersbox.scrcpyviewer.state.Settings
import com.programmersbox.scrcpyviewer.ui.SceneDriver
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState
import com.programmersbox.scrcpyviewer.ui.onEdt
import com.programmersbox.scrcpyviewer.ui.theme.ScrcpyViewerTheme
import com.programmersbox.scrcpyviewer.ui.theme.ThemeMode
import com.programmersbox.scrcpyviewer.ui.update.UpdateUiState
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Settings › Remote access, the Relay group: Public / Custom, the check, its errors, and debug builds. */
class RemoteAccessSettingsTest {
    private val custom = RelayConfig.Custom(listOf("https://relay.example.com"))

    @Test
    fun `the copy reads as the plan says`() {
        assertEquals("Using the public relay. Linked devices reconnect.", relayToast(RelayConfig.Public))
        assertEquals("Using https://relay.example.com. Linked devices reconnect.", relayToast(custom))
        val category = settingsCategories.single { it.id == SettingsCategoryId.RemoteAccess }
        assertEquals("Remote access", category.title)
        val relay = category.entries.single { it.id == RELAY_ENTRY_ID }
        assertEquals("Relay", relay.title)
        assertEquals(
            "Helps a computer and a device find each other when they can't connect directly. Your screen and data stay end-to-end encrypted either way.",
            relay.description,
        )
    }

    @Test
    fun `search finds the relay`() {
        for (q in listOf("relay", "iroh", "remote")) {
            val hits = searchSettings(settingsCategories, q)
            assertTrue(hits.any { h -> h.category.id == SettingsCategoryId.RemoteAccess && h.entries.any { it.id == RELAY_ENTRY_ID } }, "\"$q\"")
        }
    }

    /** What the page did: the relays it saved, and the URLs it checked. */
    private class Calls {
        val saved = mutableListOf<RelayConfig>()
        val checked = mutableListOf<String>()
    }

    /**
     * The Remote access page at [width] dp with [settings] saved; [check] answers the relay check. [state] holds the
     * saved settings, so a save shows on the page as the real screen's would.
     */
    private fun page(
        settings: Settings = Settings(),
        debugBuild: Boolean = false,
        motion: Boolean = false,
        width: Int = 1000,
        snackbar: SnackbarHostState = SnackbarHostState(),
        calls: Calls = Calls(),
        check: suspend (String) -> RelayCheckResult = { RelayCheckResult.Ok },
        block: SceneDriver.() -> Unit,
    ) = onEdt {
        val info = object : WindowInfo {
            override val isWindowFocused = true
            override val containerSize get() = IntSize(width, 800)
        }
        var saved by mutableStateOf(settings)
        val actions = SettingsActions(
            onRemoteRelay = { calls.saved += it; saved = saved.copy(remoteRelay = it) },
            onCheckRelay = { calls.checked += it; check(it) },
        )
        val driver = SceneDriver(ImageComposeScene(width, 800, Density(1f)) {
            ScrcpyViewerTheme(ThemeMode.Light) {
                CompositionLocalProvider(
                    LocalReduceMotion provides !motion, LocalWindowInfo provides info, LocalSnackbarHostState provides snackbar,
                ) {
                    Surface {
                        Box(Modifier.width(width.dp).height(800.dp)) {
                            SettingsContent(
                                SettingsUiState(settings = saved, remote = RemoteSettingsUiState(debugBuild = debugBuild)), UpdateUiState(),
                                SettingsNav(selected = SettingsCategoryId.RemoteAccess), actions,
                            )
                        }
                    }
                }
            }
        })
        try {
            driver.frames(120)
            driver.block()
        } finally {
            driver.scene.close()
        }
    }

    private fun SceneDriver.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            if (!node.config.isClearingSemantics) node.children.forEach(::walk)
        }
        scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out.filter { it.layoutInfo.isPlaced }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.has(label: String): Boolean = label in texts() || children.any { it.has(label) }
    private fun SceneDriver.shows(label: String) = nodes().any { label in it.texts() && it.size.width > 0 && it.size.height > 0 }

    private fun SceneDriver.click(label: String) {
        val node = assertNotNull(nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.size.width > 0 && it.has(label) }, "no $label to click")
        node.config[SemanticsActions.OnClick].action?.invoke()
        frames(120)
    }

    /** The URL field: a text field below the Custom relay radio (the sidebar's search field is above it). */
    private fun SceneDriver.field(): SemanticsNode? {
        val radioTop = nodes().first { RELAY_CUSTOM in it.texts() }.boundsInRoot.top
        return nodes().firstOrNull { SemanticsActions.SetText in it.config && it.size.height > 0 && it.boundsInRoot.top > radioTop }
    }

    private fun SceneDriver.type(text: String) {
        val field = assertNotNull(field(), "the URL field")
        field.config[SemanticsActions.SetText].action?.invoke(AnnotatedString(text))
        frames(10)
    }

    private fun SceneDriver.radio(label: String) = assertNotNull(
        nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton && it.has(label) }, "radio $label",
    )

    private fun SemanticsNode.selected() = config.getOrNull(SemanticsProperties.Selected) == true

    @Test
    fun `the page shows the description, Public chosen, and no URL field`() = page {
        assertTrue(shows(REMOTE_ACCESS_DESCRIPTION), "the category line")
        assertTrue(shows("Free and shared. It can be slow at busy times."))
        assertTrue(shows("Your own iroh relay, or a paid one."))
        assertTrue(radio(RELAY_PUBLIC).selected())
        assertFalse(radio(RELAY_CUSTOM).selected())
        assertEquals(null, field(), "no URL field until Custom")
        assertFalse(shows(RELAY_DEBUG_NOTE))
    }

    @Test
    fun `Custom unfolds the URL row with a spring, then settles`() {
        var out = Triple(0f, 0f, 0f)
        page(motion = true) {
            fun bottom() = nodes().filter { it.texts().isNotEmpty() && it.boundsInRoot.left > 240f }.maxOf { it.boundsInRoot.bottom }
            val before = bottom()
            val node = radio(RELAY_CUSTOM)
            node.config[SemanticsActions.OnClick].action?.invoke()
            frames(6)
            val mid = bottom()
            frames(200)
            out = Triple(before, mid, bottom())
            assertTrue(radio(RELAY_CUSTOM).selected())
            assertNotNull(field(), "the URL field")
            assertTrue(shows(RELAY_USE))
        }
        val (before, mid, after) = out
        assertTrue(after > before, "the row grows: $before -> $after")
        assertTrue(mid > before && mid < after, "mid $mid strictly between $before and $after")
    }

    @Test
    fun `Use this relay says Checking while it checks, then saves and says so`() {
        val answer = CompletableDeferred<RelayCheckResult>()
        val calls = Calls()
        val snackbar = SnackbarHostState()
        page(calls = calls, snackbar = snackbar, check = { answer.await() }) {
            click(RELAY_CUSTOM)
            type("  https://relay.example.com ")
            click(RELAY_USE)
            assertTrue(shows(RELAY_CHECKING), "Checking… while the check runs")
            assertEquals(listOf("https://relay.example.com"), calls.checked)
            assertEquals(emptyList(), calls.saved, "nothing saved yet")
            answer.complete(RelayCheckResult.Ok)
            frames(120)
            assertEquals(listOf<RelayConfig>(custom), calls.saved)
            assertTrue(shows(RELAY_USE), "the button comes back")
            assertEquals("Using https://relay.example.com. Linked devices reconnect.", snackbar.currentSnackbarData?.visuals?.message)
        }
    }

    @Test
    fun publicDuringCheckCancelsIt() {
        val gate = CompletableDeferred<Unit>()
        val calls = Calls()
        val snackbar = SnackbarHostState()
        val toasts = mutableListOf<String>()
        page(calls = calls, snackbar = snackbar, check = { gate.await(); RelayCheckResult.Ok }) {
            click(RELAY_CUSTOM)
            type("https://relay.example.com")
            click(RELAY_USE)
            assertTrue(shows(RELAY_CHECKING), "checking")
            // Saved is Public, so pick Custom's sibling: Public cancels the check.
            click(RELAY_PUBLIC)
            snackbar.currentSnackbarData?.visuals?.message?.let(toasts::add)
            gate.complete(Unit)
            frames(120)
            snackbar.currentSnackbarData?.visuals?.message?.let(toasts::add)
            assertTrue(radio(RELAY_PUBLIC).selected(), "Public stays chosen")
            assertTrue(calls.saved.none { it is RelayConfig.Custom }, "a late Ok saves nothing: ${calls.saved}")
            assertTrue(toasts.none { it.startsWith("Using https://") }, "no custom toast: $toasts")
            click(RELAY_CUSTOM)
            assertTrue(shows(RELAY_USE), "the button is back to Use this relay")
            assertFalse(shows(RELAY_CHECKING))
        }
    }

    @Test
    fun publicDuringCheckFromSavedCustomSavesPublicOnly() {
        val gate = CompletableDeferred<Unit>()
        val calls = Calls()
        val snackbar = SnackbarHostState()
        page(settings = Settings(remoteRelay = custom), calls = calls, snackbar = snackbar, check = { gate.await(); RelayCheckResult.Ok }) {
            type("https://other.example.com")
            click(RELAY_USE)
            assertTrue(shows(RELAY_CHECKING), "checking")
            click(RELAY_PUBLIC)
            gate.complete(Unit)
            frames(120)
            assertEquals(listOf<RelayConfig>(RelayConfig.Public), calls.saved)
            assertEquals("Using the public relay. Linked devices reconnect.", snackbar.currentSnackbarData?.visuals?.message)
            assertTrue(radio(RELAY_PUBLIC).selected())
        }
    }

    @Test
    fun `an unreachable relay shows the error and the setting is unchanged`() {
        val calls = Calls()
        page(calls = calls, check = { RelayCheckResult.Unreachable("HTTP 404") }) {
            click(RELAY_CUSTOM)
            type("https://relay.example.com")
            click(RELAY_USE)
            assertTrue(shows(RELAY_UNREACHABLE), "the error line")
            assertEquals(emptyList(), calls.saved)
            assertTrue(radio(RELAY_CUSTOM).selected(), "Custom stays chosen to try again")
        }
    }

    @Test
    fun `a plain http address is refused before any check`() {
        val calls = Calls()
        page(calls = calls) {
            click(RELAY_CUSTOM)
            type("http://relay.example.com")
            click(RELAY_USE)
            assertTrue(shows(RELAY_NOT_HTTPS))
            assertEquals(emptyList(), calls.checked)
            assertEquals(emptyList(), calls.saved)
        }
    }

    @Test
    fun `Public from a saved custom relay saves Public and says so`() {
        val calls = Calls()
        val snackbar = SnackbarHostState()
        page(settings = Settings(remoteRelay = custom), calls = calls, snackbar = snackbar) {
            assertTrue(radio(RELAY_CUSTOM).selected())
            assertEquals("https://relay.example.com", field()?.config?.getOrNull(SemanticsProperties.EditableText)?.text, "the saved URL")
            click(RELAY_PUBLIC)
            assertEquals(listOf<RelayConfig>(RelayConfig.Public), calls.saved)
            assertEquals("Using the public relay. Linked devices reconnect.", snackbar.currentSnackbarData?.visuals?.message)
            assertTrue(radio(RELAY_PUBLIC).selected())
        }
    }

    @Test
    fun `a debug build disables the choice, shows Public and the note`() {
        val calls = Calls()
        page(settings = Settings(remoteRelay = custom), debugBuild = true, calls = calls) {
            assertTrue(shows(RELAY_DEBUG_NOTE))
            for (label in listOf(RELAY_PUBLIC, RELAY_CUSTOM)) {
                assertTrue(SemanticsProperties.Disabled in radio(label).config, "$label is disabled")
            }
            assertTrue(radio(RELAY_PUBLIC).selected(), "shows the relay in use")
            assertEquals(null, field(), "no URL field")
            radio(RELAY_CUSTOM).config.getOrNull(SemanticsActions.OnClick)?.action?.invoke()
            frames(60)
            assertEquals(null, field(), "still none")
            assertEquals(emptyList(), calls.saved)
        }
    }

    @Test
    fun `the URL field and button stack at 360 and sit side by side at 1000`() {
        fun tops(width: Int): Pair<Float, Float> {
            var out = 0f to 0f
            page(settings = Settings(remoteRelay = custom), width = width) {
                val field = assertNotNull(field()).boundsInRoot
                val button = nodes().last { SemanticsActions.OnClick in it.config && it.has(RELAY_USE) }.boundsInRoot
                assertTrue(button.right <= width + 0.5f && button.left >= 0f, "the button inside $width: $button")
                out = field.top to button.top
            }
            return out
        }
        val (f360, b360) = tops(360)
        assertTrue(b360 > f360 + 20f, "stacked at 360: field $f360, button $b360")
        val (f1000, b1000) = tops(1000)
        assertTrue(b1000 < f1000 + 30f, "side by side at 1000: field $f1000, button $b1000")
    }
}
