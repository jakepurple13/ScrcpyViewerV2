package com.programmersbox.scrcpyviewer.capture.wear

import android.Manifest
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.lifecycleScope
import com.programmersbox.scrcpyviewer.capture.CaptureStateHolder
import com.programmersbox.scrcpyviewer.capture.remote.CodeLinkState
import com.programmersbox.scrcpyviewer.capture.remote.CodeLinker
import com.programmersbox.scrcpyviewer.capture.remote.RemoteAction
import com.programmersbox.scrcpyviewer.capture.remote.RemoteActions
import com.programmersbox.scrcpyviewer.capture.remote.RemoteStatus
import com.programmersbox.scrcpyviewer.capture.remote.codeLinker
import com.programmersbox.scrcpyviewer.capture.remote.keepsScreenOn
import com.programmersbox.scrcpyviewer.capture.remote.needsNotificationPermission
import com.programmersbox.scrcpyviewer.capture.ui.appLabel
import com.programmersbox.scrcpyviewer.capture.ui.stopIntent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * The Wear OS edition's screen: the Remote and Capture pages ([WearHome]). Remote access's state comes from
 * [RemoteStatus.view] (store reads on IO), linking from the process-wide [CodeLinker], capture from [CaptureStateHolder].
 */
class WearActivity : ComponentActivity() {
    private val linker: CodeLinker? by lazy { codeLinker(this) }

    /** The pairing code comes in through a notification: ask to post one first, then start either way. */
    private val notificationsThenTurnOn =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { RemoteActions.turnOnAdb(this) }

    private fun turnOnAdb() {
        if (needsNotificationPermission(this)) notificationsThenTurnOn.launch(Manifest.permission.POST_NOTIFICATIONS)
        else RemoteActions.turnOnAdb(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Where iroh isn't bundled there is no linker: the Remote page says remote access isn't available.
        val linkState = linker?.state ?: MutableStateFlow<CodeLinkState>(CodeLinkState.Idle)
        lifecycleScope.launch {
            linkState.collect { state ->
                if (keepsScreenOn(state)) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        setContent {
            val scope = rememberCoroutineScope()
            val view by remember { RemoteStatus.view(this, lifecycleScope) }.collectAsState()
            val link by linkState.collectAsState()
            val capture by CaptureStateHolder.state.collectAsState()
            val labels = remember { HashMap<String, String>() }
            val actions = remember {
                WearActions(
                    onRemote = { action ->
                        when (action) {
                            RemoteAction.TurnOn -> RemoteActions.turnOn(this)
                            RemoteAction.TurnOff, RemoteAction.Cancel -> RemoteActions.turnOff(this)
                            RemoteAction.EndSession -> RemoteActions.endSession(this)
                        }
                    },
                    onLink = { linker?.start(scope) },
                    onCloseLink = { linker?.stop() },
                    onAnswer = { allow -> linker?.answer(allow) },
                    onStopCapture = { startService(stopIntent(this)) },
                    onTurnOnAdb = ::turnOnAdb,
                    onCancelTurnOn = { RemoteActions.cancelTurnOn(this) },
                    onOpenDeveloperOptions = { RemoteActions.openDeveloperOptions(this) },
                )
            }
            WearHome(view, link, capture, actions, appLabel = { pkg -> labels.getOrPut(pkg) { appLabel(this, pkg) } })
        }
    }

    override fun onStop() {
        super.onStop()
        // A code lives only while its screen shows.
        linker?.stop()
    }
}
