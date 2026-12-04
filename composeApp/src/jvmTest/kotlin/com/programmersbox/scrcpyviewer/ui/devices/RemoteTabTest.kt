package com.programmersbox.scrcpyviewer.ui.devices

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.programmersbox.scrcpyviewer.adb.Device
import com.programmersbox.scrcpyviewer.adb.DeviceState
import com.programmersbox.scrcpyviewer.adb.FakeWirelessAdb
import com.programmersbox.scrcpyviewer.adb.remoteInfo
import com.programmersbox.scrcpyviewer.remote.CodeLinkOutcome
import com.programmersbox.scrcpyviewer.remote.CodeLinking
import com.programmersbox.scrcpyviewer.remote.DeviceKind
import com.programmersbox.scrcpyviewer.remote.Edition
import com.programmersbox.scrcpyviewer.remote.PairingCode
import com.programmersbox.scrcpyviewer.remote.PeerId
import com.programmersbox.scrcpyviewer.remote.RemoteDeviceRecord
import com.programmersbox.scrcpyviewer.telemetry.FakeTelemetry
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.onEdt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The pairing dialog's Remote tab: linking a device that shows a 6-digit code (spec 5.4). */
@OptIn(ExperimentalComposeUiApi::class)
class RemoteTabTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun tearDown() = scope.cancel()

    private class FakeLinking(
        val answer: suspend (PairingCode, (String) -> Unit) -> CodeLinkOutcome = { _, _ -> awaitCancellation() },
    ) : CodeLinking {
        val codes = mutableListOf<String>()
        override suspend fun link(code: PairingCode, onMatchCode: (String) -> Unit): CodeLinkOutcome {
            synchronized(codes) { codes += code.digits }
            return answer(code, onMatchCode)
        }
    }

    private fun vm(linking: CodeLinking, scope: CoroutineScope = this.scope) =
        WifiPairingViewModel(FakeWirelessAdb(), FakeTelemetry(), linking, pollMs = 60_000, scope = scope)

    private suspend fun awaitRemote(vm: WifiPairingViewModel, condition: (RemoteLinkUi) -> Boolean) =
        withTimeout(3000) { while (!condition(vm.state.value.remote)) delay(5) }

    private val peer = PeerId("a".repeat(64))
    private val record = RemoteDeviceRecord(peer, "Pixel 8", "code:aaaa", DeviceKind.Phone, Edition.Phone, 41000, linkedAt = 0)

    @Test
    fun sixDigitsLinkOnce(): Unit = runBlocking {
        val linking = FakeLinking()
        val vm = vm(linking)
        vm.typeCode("12345")
        assertEquals(RemoteLinkUi.Entering("12345"), vm.state.value.remote)
        vm.typeCode("123456")
        awaitRemote(vm) { it == RemoteLinkUi.Looking }
        vm.typeCode("1234567")
        delay(50)
        assertEquals(listOf("123456"), linking.codes)
    }

    @Test
    fun pastedCodeWithSpaceLinks(): Unit = runBlocking {
        val linking = FakeLinking()
        val vm = vm(linking)
        vm.typeCode("12a3 456")
        awaitRemote(vm) { it == RemoteLinkUi.Looking }
        assertEquals(listOf("123456"), linking.codes)
    }

    @Test
    fun matchCodeShows(): Unit = runBlocking {
        val vm = vm(FakeLinking { _, onMatch -> onMatch("4821"); awaitCancellation() })
        vm.typeCode("123456")
        awaitRemote(vm) { it is RemoteLinkUi.Match }
        assertEquals(RemoteLinkUi.Match("4821"), vm.state.value.remote)
        assertTrue("4821" in remoteLinkText(vm.state.value.remote))
    }

    @Test
    fun failedShowsTryAgain(): Unit = runBlocking {
        val message = "No device is showing that code. Check the digits, or get a new code on the device."
        val vm = vm(FakeLinking { _, _ -> CodeLinkOutcome.Failed(message) })
        vm.selectTab(PairingTab.Remote)
        vm.typeCode("123456")
        awaitRemote(vm) { it is RemoteLinkUi.Failed }
        assertEquals(RemoteLinkUi.Failed(message), vm.state.value.remote)
        assertEquals("Try again", vm.state.value.primaryLabel)
        assertTrue(vm.state.value.primaryEnabled)
        vm.submit()
        assertEquals(RemoteLinkUi.Entering(""), vm.state.value.remote)
    }

    @Test
    fun closingCancelsTheLink(): Unit = runBlocking {
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val linking = FakeLinking { _, _ ->
            started.complete(Unit)
            try { awaitCancellation() } finally { cancelled.complete(Unit) }
        }
        val store = ViewModelStore()
        val vm = ViewModelProvider.create(store, viewModelFactory { initializer { vm(linking, CoroutineScope(SupervisorJob() + Dispatchers.Default)) } })
            .get(WifiPairingViewModel::class)
        vm.typeCode("123456")
        withTimeout(3000) { started.await() }
        store.clear()
        withTimeout(3000) { cancelled.await() }
    }

    @Test
    fun readyDeviceIsSelectedAndDialogCloses(): Unit = runBlocking {
        val vm = vm(FakeLinking { _, _ -> CodeLinkOutcome.Linked(record) })
        val ready = CompletableDeferred<String>()
        scope.launch { ready.complete(vm.remoteReady.first()) }
        vm.typeCode("123456")
        awaitRemote(vm) { it is RemoteLinkUi.Authorizing }
        assertEquals(RemoteLinkUi.Authorizing("Pixel 8", adbOff = false, peer = peer), vm.state.value.remote)
        val waiting = Device("127.0.0.1:41000", DeviceState.Unauthorized, "unauthorized", null, null, 9, isTcp = true, remote = remoteInfo())
        vm.devicesChanged(listOf(waiting))
        delay(50)
        assertTrue(!ready.isCompleted, "an unauthorized device is not ready yet")
        vm.devicesChanged(listOf(waiting.copy(state = DeviceState.Device)))
        assertEquals("127.0.0.1:41000", withTimeout(3000) { ready.await() })
    }

    @Test
    fun adbOffShowsWhileAuthorizing(): Unit = runBlocking {
        val vm = vm(FakeLinking { _, _ -> CodeLinkOutcome.Linked(record) })
        vm.typeCode("123456")
        awaitRemote(vm) { it is RemoteLinkUi.Authorizing }
        vm.devicesChanged(listOf(Device("127.0.0.1:41000", DeviceState.Offline, "offline", null, null, 9, isTcp = true, remote = remoteInfo(adbReady = false))))
        assertEquals(RemoteLinkUi.Authorizing("Pixel 8", adbOff = true, peer = peer), vm.state.value.remote)
        assertEquals(
            "Linked to Pixel 8. Remote debugging is off on it: plug it into a computer once and set up remote access.",
            remoteLinkText(vm.state.value.remote),
        )
    }

    @Test
    fun remoteCopy() {
        assertEquals(
            "On the device, open Scrcpy Vwr Companion and tap Link a computer. Type the 6-digit code it shows.",
            remoteLinkText(RemoteLinkUi.Entering("")),
        )
        assertEquals("Looking for the device…", remoteLinkText(RemoteLinkUi.Looking))
        assertEquals("Check that the device shows 4821, then tap Allow on it.", remoteLinkText(RemoteLinkUi.Match("4821")))
        assertEquals(
            "Linked to Pixel 8. Tap Allow on its \"Allow debugging?\" prompt.",
            remoteLinkText(RemoteLinkUi.Authorizing("Pixel 8", adbOff = false, peer = peer)),
        )
    }

    // The dialog.

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    private fun ImageComposeScene.nodes(): List<SemanticsNode> {
        val out = mutableListOf<SemanticsNode>()
        fun walk(node: SemanticsNode) {
            out += node
            node.children.forEach(::walk)
        }
        semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
        return out
    }

    private fun ImageComposeScene.tagHeight(tag: String): Float =
        assertNotNull(nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }, "no $tag").boundsInRoot.height

    private fun remoteDialog(reduceMotion: Boolean, remote: () -> RemoteLinkUi) = ImageComposeScene(700, 800, Density(1f)) {
        MaterialTheme(colorScheme = lightColorScheme()) {
            CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
                WifiPairingDialog(WifiPairingState(tab = PairingTab.Remote, remote = remote()), WifiPairingActions(), onDismiss = {})
            }
        }
    }

    @Test
    fun remoteTabAnimates() = onEdt {
        var remote by mutableStateOf<RemoteLinkUi>(RemoteLinkUi.Entering("12"))
        val scene = remoteDialog(reduceMotion = false) { remote }
        var time = 0L
        fun frames(n: Int) = repeat(n) { time += 16_000_000; scene.render(time) }
        try {
            frames(120)
            val entering = scene.tagHeight("remote-body")
            remote = RemoteLinkUi.Looking
            frames(120)
            val looking = scene.tagHeight("remote-body")
            assertTrue(looking < entering, "Looking ($looking) is shorter than Entering ($entering)")
            remote = RemoteLinkUi.Entering("")
            frames(4)
            val midway = scene.tagHeight("remote-body")
            assertTrue(midway > looking && midway < entering, "height $midway is strictly between $looking and $entering")
            frames(120)
            assertEquals(entering, scene.tagHeight("remote-body"))
        } finally {
            scene.close()
        }
    }

    @Test
    fun remoteTabSnapsUnderReduceMotion() = onEdt {
        var remote by mutableStateOf<RemoteLinkUi>(RemoteLinkUi.Entering("12"))
        val scene = remoteDialog(reduceMotion = true) { remote }
        var time = 0L
        fun frames(n: Int) = repeat(n) { time += 16_000_000; scene.render(time) }
        try {
            frames(120)
            remote = RemoteLinkUi.Looking
            frames(120)
            val looking = scene.tagHeight("remote-body")
            remote = RemoteLinkUi.Entering("")
            frames(120)
            val entering = scene.tagHeight("remote-body")
            remote = RemoteLinkUi.Looking
            frames(2)
            assertEquals(looking, scene.tagHeight("remote-body"))
            assertTrue(entering > looking)
        } finally {
            scene.close()
        }
    }

    @Test
    fun connectWithCodeOpensRemoteTab() = onEdt {
        var clicked = 0
        val scene = ImageComposeScene(1000, 800, Density(1f)) {
            MaterialTheme(colorScheme = lightColorScheme()) {
                CompositionLocalProvider(LocalReduceMotion provides true) {
                    Box {
                        DevicesContent(
                            DevicesUiState(), onSelect = {}, onOpen = {}, onQuery = {}, onGroup = {}, onToggle = { _, _ -> },
                            onValue = { _, _ -> }, onSave = {}, onSaveAsNew = {}, onMirror = {}, motion = false,
                            onConnectCode = { clicked++ },
                        )
                    }
                }
            }
        }
        try {
            repeat(60) { scene.render(it * 16_000_000L) }
            fun SemanticsNode.has(): Boolean = "Connect with a code" in texts() || children.any { it.has() }
            val button = assertNotNull(scene.nodes().lastOrNull { SemanticsActions.OnClick in it.config && it.has() }, "no Connect with a code")
            button.config[SemanticsActions.OnClick].action?.invoke()
            assertEquals(1, clicked)
        } finally {
            scene.close()
        }
        // Opening from that button starts the dialog on the Remote tab.
        val vm = vm(FakeLinking())
        vm.openOn(PairingTab.Remote)
        assertEquals(PairingTab.Remote, vm.state.value.tab)
    }
}
