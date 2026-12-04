package com.programmersbox.scrcpyviewer.capture

import com.programmersbox.scrcpyviewer.capture.remote.keepsScreenOn
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope
import android.view.WindowManager
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.programmersbox.scrcpyviewer.capture.remote.LinkedComputer
import com.programmersbox.scrcpyviewer.capture.remote.RemoteAction
import com.programmersbox.scrcpyviewer.capture.remote.RemoteActions
import com.programmersbox.scrcpyviewer.capture.remote.RemoteStatus
import com.programmersbox.scrcpyviewer.capture.remote.codeLinker
import com.programmersbox.scrcpyviewer.capture.remote.linkedHeader
import com.programmersbox.scrcpyviewer.capture.remote.remoteFooter
import com.programmersbox.scrcpyviewer.capture.ui.RemoteSection
import com.programmersbox.scrcpyviewer.capture.ui.RemoteSectionActions
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.capture.ui.CaptureHome
import com.programmersbox.scrcpyviewer.capture.ui.CaptureTheme
import com.programmersbox.scrcpyviewer.capture.ui.CertHelpScreen
import com.programmersbox.scrcpyviewer.capture.ui.CertState
import com.programmersbox.scrcpyviewer.capture.ui.appLabel
import com.programmersbox.scrcpyviewer.capture.ui.pageTransition
import com.programmersbox.scrcpyviewer.capture.ui.readCertState
import com.programmersbox.scrcpyviewer.capture.ui.stopIntent
import java.io.File

private const val CA_FILE = "scrcpy-vwr-ca.crt"

/** The companion's one screen: status, HTTPS certificate row, About; plus certificate help. */
class MainActivity : ComponentActivity() {
    private var certState by mutableStateOf(CertState.Missing)
    private val linker by lazy { codeLinker(this) }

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
                var showHelp by rememberSaveable { mutableStateOf(false) }
                BackHandler(enabled = showHelp) { showHelp = false }
                val labels = remember { HashMap<String, String>() }
                val remoteView by remember { RemoteStatus.view(this@MainActivity, lifecycleScope) }.collectAsState()
                val remoteActions = remember { remoteSectionActions() }
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
                    AppBar(linkedHeader(remoteView.computers))
                    AnimatedContent(
                        targetState = showHelp,
                        transitionSpec = { pageTransition(toHelp = targetState) },
                        label = "page",
                        modifier = Modifier.weight(1f),
                    ) { help ->
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                            if (help) {
                                CertHelpScreen(
                                    onBack = { showHelp = false },
                                    onSave = ::saveCertificate,
                                    onOpenSettings = { startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) },
                                )
                            } else {
                                CaptureHome(
                                    state = state,
                                    certState = certState,
                                    appLabel = { pkg -> labels.getOrPut(pkg) { appLabel(this@MainActivity, pkg) } },
                                    onStop = { startService(stopIntent(this@MainActivity)) },
                                    onOpenCertHelp = { showHelp = true },
                                    onUninstall = {
                                        startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName")))
                                    },
                                    footer = remoteFooter(versionName()),
                                    remote = { RemoteSection(remoteView, linker, remoteActions) },
                                )
                            }
                        }
                    }
                }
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
        // The user may have just installed the certificate in Settings.
        certState = readCertState(File(getExternalFilesDir(null), CA_FILE))
    }

    private fun remoteSectionActions() = RemoteSectionActions(
        onAction = { action ->
            when (action) {
                RemoteAction.TurnOn -> RemoteActions.turnOn(this)
                RemoteAction.Cancel, RemoteAction.TurnOff -> RemoteActions.turnOff(this)
                RemoteAction.EndSession -> RemoteActions.endSession(this)
            }
        },
        onToggle = { on -> if (on) RemoteActions.turnOn(this) else RemoteActions.turnOff(this) },
        onRemove = { c: LinkedComputer -> RemoteActions.remove(this, c.id) },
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

@androidx.compose.runtime.Composable
private fun AppBar(subtitle: String?) {
    Row(
        Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // The launcher icon's layers. A launcher shows about 72 of the layers' 108 dp, so the foreground is drawn at
        // 108/72 of the tile and clipped, giving the phones the same share of the tile as on the home screen.
        Box(Modifier.size(30.dp).clip(RoundedCornerShape(9.dp)), contentAlignment = Alignment.Center) {
            Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.matchParentSize())
            Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.requiredSize(45.dp))
        }
        Column {
            Text("Scrcpy Vwr Companion", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            // Kept while it folds away, so the line doesn't blank before it leaves.
            var shown by remember { mutableStateOf(subtitle.orEmpty()) }
            if (subtitle != null) shown = subtitle
            AnimatedVisibility(
                visible = subtitle != null,
                enter = fadeIn(tween(200)) + expandVertically(),
                exit = fadeOut(tween(120)) + shrinkVertically(),
            ) {
                Text(shown, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
