package com.programmersbox.scrcpyviewer.capture

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.programmersbox.scrcpyviewer.capture.remote.LinkedComputer
import com.programmersbox.scrcpyviewer.capture.remote.NotificationAsk
import com.programmersbox.scrcpyviewer.capture.remote.RemoteAction
import com.programmersbox.scrcpyviewer.capture.remote.RemoteActions
import com.programmersbox.scrcpyviewer.capture.remote.RemoteStatus
import com.programmersbox.scrcpyviewer.capture.remote.codeLinker
import com.programmersbox.scrcpyviewer.capture.remote.keepsScreenOn
import com.programmersbox.scrcpyviewer.capture.remote.needsNotificationPermission
import com.programmersbox.scrcpyviewer.capture.ui.CaptureTheme
import com.programmersbox.scrcpyviewer.capture.ui.CertState
import com.programmersbox.scrcpyviewer.capture.ui.CompanionHome
import com.programmersbox.scrcpyviewer.capture.ui.HomeActions
import com.programmersbox.scrcpyviewer.capture.ui.RemoteSectionActions
import com.programmersbox.scrcpyviewer.capture.ui.appLabel
import com.programmersbox.scrcpyviewer.capture.ui.readCertState
import com.programmersbox.scrcpyviewer.capture.ui.stopIntent
import kotlinx.coroutines.launch
import java.io.File

private const val CA_FILE = "scrcpy-vwr-ca.crt"

/** The companion's one screen ([CompanionHome]): phone layout, or two panes on wide windows; plus certificate help. */
class MainActivity : ComponentActivity() {
    private var certState by mutableStateOf(CertState.Missing)
    private val linker by lazy { codeLinker(this) }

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

    /** Turn on and Link a computer ask for notifications first, so the session notification can show (Android 13+). */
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
        enableEdgeToEdge()
        linker?.let { l ->
            lifecycleScope.launch {
                l.state.collect { state ->
                    if (keepsScreenOn(state)) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }
        setContent {
            CaptureTheme {
                val state by CaptureStateHolder.state.collectAsState()
                val labels = remember { HashMap<String, String>() }
                val remoteView by remember { RemoteStatus.view(this@MainActivity, lifecycleScope) }.collectAsState()
                val remoteActions = remember { remoteSectionActions() }
                val homeActions = remember {
                    HomeActions(
                        onStop = { startService(stopIntent(this@MainActivity)) },
                        onUninstall = { startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName"))) },
                        onSaveCert = ::saveCertificate,
                        onOpenSecuritySettings = { startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) },
                    )
                }
                CompanionHome(
                    capture = state,
                    certState = certState,
                    appLabel = { pkg -> labels.getOrPut(pkg) { appLabel(this@MainActivity, pkg) } },
                    remoteView = remoteView,
                    linker = linker,
                    remoteActions = remoteActions,
                    version = remember { versionName() },
                    actions = homeActions,
                )
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // A code lives only while its screen shows.
        linker?.stop()
    }

    override fun onResume() {
        super.onResume()
        // Back from Settings: notifications may be allowed now.
        RemoteActions.refresh()
        // The user may have just installed the certificate in Settings.
        certState = readCertState(File(getExternalFilesDir(null), CA_FILE))
    }

    private fun remoteSectionActions() = RemoteSectionActions(
        onAction = { action ->
            when (action) {
                RemoteAction.TurnOn -> notificationAsk.then { RemoteActions.turnOn(this) }
                RemoteAction.Cancel, RemoteAction.TurnOff -> RemoteActions.turnOff(this)
                RemoteAction.EndSession -> RemoteActions.endSession(this)
            }
        },
        onToggle = { on -> if (on) notificationAsk.then { RemoteActions.turnOn(this) } else RemoteActions.turnOff(this) },
        onRemove = { c: LinkedComputer -> RemoteActions.remove(this, c.id) },
        onTurnOnAdb = { RemoteActions.turnOnAdb(this) },
        onAllowNotifications = ::allowNotifications,
        onCancelTurnOn = { RemoteActions.cancelTurnOn(this) },
        onOpenDeveloperOptions = { RemoteActions.openDeveloperOptions(this) },
        beforeLink = { start -> notificationAsk.then(start) },
    )



    private fun versionName(): String =
        runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull().orEmpty()

    /** Copies the CA the desktop pushed into this app's files to Downloads, where Settings' picker can reach it. */
    private fun saveCertificate() {
        val source = File(getExternalFilesDir(null), CA_FILE)
        if (!source.isFile) {
            toast("Certificate not on this phone yet. Start watching from Scrcpy Vwr once.")
            return
        }
        try {
            val downloads = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            contentResolver.delete(downloads, "${MediaStore.MediaColumns.DISPLAY_NAME}=?", arrayOf(CA_FILE))
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, CA_FILE)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/x-x509-ca-cert")
                put(MediaStore.MediaColumns.RELATIVE_PATH, "Download")
            }
            val uri = contentResolver.insert(downloads, values) ?: error("insert returned null")
            contentResolver.openOutputStream(uri)!!.use { out -> source.inputStream().use { it.copyTo(out) } }
            toast("Saved to Downloads")
        } catch (e: Exception) {
            toast("Could not save the certificate")
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
}
