package com.programmersbox.scrcpyviewer.ui.mirror.network

import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.capture.CaptureControl
import com.programmersbox.scrcpyviewer.capture.CompanionInstaller
import com.programmersbox.scrcpyviewer.capture.CompanionStatus
import com.programmersbox.scrcpyviewer.capture.Exchange
import com.programmersbox.scrcpyviewer.capture.FakeAdb
import com.programmersbox.scrcpyviewer.capture.FakeShell
import com.programmersbox.scrcpyviewer.capture.InstallResult
import com.programmersbox.scrcpyviewer.capture.Kind
import com.programmersbox.scrcpyviewer.capture.PhoneSetup
import com.programmersbox.scrcpyviewer.capture.ReinstallResult
import com.programmersbox.scrcpyviewer.capture.RootAccess
import com.programmersbox.scrcpyviewer.capture.RootCaCleanup
import com.programmersbox.scrcpyviewer.capture.SessionState
import com.programmersbox.scrcpyviewer.capture.Timing
import com.programmersbox.scrcpyviewer.database.RootProbe
import com.programmersbox.scrcpyviewer.database.RootState
import com.programmersbox.scrcpyviewer.database.SuStyle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import java.net.URI
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList

/** A capture that records what the controller asked; [start] goes straight to Watching, [stop] to Off. */
internal class FakeCapture(val onExchange: (Exchange) -> Unit) : CaptureControl {
    override val state = MutableStateFlow<SessionState>(SessionState.Off())
    override val rootCaInstalled = MutableStateFlow(false)
    val starts = CopyOnWriteArrayList<Triple<Set<String>, String, RootAccess>>()
    val packageSets = CopyOnWriteArrayList<Set<String>>()
    val events = CopyOnWriteArrayList<String>()

    @Volatile var stops = 0

    /** When true, [stop] never returns (a phone that stopped answering). */
    @Volatile var hangStop = false

    override suspend fun start(packages: Set<String>, computerName: String, root: RootAccess) {
        starts += Triple(packages, computerName, root)
        state.value = SessionState.Watching(packages)
    }

    override fun setPackages(packages: Set<String>) {
        packageSets += packages
    }

    override suspend fun stop() {
        stops++
        events += "stop"
        if (hangStop) awaitCancellation()
        state.value = SessionState.Off()
    }
}

internal class FakeInstaller(
    @Volatile var current: CompanionStatus = CompanionStatus.Current,
    @Volatile var installResult: InstallResult = InstallResult.Ok,
    @Volatile var cleanup: RootCaCleanup = RootCaCleanup.NotNeeded,
    private val events: MutableList<String> = CopyOnWriteArrayList(),
) : CompanionInstaller(FakeAdb(), FakeShell(), "serial", Path.of("companion.apk"), 1) {
    val installs = CopyOnWriteArrayList<String>()
    val uninstallRoots = CopyOnWriteArrayList<RootAccess>()

    override suspend fun status(): CompanionStatus = current

    override suspend fun install(): InstallResult {
        installs += "install"
        events += "install"
        return installResult
    }

    override suspend fun reinstall(root: RootAccess): ReinstallResult {
        installs += "reinstall"
        uninstallRoots += root
        return ReinstallResult(installResult, cleanup)
    }

    override suspend fun uninstall(root: RootAccess): RootCaCleanup {
        uninstallRoots += root
        events += "uninstall"
        return cleanup
    }
}

internal class FakeSetup(
    @Volatile var vpn: String? = null,
    @Volatile var uids: Map<Int, String> = mapOf(10_001 to "com.a", 10_002 to "com.b", 10_003 to "com.c"),
) : PhoneSetup(FakeShell(), "serial") {
    @Volatile var uidFetches = 0

    /** When set, [otherVpn] waits for it: a slow pre-start check. */
    @Volatile var vpnGate: CompletableDeferred<Unit>? = null

    override suspend fun otherVpn(): String? {
        vpnGate?.await()
        return vpn
    }

    override suspend fun packageUids(): Map<Int, String> {
        uidFetches++
        return uids
    }
}

internal class FakeProbe(private val detected: RootState = RootState.None) : RootProbe(FakeShell()) {
    @Volatile var asks = 0

    override suspend fun detect(): RootState = detected

    override suspend fun ask(): Pair<RootState, SuStyle?> {
        asks++
        return RootState.Rooted to SuStyle.DashC
    }
}

internal fun app(pkg: String) = DeviceApp(pkg, pkg.substringAfterLast('.'), false, null, null)

internal fun exchange(
    id: Long,
    uid: Int,
    url: String = "https://api.example.com/v1/items",
    kind: Kind = Kind.Http,
    status: Int? = 200,
    error: String? = null,
) = Exchange(
    id = id, uid = uid, method = "GET", url = url, host = URI(url).host ?: url, status = status, kind = kind,
    requestHeaders = emptyList(), responseHeaders = emptyList(), requestBody = null, responseBody = null,
    wsMessages = emptyList(), startedAt = 0, timing = Timing(null, null, null, null), bytesUp = 0, bytesDown = 0,
    error = error,
)
