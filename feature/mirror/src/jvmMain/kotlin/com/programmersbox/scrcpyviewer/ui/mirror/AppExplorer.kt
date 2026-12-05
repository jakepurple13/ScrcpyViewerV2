package com.programmersbox.scrcpyviewer.ui.mirror

import androidx.compose.runtime.Stable
import com.programmersbox.scrcpyviewer.database.RootState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import com.programmersbox.scrcpyviewer.apps.AppFilter
import com.programmersbox.scrcpyviewer.apps.AppIconLoader
import com.programmersbox.scrcpyviewer.apps.ApkInfo
import com.programmersbox.scrcpyviewer.apps.ApkProgress
import com.programmersbox.scrcpyviewer.apps.DeviceApp
import com.programmersbox.scrcpyviewer.apps.DeviceApps
import com.programmersbox.scrcpyviewer.apps.apkSaveName
import com.programmersbox.scrcpyviewer.apps.freeApkTarget
import com.programmersbox.scrcpyviewer.apps.matching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import java.nio.file.Path
import java.nio.file.Paths

/** What the Apps tab shows. */
data class AppsUiState(
    /** Null until the first listing finished (or failed: then empty). */
    val apps: List<DeviceApp>? = null,
    val loading: Boolean = false,
    val query: String = "",
    val filter: AppFilter = AppFilter.All,
    /**
     * Loaded icons by package name; a package missing here has none (yet). From [AppExplorer] this is its live
     * snapshot map, not a copy: a read stays a read of the map, so an icon arriving recomposes only the cards (and
     * sheet) that look it up, and no read copies the whole map.
     */
    val icons: Map<String, ImageBitmap> = emptyMap(),
    /** Packages with a launch, force stop or uninstall running. */
    val busy: Set<String> = emptySet(),
    /** The app picked in the Logcat tab (its card shows a "Logcat" badge); null when none is. */
    val logcatPackage: String? = null,
    /** The device's root access: whether a release app's databases can open (the options sheet's Data access). */
    val root: RootState = RootState.Unknown,
    /** Each app's APK files and sizes, by package, once the options sheet asked for them ([AppsEvent.NeedApk]). */
    val apks: Map<String, ApkInfo> = emptyMap(),
    /** APK saves running or done, by package. */
    val apkSaves: Map<String, ApkSave> = emptyMap(),
) {
    /** The apps the grid shows: [query] and [filter] applied. Worked out once per state, on first use. */
    val visible: List<DeviceApp> by lazy { apps.orEmpty().matching(query, filter) }

    /** Each filter's count with the current query, worked out once per state (every filter chip shows one). */
    private val counts: Map<AppFilter, Int> by lazy {
        AppFilter.entries.associateWith { if (it == filter) visible.size else apps.orEmpty().matching(query, it).size }
    }

    /** How many apps [filter] would show with the current query. */
    fun count(filter: AppFilter): Int = counts.getValue(filter)
}

/** Something done on the Apps tab. */
/** An app's APK being saved to the computer, or saved. */
sealed interface ApkSave {
    data class Saving(val progress: ApkProgress) : ApkSave

    /** Saved to [path]: the `.apk` file, or the folder of a split app's files. */
    data class Saved(val path: Path) : ApkSave
}

sealed interface AppsEvent {
    data object Reload : AppsEvent
    data class Search(val query: String) : AppsEvent
    data class Filter(val filter: AppFilter) : AppsEvent

    /** The grid shows [app]: load its icon if it is not loaded. */
    data class NeedIcon(val app: DeviceApp) : AppsEvent
    data class Launch(val app: DeviceApp) : AppsEvent
    data class ForceStop(val app: DeviceApp) : AppsEvent
    data class Uninstall(val app: DeviceApp) : AppsEvent

    /** The package name was put on the clipboard. */
    data class Copied(val app: DeviceApp) : AppsEvent

    /** Pick [app] in the Logcat tab and switch to it; [QuickActions] handles it. */
    data class ShowInLogcat(val app: DeviceApp) : AppsEvent

    /** Open [app]'s databases on the Data tab (or its own window); [QuickActions] handles it. */
    data class ShowDatabases(val app: DeviceApp) : AppsEvent

    /** The options sheet shows [app]: read its APK files and sizes if they are not read. */
    data class NeedApk(val app: DeviceApp) : AppsEvent

    /** Save [app]'s APK to Downloads, or to a folder the user picks when [chooseFolder]. */
    data class SaveApk(val app: DeviceApp, val chooseFolder: Boolean = false) : AppsEvent

    /** Something the tab itself has to say (a share or Show in Finder that failed). */
    data class Notice(val text: String) : AppsEvent
}

/**
 * The Apps tab of one mirror window: the device's apps (listed the first time the tab shows, again on Reload), their
 * icons (loaded as cards come into view), search and filter, and the per-app commands. Snapshot state is written on
 * the UI thread (the window's coroutine scope).
 */
