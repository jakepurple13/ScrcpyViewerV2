package com.programmersbox.scrcpyviewer.capture.wear

import android.Manifest
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.lifecycleScope
import com.programmersbox.scrcpyviewer.capture.CaptureStateHolder
import com.programmersbox.scrcpyviewer.capture.remote.CodeLinkState
import com.programmersbox.scrcpyviewer.capture.remote.CodeLinker
import com.programmersbox.scrcpyviewer.capture.remote.NotificationAsk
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

    /**
     * The pairing code comes in through a notification. Asked from **Allow notifications**; once the system no longer
     * shows the prompt (denied for good), the app's notification settings open instead.
     */
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
            RemoteActions.openNotificationSettings(this)
        }
        RemoteActions.refresh()
    }

    /** Turn on and Link a computer ask for notifications first, so the session notification can show (Wear OS 4+). */
    private val askBeforeOn: ActivityResultLauncher<String> = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        RemoteActions.refresh()
        notificationAsk.answered()
    }
    private val notificationAsk = NotificationAsk(
        needed = { needsNotificationPermission(this) },
        ask = { askBeforeOn.launch(Manifest.permission.POST_NOTIFICATIONS) },
    )

    private fun allowNotifications() {
        if (needsNotificationPermission(this)) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else RemoteActions.openNotificationSettings(this)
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
                            RemoteAction.TurnOn -> notificationAsk.then { RemoteActions.turnOn(this) }
                            RemoteAction.TurnOff, RemoteAction.Cancel -> RemoteActions.turnOff(this)
                            RemoteAction.EndSession -> RemoteActions.endSession(this)
                        }
                    },
                    onLink = { linker?.let { l -> notificationAsk.then { l.start(scope) } } },
                    onCloseLink = { linker?.stop() },
                    onAnswer = { allow -> linker?.answer(allow) },
                    onStopCapture = { startService(stopIntent(this)) },
                    onTurnOnAdb = { RemoteActions.turnOnAdb(this) },
                    onAllowNotifications = ::allowNotifications,
                    onCancelTurnOn = { RemoteActions.cancelTurnOn(this) },
                    onOpenDeveloperOptions = { RemoteActions.openDeveloperOptions(this) },
                )
            }
            WearHome(view, link, capture, actions, appLabel = { pkg -> labels.getOrPut(pkg) { appLabel(this, pkg) } })
        }
    }

    override fun onResume() {
        super.onResume()
        // Back from Settings: notifications may be allowed now.
        RemoteActions.refresh()
    }

    override fun onStop() {
        super.onStop()
        // A code lives only while its screen shows.
        linker?.stop()
    }
}
