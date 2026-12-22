package com.programmersbox.scrcpyviewer.capture

import android.content.ContentValues
import android.content.Intent
import com.programmersbox.scrcpyviewer.capture.layout.LayoutStatusHolder
import android.net.Uri
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.animation.PathInterpolator
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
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
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.splashscreen.SplashScreenViewProvider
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

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen().setOnExitAnimationListener(::slideSplashUp)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CaptureTheme {
                val state by CaptureStateHolder.state.collectAsState()
                val layout by LayoutStatusHolder.status.collectAsState()
                var showHelp by rememberSaveable { mutableStateOf(false) }
                BackHandler(enabled = showHelp) { showHelp = false }
                val labels = remember { HashMap<String, String>() }
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
                    AppBar()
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
                                    version = versionName(),
                                    layout = layout,
                                    onOpenLayoutSettings = ::openLayoutSettings,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // The user may have just installed the certificate in Settings.
        certState = readCertState(File(getExternalFilesDir(null), CA_FILE))
    }

    /**
     * Lets the icon's animation finish, then slides the splash up off the screen onto the app. The animator follows
     * the system's animation scale, so with animations off the splash goes at once.
     */
    private fun slideSplashUp(provider: SplashScreenViewProvider) {
        val view: View = provider.view
        val iconDuration = provider.iconAnimationDurationMillis
        val iconLeft = provider.iconAnimationStartMillis + iconDuration - SystemClock.uptimeMillis()
        ObjectAnimator.ofFloat(view, View.TRANSLATION_Y, 0f, -view.height.toFloat()).apply {
            // Capped: some phones (a Samsung on Android 16) report a start time far from uptimeMillis, and the splash
            // then waited for ever.
            startDelay = iconLeft.coerceIn(0, iconDuration)
            duration = 400
            interpolator = PathInterpolator(0.5f, 0f, 0.75f, 0f)
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = provider.remove()
            })
            start()
        }
    }

    /**
     * Android's Accessibility settings, where live layout is turned on or off. Not the service's own page: that action
     * needs a permission only system apps hold.
     */
    private fun openLayoutSettings() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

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
private fun AppBar() {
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
        Text("Scrcpy Vwr Capture", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    }
}