@Stable
class AppExplorer(
    private val device: DeviceApps?,
    private val iconLoader: AppIconLoader?,
    private val scope: CoroutineScope,
    /** Asks for a folder on the computer (the native picker); null when cancelled. */
    private val chooseFolder: suspend (title: String) -> Path? = { null },
    private val downloads: () -> Path = { Paths.get(System.getProperty("user.home"), "Downloads") },
    private val notify: (String) -> Unit,
) {
    private var apps by mutableStateOf<List<DeviceApp>?>(null)
    private var loading by mutableStateOf(false)
    private var query by mutableStateOf("")
    private var filter by mutableStateOf(AppFilter.All)
    private val icons = mutableStateMapOf<String, ImageBitmap>()
    private var busy by mutableStateOf<Set<String>>(emptySet())
    private var loadJob: Job? = null
    private val iconJobs = HashMap<String, Job>()
    private val apks = mutableStateMapOf<String, ApkInfo>()
    private val apkJobs = HashMap<String, Job>()
    private val apkSaves = mutableStateMapOf<String, ApkSave>()
    /** A folder picker is open: a second Save to… waits for it rather than opening another. */
    private var picking = false

    // The icons map itself, not a copy (see AppsUiState.icons).
    val uiState: AppsUiState get() = AppsUiState(apps, loading, query, filter, icons, busy, apks = apks, apkSaves = apkSaves)

    /** The listed apps; null until listed. */
    val listed: List<DeviceApp>? get() = apps

    /** Lists the apps unless they are listed or being listed. */
    fun ensureLoaded() {
        if (apps == null && !loading) load()
    }

    fun onEvent(event: AppsEvent) {
        when (event) {
            AppsEvent.Reload -> load()
            is AppsEvent.Search -> query = event.query
            is AppsEvent.Filter -> filter = event.filter
            is AppsEvent.NeedIcon -> loadIcon(event.app)
            is AppsEvent.Launch -> command(event.app, "Launched", "Could not launch") { launch(it.packageName) }
            is AppsEvent.ForceStop -> command(event.app, "Force stopped", "Could not force stop") { forceStop(it.packageName) }
            is AppsEvent.Uninstall -> command(event.app, "Uninstalled", "Could not uninstall") { app ->
                uninstall(app.packageName, app.system)
                apps = apps?.filterNot { it.packageName == app.packageName }
            }
            is AppsEvent.Copied -> notify("Copied ${event.app.packageName}")
            is AppsEvent.ShowInLogcat, is AppsEvent.ShowDatabases -> Unit // the sheet's, not this tab's
            is AppsEvent.NeedApk -> loadApk(event.app)
            is AppsEvent.SaveApk -> saveApk(event.app, event.chooseFolder)
            is AppsEvent.Notice -> notify(event.text)
        }
    }

    /** A newer listing replaces one still running. */
    private fun load() {
        val d = device ?: return
        loadJob?.cancel()
        loading = true
        loadJob = scope.launch {
            // Cancelled only by a newer listing, which owns `loading` from then on.
            try {
                val listed = d.list()
                // An updated app may have a new icon: keep only icons of the same package at the same version.
                val before = apps.orEmpty().associateBy { it.packageName }
                val same = listed.filter { before[it.packageName]?.versionCode == it.versionCode }.mapTo(HashSet()) { it.packageName }
                icons.keys.retainAll(same)
                apps = listed
                loading = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (apps == null) apps = emptyList()
                loading = false
                notify("Could not list apps: ${e.message ?: e}")
            }
        }
    }

    private fun loadIcon(app: DeviceApp) {
        val loader = iconLoader ?: return
        if (app.packageName in icons || iconJobs[app.packageName]?.isActive == true) return
        iconJobs[app.packageName] = scope.launch {
            val bytes = runCatching { loader.load(app) }.getOrNull() ?: return@launch
            val bitmap = runCatching { Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull() ?: return@launch
            icons[app.packageName] = bitmap
        }
    }

    private fun loadApk(app: DeviceApp) {
        val d = device ?: return
        if (app.packageName in apks || apkJobs[app.packageName]?.isActive == true) return
        apkJobs[app.packageName] = scope.launch {
            try {
                apks[app.packageName] = d.apkInfo(app.packageName)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The card shows no size; saving reads the files again and says what failed.
            }
        }
    }

    /** One save per app at a time; a cancelled folder pick saves nothing. */
    private fun saveApk(app: DeviceApp, pick: Boolean) {
        val d = device ?: return
        if (apkSaves[app.packageName] is ApkSave.Saving || (pick && picking)) return
        scope.launch {
            val dir = if (pick) {
                picking = true
                try {
                    chooseFolder("Save APK to")
                } finally {
                    picking = false
                } ?: return@launch
            } else {
                downloads()
            }
            // Checked again: a save may have started while the picker was open.
            if (apkSaves[app.packageName] is ApkSave.Saving) return@launch
            apkSaves[app.packageName] = ApkSave.Saving(ApkProgress(0, apks[app.packageName]?.totalBytes ?: 0))
            try {
                // Read again: the app may have been updated since the sheet showed its size.
                val info = d.apkInfo(app.packageName).also { apks[app.packageName] = it }
                val target = withContext(Dispatchers.IO) { freeApkTarget(dir, apkSaveName(app, info.split)) }
                apkSaves[app.packageName] = ApkSave.Saving(ApkProgress(0, info.totalBytes))
                d.pullApk(info, target) { done -> apkSaves[app.packageName] = ApkSave.Saving(ApkProgress(done, info.totalBytes)) }
                apkSaves[app.packageName] = ApkSave.Saved(target)
                notify("Saved ${target.fileName} to ${if (pick) dir.toString() else "Downloads"}")
            } catch (e: CancellationException) {
                apkSaves.remove(app.packageName)
                throw e
            } catch (e: Exception) {
                apkSaves.remove(app.packageName)
                notify("Could not save the APK of ${app.label}: ${e.message ?: e}")
            }
        }
    }

    private fun command(app: DeviceApp, done: String, failure: String, block: suspend DeviceApps.(DeviceApp) -> Unit) {
        val d = device ?: return
        if (app.packageName in busy) return
        busy = busy + app.packageName
        scope.launch {
            try {
                d.block(app)
                notify("$done ${app.label}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notify("$failure ${app.label}: ${e.message ?: e}")
            } finally {
                busy = busy - app.packageName
            }
        }
    }
}
