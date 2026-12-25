package com.programmersbox.scrcpyviewer.di

import com.programmersbox.scrcpyviewer.agent.Notice
import com.programmersbox.scrcpyviewer.agent.NoticeButton
import com.programmersbox.scrcpyviewer.repro.auto.asWrite
import com.programmersbox.scrcpyviewer.repro.auto.crashLines
import com.programmersbox.scrcpyviewer.agent.ChangeLevel
import com.programmersbox.scrcpyviewer.agent.withLevel
import com.programmersbox.scrcpyviewer.skins.SkinInbox
import com.programmersbox.scrcpyviewer.skins.SkinRepository
import com.programmersbox.scrcpyviewer.ui.theme.skin.skinImageMiddleAverage
import com.programmersbox.scrcpyviewer.ui.settings.NativeSettingsFileDialogs
import com.programmersbox.scrcpyviewer.ui.settings.SettingsFileDialogs
import com.programmersbox.scrcpyviewer.APP_VERSION
import com.programmersbox.scrcpyviewer.AppDataDir
import com.programmersbox.scrcpyviewer.Os
import com.programmersbox.scrcpyviewer.actions.ActionInbox
import com.programmersbox.scrcpyviewer.actions.ActionStore
import com.programmersbox.scrcpyviewer.actions.AgentConfigInstaller
import com.programmersbox.scrcpyviewer.actions.AiSkillInstaller
import com.programmersbox.scrcpyviewer.actions.macros.MacroRunner
import com.programmersbox.scrcpyviewer.actions.macros.stepInputOrNull
import com.programmersbox.scrcpyviewer.adb.AdbClient
import com.programmersbox.scrcpyviewer.agent.AgentAccess
import com.programmersbox.scrcpyviewer.agent.AgentActivity
import com.programmersbox.scrcpyviewer.agent.AgentBoard
import com.programmersbox.scrcpyviewer.agent.AgentCaptures
import com.programmersbox.scrcpyviewer.agent.AgentServer
import com.programmersbox.scrcpyviewer.agent.AgentToolConfigs
import com.programmersbox.scrcpyviewer.agent.AgentTools
import com.programmersbox.scrcpyviewer.agent.AgentToolsImpl
import com.programmersbox.scrcpyviewer.agent.AppAgentAccess
import com.programmersbox.scrcpyviewer.agent.BackgroundSessions
import com.programmersbox.scrcpyviewer.agent.ControlNotices
import com.programmersbox.scrcpyviewer.agent.DeviceWindows
import com.programmersbox.scrcpyviewer.agent.Notifier
import com.programmersbox.scrcpyviewer.agent.NucleusNotifier
import com.programmersbox.scrcpyviewer.agent.AgentGrants
import com.programmersbox.scrcpyviewer.agent.AppQuestionNotices
import com.programmersbox.scrcpyviewer.agent.AppQuestions
import com.programmersbox.scrcpyviewer.agent.PermissionGate
import com.programmersbox.scrcpyviewer.agent.followAgentPresence
import com.programmersbox.scrcpyviewer.agent.followAgentSettings
import com.programmersbox.scrcpyviewer.agent.plus
import com.programmersbox.scrcpyviewer.agent.takeBackControl
import com.programmersbox.scrcpyviewer.agent.tools.AdbAgentAdb
import com.programmersbox.scrcpyviewer.agent.tools.DatabaseRootRegistry
import com.programmersbox.scrcpyviewer.agent.tools.LogcatBufferRegistry
import com.programmersbox.scrcpyviewer.agent.tools.MirrorAgentSessions
import com.programmersbox.scrcpyviewer.agent.tools.MirrorControllerAgentMirror
import com.programmersbox.scrcpyviewer.agent.tools.PhoneDeps
import com.programmersbox.scrcpyviewer.agent.tools.sessionKind
import com.programmersbox.scrcpyviewer.agent.tools.sweepAgentDbCache
import com.programmersbox.scrcpyviewer.agent.tools.sweepAgentPushCache
import com.programmersbox.scrcpyviewer.agent.windowActivityFrom
import com.programmersbox.scrcpyviewer.ui.devices.deviceTitle
import com.programmersbox.scrcpyviewer.adb.DeviceTracker
import com.programmersbox.scrcpyviewer.BuildInfo
import com.programmersbox.scrcpyviewer.capture.InstallerCompanionSetup
import com.programmersbox.scrcpyviewer.inspect.ScreenDumper
import com.programmersbox.scrcpyviewer.inspect.UiAutomatorDumper
import com.programmersbox.scrcpyviewer.inspect.live.AdbClientLiveAdb
import com.programmersbox.scrcpyviewer.inspect.live.CompanionSetup
import com.programmersbox.scrcpyviewer.inspect.live.LiveLayout
import com.programmersbox.scrcpyviewer.inspect.live.PreferLiveDumper
import com.programmersbox.scrcpyviewer.inspect.live.followDevices
import com.programmersbox.scrcpyviewer.adb.DnsSdDiscovery
import com.programmersbox.scrcpyviewer.adb.WirelessAdb
import com.programmersbox.scrcpyviewer.adb.optionsKey
import com.programmersbox.scrcpyviewer.bugreport.BugReportJobs
import com.programmersbox.scrcpyviewer.bugreport.BugReportSaveDir
import com.programmersbox.scrcpyviewer.bugreport.BugReportCacheDir
import com.programmersbox.scrcpyviewer.bugreport.BugReportWindows
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceProcessorTool
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceSessions
import com.programmersbox.scrcpyviewer.traces.TraceLibrary
import com.programmersbox.scrcpyviewer.traces.TraceWindows
import com.programmersbox.scrcpyviewer.traces.TracesDir
import com.programmersbox.scrcpyviewer.traces.record.TraceRecordJobs
import com.programmersbox.scrcpyviewer.apps.AppIconCacheDir
import com.programmersbox.scrcpyviewer.apps.DeviceApps
import com.programmersbox.scrcpyviewer.bugreport.trace.TraceTool
import com.programmersbox.scrcpyviewer.capture.CertAuthority
import com.programmersbox.scrcpyviewer.emulator.EmulatorControl
import com.programmersbox.scrcpyviewer.emulator.EmulatorDownloads
import com.programmersbox.scrcpyviewer.emulator.EmulatorEnvironment
import com.programmersbox.scrcpyviewer.emulator.EmulatorLauncher
import com.programmersbox.scrcpyviewer.emulator.packages.PackageInstaller
import com.programmersbox.scrcpyviewer.emulator.packages.RemoteImages
import com.programmersbox.scrcpyviewer.info.DeviceInfoReader
import com.programmersbox.scrcpyviewer.links.LinkStore
import com.programmersbox.scrcpyviewer.media.AudioPlayer
import com.programmersbox.scrcpyviewer.media.DelayedVideoSink
import com.programmersbox.scrcpyviewer.media.VideoDecoder
import com.programmersbox.scrcpyviewer.presets.PresetStore
import com.programmersbox.scrcpyviewer.scrcpy.ScrcpySession
import com.programmersbox.scrcpyviewer.scrcpy.ServerLauncher
import com.programmersbox.scrcpyviewer.state.AppSettings
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.LogcatWrap
import com.programmersbox.scrcpyviewer.ui.mirror.logcat.SettingsLogcatWrap
import com.programmersbox.scrcpyviewer.state.DeviceOptionsStore
import com.programmersbox.scrcpyviewer.telemetry.CrashCapture
import com.programmersbox.scrcpyviewer.telemetry.PostHogTelemetry
import com.programmersbox.scrcpyviewer.telemetry.Telemetry
import com.programmersbox.scrcpyviewer.telemetry.TelemetryConfig
import com.programmersbox.scrcpyviewer.tools.BundledTools
import com.programmersbox.scrcpyviewer.ui.devices.DeviceSelection
import com.programmersbox.scrcpyviewer.ui.devices.SelectedDevice
import com.programmersbox.scrcpyviewer.ui.devices.info.DeviceInfoReaderFactory
import com.programmersbox.scrcpyviewer.ui.actions.ActionsNavigation
import com.programmersbox.scrcpyviewer.ui.navigation.RunManyNavigation
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorController
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.MirrorWindows
import com.programmersbox.scrcpyviewer.ui.mirror.network.CaptureRegistry
import com.programmersbox.scrcpyviewer.ui.mirror.arrange.WindowArranger
import com.programmersbox.scrcpyviewer.ui.mirror.follow.FollowRole
import com.programmersbox.scrcpyviewer.ui.mirror.follow.InputFollowing
import com.programmersbox.scrcpyviewer.ui.mirror.MirrorRequests
import com.programmersbox.scrcpyviewer.ui.navigation.MainWindowRequests
import com.programmersbox.scrcpyviewer.ui.navigation.TopLevelRoute
import com.programmersbox.scrcpyviewer.ui.mirror.OpenMirrors
import com.programmersbox.scrcpyviewer.ui.mirror.QuickActionsMemory
import com.programmersbox.scrcpyviewer.ui.mirror.ShellHistory
import com.programmersbox.scrcpyviewer.update.NucleusUpdateBackend
import com.programmersbox.scrcpyviewer.update.UpdateBackend
import com.programmersbox.scrcpyviewer.update.UpdateManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.koin.core.Koin
import org.koin.core.annotation.ComponentScan
import org.koin.core.annotation.Configuration
import org.koin.core.annotation.KoinApplication
import com.programmersbox.scrcpyviewer.ui.common.PcClipboard
import com.programmersbox.scrcpyviewer.ui.window.NativeScreenGeometry
import com.programmersbox.scrcpyviewer.ui.window.ScreenGeometry
import org.koin.core.annotation.Module
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Singleton
import org.koin.plugin.module.dsl.startKoin
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import com.programmersbox.scrcpyviewer.adb.ShellRunner
import com.programmersbox.scrcpyviewer.database.DeviceDatabases
import com.programmersbox.scrcpyviewer.database.RootProbe
import com.programmersbox.scrcpyviewer.ui.actions.ActionsModule
import com.programmersbox.scrcpyviewer.ui.devices.DevicesModule
import com.programmersbox.scrcpyviewer.runmany.PhoneJobs
import com.programmersbox.scrcpyviewer.runmany.RunManyEngine
import com.programmersbox.scrcpyviewer.runmany.RunManyModule
import com.programmersbox.scrcpyviewer.skins.editor.SkinsModule
import java.nio.file.Path
import java.nio.file.Paths

@KoinApplication
object ScrcpyKoinApp

/** Builds the adb client for the adb path. Given to Koin at start (tests give one that never runs adb). */
@Provided
fun interface AdbClientFactory {
    fun create(adbPath: () -> Path): AdbClient
}

/**
 * The HTTP client for Google's Android versions. A type of its own, so that nothing else gets this client by asking for
 * an [HttpClient].
 */
class AndroidVersionsClient(val http: HttpClient)

/** Discovery root: the modules below, each feature module's own, plus the `@KoinViewModel`s and `@Singleton`s still under `ui`. */
@Module(
    includes = [
        StorageModule::class, AdbModule::class, MirrorModule::class, UpdateModule::class, AgentModule::class,
        ActionsModule::class, DevicesModule::class, RunManyModule::class, SkinsModule::class, com.programmersbox.scrcpyviewer.repro.ReproModule::class,
    ],
)
@Configuration
@ComponentScan("com.programmersbox.scrcpyviewer.ui")
class AppModule

/** Files under [DataDir] and the bundled tools. */
@Module
class StorageModule {
    @Singleton
    fun appScope(): AppScope = AppScope()

    @Singleton
    fun appSettings(@Provided dataDir: DataDir): AppSettings = AppSettings(dataDir.path.resolve("settings.json"))

    /** The user's skins folder and the sample skins; Main starts its watcher. */
    @Singleton
    fun skinRepository(@Provided dataDir: DataDir, scope: AppScope): SkinRepository =
        SkinRepository(dataDir.path.resolve("skins"), scope, imageColor = ::skinImageMiddleAverage)

    /** The pickers the Settings view model opens (skin import and export). */
    @Singleton
    fun settingsFileDialogs(): SettingsFileDialogs = NativeSettingsFileDialogs()

    /** One wrap switch for the whole app, so every window's logcat views share and save it. */
    @Singleton
    fun logcatWrap(settings: AppSettings): LogcatWrap = SettingsLogcatWrap(settings)

    @Singleton
    fun presetStore(@Provided dataDir: DataDir, scope: AppScope, telemetry: Telemetry): PresetStore =
        PresetStore(dataDir.path.resolve("presets.json"), scope, telemetry)

    @Singleton
    fun actionStore(@Provided dataDir: DataDir): ActionStore = ActionStore(dataDir.path.resolve("actions.json"))

    @Singleton
    fun linkStore(@Provided dataDir: DataDir): LinkStore = LinkStore(dataDir.path.resolve("links.json"))

    /** Agents' accessibility checks, shared by the agent tools and every mirror window's Inspect tab. */
    @Singleton
    fun inspectFindings(): com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectFindings =
        com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectFindings()

    @Singleton
    fun sendStore(@Provided dataDir: DataDir): com.programmersbox.scrcpyviewer.send.SendStore =
        com.programmersbox.scrcpyviewer.send.SendStore(dataDir.path.resolve("send.json"))

    /** Watches `actions-inbox` for action files AI tools drop in; `main()` starts it. */
    @Singleton
    fun actionInbox(@Provided dataDir: DataDir, store: ActionStore): ActionInbox =
        ActionInbox(dataDir.path.resolve("actions-inbox"), store)

    /** Watches `skins-inbox` for skins AI tools drop in, adds clean ones and picks them; `main()` starts it. */
    @Singleton
    fun skinInbox(@Provided dataDir: DataDir, skins: SkinRepository, settings: AppSettings): SkinInbox =
        SkinInbox(dataDir.path.resolve("skins-inbox"), skins, settings)

    @Singleton
    fun aiSkillInstaller(@Provided dataDir: DataDir): AiSkillInstaller = AiSkillInstaller(
        Path.of(System.getProperty("user.home")),
        dataDir.path.resolve("actions-inbox"),
        dataDir.path.resolve("actions.json"),
        dataDir.path.resolve("skins-inbox"),
        dataDir.path.resolve("skins"),
    )

    @Singleton
    fun deviceOptions(@Provided dataDir: DataDir, presets: PresetStore, scope: AppScope): DeviceOptionsStore =
        DeviceOptionsStore(dataDir.path.resolve("devices.json"), presets, scope)

    /** Where taken bug reports are saved. */
    @Singleton
    fun bugReportSaveDir(): BugReportSaveDir =
        BugReportSaveDir(Path.of(System.getProperty("user.home"), "Downloads", "Scrcpy Vwr", "Bug reports"))

    /** Where recorded traces are saved. */
    @Singleton
    fun tracesDir(): TracesDir =
        TracesDir(Path.of(System.getProperty("user.home"), "Downloads", "Scrcpy Vwr", "Traces"))

    @Singleton
    fun traceLibrary(
        dir: TracesDir,
        reportsDir: BugReportSaveDir,
        cacheDir: BugReportCacheDir,
        windows: BugReportWindows,
        settings: AppSettings,
        scope: AppScope,
    ): TraceLibrary = TraceLibrary(
        dir, reportsDir, cacheDir, windows.recent, settings, scope,
        openReports = { windows.open.value.map { it.zip } },
    )

    /** Where the Apps tab caches app icons. */
    @Singleton
    fun appIconCacheDir(@Provided dataDir: DataDir): AppIconCacheDir = AppIconCacheDir(dataDir.path.resolve("app-icons"))

    /** Where opened reports keep their extracted main text. */
    @Singleton
    fun bugReportCacheDir(@Provided dataDir: DataDir): BugReportCacheDir = BugReportCacheDir(dataDir.path.resolve("bugreports-cache"))

    /** The capture CA (network capture); its key never leaves `capture/` in the data dir. */
    @Singleton
    fun certAuthority(@Provided dataDir: DataDir): CertAuthority = CertAuthority(dataDir.path.resolve(CertAuthority.DIR_NAME))

    @Singleton
    fun bundledTools(@Provided dataDir: DataDir): BundledTools = BundledTools(dataDir = dataDir.path)

    /**
     * Perfetto's trace processor, downloaded (after asking) on first use. App-wide: one download at a time, and every
     * report window joins it. No request timeout, as the binary is about 15 MB; connect and read stalls still fail.
     * Also bound as [TraceTool], which Settings and the report windows ask for.
     */
    @Singleton(binds = [TraceTool::class])
    fun traceProcessorTool(@Provided dataDir: DataDir): TraceProcessorTool = TraceProcessorTool(
        client = HttpClient(CIO) {
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                socketTimeoutMillis = 30_000
            }
        },
        dir = dataDir.path.resolve("tools").resolve("trace_processor"),
    )

    /** Loaded traces, shared by the Traces panel and trace windows: one processor per trace. */
    @Singleton
    fun traceSessions(tool: TraceTool, scope: AppScope): TraceSessions = TraceSessions(tool, scope)

    /** The open trace windows (hosted in `Main.kt`); each holds its own handle on [TraceSessions]. */
    @Singleton
    fun traceWindows(sessions: TraceSessions): TraceWindows = TraceWindows(sessions)

    /** [Telemetry.Noop] in a build without a key: no files under `telemetry/` and no HTTP client. `main()` starts it. */
    @Singleton
    fun telemetry(@Provided config: TelemetryConfig, @Provided dataDir: DataDir, settings: AppSettings, scope: AppScope): Telemetry =
        if (config.enabled) PostHogTelemetry(config, dataDir.path, settings, scope) else Telemetry.Noop
}

/** The adb client, the device list and Wi-Fi debugging. */
@Module
class AdbModule {
    @Singleton
    fun adbClient(factory: AdbClientFactory, settings: AppSettings, tools: BundledTools): AdbClient = factory.create {
        settings.settings.value.adbPathOverride?.let { Paths.get(it) } ?: tools.adbExecutable()
    }

    @Singleton
    fun deviceTracker(client: AdbClient, scope: AppScope, telemetry: Telemetry): DeviceTracker =
        DeviceTracker(client, scope, telemetry = telemetry)

    /**
     * Radios a Whole phone Offline turned off and the app never turned back on (it died, or the phone left before
     * the restore): each phone with an entry gets them back each time it comes online, unless a window in this run
     * still holds them off on purpose. A failed try is tried again the next time the phone comes back.
     */
    @Singleton(createdAtStart = true)
    fun radioRepair(@Provided dataDir: DataDir, tracker: DeviceTracker, client: AdbClient, scope: AppScope): com.programmersbox.scrcpyviewer.capture.RadioRepair {
        val repair = com.programmersbox.scrcpyviewer.capture.RadioRepair(dataDir.path.resolve("network-radios.json"))
        scope.launch {
            // The serials online at the last update: a phone that comes back online is tried again.
            var online = emptySet<String>()
            tracker.devices.collect { devices ->
                val now = devices.filter { it.state == com.programmersbox.scrcpyviewer.adb.DeviceState.Device }.map { it.serial }.toSet()
                val arrived = now - online
                online = now
                for (d in devices.filter { it.serial in arrived }) {
                    if (repair.pending(d.serial) == null) continue
                    if (com.programmersbox.scrcpyviewer.capture.RadiosAtExit.holds(d.serial)) continue
                    val shell = com.programmersbox.scrcpyviewer.adb.ShellRunner(client, d.serial)
                    launch { runCatching { repair.repair(d.serial, com.programmersbox.scrcpyviewer.capture.AdbPhoneRadios { shell.run(it).output }) } }
                }
            }
        }
        return repair
    }

    /**
     * The companion's live layout, one connection per phone, kept in step with the device list. Off and unused unless
     * the service is on for a phone.
     */
    @Singleton(createdAtStart = true)
    fun liveLayout(client: AdbClient, tracker: DeviceTracker, settings: AppSettings, companion: CompanionSetup, scope: AppScope): LiveLayout {
        // Looked up on first use, off the main thread: getLocalHost can wait seconds on DNS, and Koin starts on main.
        val computer by lazy { runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrDefault("") }
        return LiveLayout(
            adb = AdbClientLiveAdb(client),
            scope = scope,
            computer = { computer },
            offOnDisconnect = { settings.settings.value.liveLayoutOffOnDisconnect },
            appVersion = com.programmersbox.scrcpyviewer.APP_VERSION,
            companion = companion,
        ).also { live -> scope.followDevices(live, tracker.devices) }
    }

    /** Every layout read in the app: live when the companion's service is on for the phone, else `uiautomator dump`. */
    @Singleton
    fun screenDumper(live: LiveLayout, client: AdbClient): ScreenDumper = PreferLiveDumper(live, UiAutomatorDumper(client::shell))

    @Singleton
    fun companionSetup(client: AdbClient, tools: BundledTools): CompanionSetup = InstallerCompanionSetup(
        installer = { serial ->
            com.programmersbox.scrcpyviewer.capture.CompanionInstaller(
                client, ShellRunner(client, serial), serial,
                tools.companionApkOrNull ?: java.nio.file.Path.of("scrcpy-vwr-capture.apk"),
                BuildInfo.COMPANION_VERSION_CODE.toInt(),
            )
        },
        hasLayoutService = { serial ->
            com.programmersbox.scrcpyviewer.capture.listsLayoutService(
                client.shell(serial, "dumpsys package ${com.programmersbox.scrcpyviewer.capture.COMPANION_PACKAGE}"),
            )
        },
    )

    /** The device selected on the Devices screen; Presets applies to it. Never an emulator still booting. */
    @Singleton(binds = [SelectedDevice::class])
    fun deviceSelection(tracker: DeviceTracker, launcher: EmulatorLauncher, scope: AppScope): DeviceSelection =
        DeviceSelection(tracker.devices, tracker.connected, scope, hidden = launcher.bootingSerials)

    /**
     * Run on many's current run and picks; app-wide so leaving the screen neither stops a run nor forgets the picks.
     * Leaves out emulators still booting, as the Devices screen does.
     */
    @Singleton
    fun runManyEngine(tracker: DeviceTracker, launcher: EmulatorLauncher, jobs: PhoneJobs, scope: AppScope): RunManyEngine =
        RunManyEngine(tracker.devices, launcher.bootingSerials, jobs, scope)

    /** Readers for the Devices screen's Info tab, one per selected device. */
    @Singleton
    fun deviceInfoReaderFactory(client: AdbClient): DeviceInfoReaderFactory =
        DeviceInfoReaderFactory { DeviceInfoReader(client, it) }

    /**
     * Starts, watches and stops emulators; app-wide so a boot carries on (and still mirrors) on any screen. Created at
     * start so emulators left running by the last quit are matched (and listed as Running) right away.
     */
    @Singleton(createdAtStart = true)
    fun emulatorLauncher(
        client: AdbClient,
        tracker: DeviceTracker,
        settings: AppSettings,
        mirrors: MirrorRequests,
        @Provided dataDir: DataDir,
        scope: AppScope,
        telemetry: Telemetry,
        @Provided environment: EmulatorEnvironment,
    ): EmulatorLauncher = EmulatorLauncher(
        adb = client,
        devices = tracker.devices,
        settings = settings,
        mirrors = mirrors,
        logDir = dataDir.path.resolve("emulator-logs"),
        scope = scope,
        telemetry = telemetry,
        realArch = environment.realArch,
    )

    /** No request timeout, as an Android version is 1 to 2 GB; connect and read stalls still fail. */
    @Singleton
    fun androidVersionsClient(): AndroidVersionsClient = AndroidVersionsClient(
        HttpClient(CIO) {
            install(HttpTimeout) {
                connectTimeoutMillis = 15_000
                socketTimeoutMillis = 30_000
            }
        },
    )

    /** The Android versions Google offers; app-wide so the lists are only loaded once in a session. */
    @Singleton
    fun remoteImages(client: AndroidVersionsClient): RemoteImages = RemoteImages(client.http)

    /** New emulators and the downloads they wait for; app-wide so a download carries on whatever screen is shown. */
    @Singleton
    fun emulatorDownloads(client: AndroidVersionsClient, launcher: EmulatorLauncher, scope: AppScope): EmulatorDownloads =
        EmulatorDownloads(PackageInstaller(client.http), launcher, scope)

    /** Creates, starts and deletes emulators; app-wide as AI agents do that with no Devices screen open. */
    @Singleton
    fun emulatorControl(
        launcher: EmulatorLauncher,
        downloads: EmulatorDownloads,
        settings: AppSettings,
        @Provided environment: EmulatorEnvironment,
        images: RemoteImages,
        scope: AppScope,
    ): EmulatorControl = EmulatorControl(launcher, downloads, settings, environment, images::load, scope)

    /** Bug reports being taken; app-wide so a report carries on whatever window or screen is shown. */
    @Singleton
    fun bugReportJobs(client: AdbClient, scope: AppScope, saveDir: BugReportSaveDir, telemetry: Telemetry): BugReportJobs =
        BugReportJobs(client, scope, saveDir, telemetry)

    /** The Repros tab's list: the .vwrrepro files in Downloads/Scrcpy Vwr, where repros are saved. */
    @Singleton
    fun reproLibrary(saveDir: BugReportSaveDir, scope: AppScope): com.programmersbox.scrcpyviewer.repro.library.ReproLibrary =
        com.programmersbox.scrcpyviewer.repro.library.ReproLibrary(saveDir.path.parent, scope)

    /** Steps opened as a macro from a repro: to that phone's mirror window, or to the library. */
    @Singleton
    fun macroDrafts(store: ActionStore, scope: AppScope): com.programmersbox.scrcpyviewer.macros.MacroDrafts =
        com.programmersbox.scrcpyviewer.macros.MacroDrafts(store, scope)

    /** The open repro windows; each extracts its repro under the bug reports' cache. */
    @Singleton
    fun reproWindows(cacheDir: BugReportCacheDir): com.programmersbox.scrcpyviewer.repro.open.ReproWindows =
        com.programmersbox.scrcpyviewer.repro.open.ReproWindows(cacheDir.path.resolve("repro"))

    /** Repros save beside the bug reports' folder: Downloads/Scrcpy Vwr. */
    @Singleton
    fun reproSaver(
        client: AdbClient,
        dumper: ScreenDumper,
        saveDir: BugReportSaveDir,
        library: com.programmersbox.scrcpyviewer.repro.library.ReproLibrary,
    ): com.programmersbox.scrcpyviewer.repro.ReproSaver =
        // A save shows in the Repros tab at once, even while the tab is on screen.
        com.programmersbox.scrcpyviewer.repro.ReproSaver(
            com.programmersbox.scrcpyviewer.repro.ReproReads(client::shell, dump = dumper::dump), saveDir.path.parent, onSaved = { library.refresh() },
        )

    /** Repros saved without the sheet: auto-save on a crash, and the save_repro agent tool. */
    @Singleton
    fun reproSaves(
        keepers: com.programmersbox.scrcpyviewer.repro.ReproKeepers,
        appSettings: AppSettings,
        scope: AppScope,
        registry: CaptureRegistry,
        saver: com.programmersbox.scrcpyviewer.repro.ReproSaver,
    ): com.programmersbox.scrcpyviewer.repro.auto.ReproSaves = com.programmersbox.scrcpyviewer.repro.auto.ReproSaves(
        keepers,
        appSettings.settings.map { it.repro }.stateIn(scope, SharingStarted.Eagerly, appSettings.settings.value.repro),
        registry,
        saver.asWrite(),
    )

    /** Saves a repro when an app on a mirrored phone crashes, and says so in a notification with Open. */
    @Singleton
    fun reproAutoSave(
        saves: com.programmersbox.scrcpyviewer.repro.auto.ReproSaves,
        appSettings: AppSettings,
        scope: AppScope,
        client: AdbClient,
        notifier: Notifier,
        windows: com.programmersbox.scrcpyviewer.repro.open.ReproWindows,
    ): com.programmersbox.scrcpyviewer.repro.auto.ReproAutoSave = com.programmersbox.scrcpyviewer.repro.auto.ReproAutoSave(
        saves,
        appSettings.settings.map { it.repro }.stateIn(scope, SharingStarted.Eagerly, appSettings.settings.value.repro),
        { file, app ->
            notifier.show(
                Notice(
                    "Saved a repro of the crash in $app", file.fileName.toString(),
                    listOf(NoticeButton("Open") { windows.open(file) }),
                ) { windows.open(file) },
            )
        },
        { serial -> client.crashLines(serial) },
        saveScope = scope,
    )

    /** Open report windows and Recent. Created at start: it must hear every finished job, and those are not replayed. */
    @Singleton(createdAtStart = true)
    fun bugReportWindows(
        settings: AppSettings,
        jobs: BugReportJobs,
        scope: AppScope,
        cacheDir: BugReportCacheDir,
        telemetry: Telemetry,
    ): BugReportWindows = BugReportWindows(settings, jobs, scope, cacheDir, telemetry)

    /** Traces being recorded; app-wide so a recording carries on whatever window or screen is shown. */
    @Singleton
    fun traceRecordJobs(client: AdbClient, tools: BundledTools, scope: AppScope, dir: TracesDir, settings: AppSettings): TraceRecordJobs =
        TraceRecordJobs(client, { serial -> DeviceApps(client, serial, { tools.serverJarOrNull }, tools.serverVersion) }, scope, dir, settings)

    @Singleton
    fun wirelessAdb(client: AdbClient, mirrors: Lazy<MirrorController>): WirelessAdb = WirelessAdb(
        client,
        extraDiscovery = if (Os.isMac) DnsSdDiscovery()::services else null,
        // Restarting adb ends every mirror session, so only do it unasked while none is open.
        canRestartServer = { mirrors.value.open.value.isEmpty() },
    )
}

/** Mirror sessions and the requests that open them. */
@Module
class MirrorModule {
    /** Where the screens are, from the OS (NSScreen, EnumDisplayMonitors); no AWT. */
    @Singleton
    fun screenGeometry(): ScreenGeometry = NativeScreenGeometry

    /** The computer's clipboard; the main window binds it (see Main.kt). */
    @Singleton
    fun pcClipboard(): PcClipboard = PcClipboard()

    @Singleton
    fun mirrorRequests(): MirrorRequests = MirrorRequests()

    /** Mirror windows ask the main window to open the Actions screen through this. */
    @Singleton
    fun actionsNavigation(): ActionsNavigation = ActionsNavigation()

    /** Devices and other screens ask the main window to open Run on many through this. */
    @Singleton
    fun runManyNavigation(): RunManyNavigation = RunManyNavigation()

    /** The tray menu asks for the main window (and a rail destination) through this. */
    @Singleton
    fun mainWindowRequests(): MainWindowRequests = MainWindowRequests()

    /** Typed shell commands, shared by every mirror window's console. */
    @Singleton
    fun shellHistory(): ShellHistory = ShellHistory()

    /** Quick actions state kept for the life of the app across mirror windows (toggles, last values, last tab). */
    @Singleton
    fun quickActionsMemory(): QuickActionsMemory = QuickActionsMemory()

    @Singleton
    fun openMirrors(mirrors: Lazy<MirrorController>): OpenMirrors = OpenMirrors { mirrors.value.open.value.keys }

    @Singleton
    fun macroRunner(mirrors: Lazy<MirrorController>, adb: AdbClient, dumper: ScreenDumper): MacroRunner =
        MacroRunner({ mirrors.value.open.value[it]?.stepInputOrNull() }, adb::shell, dumper = dumper)

    @Singleton
    fun serverLauncher(client: AdbClient, tools: BundledTools): ServerLauncher = ServerLauncher(client, tools)

    /** Open mirror sessions; they run on [AppScope], so they live until their window or the app is closed. */
    @Singleton
    fun mirrorController(
        scope: AppScope,
        tracker: DeviceTracker,
        deviceOptions: DeviceOptionsStore,
        serverLauncher: ServerLauncher,
        settings: AppSettings,
        clipboard: PcClipboard,
        following: Lazy<InputFollowing>,
        telemetry: Telemetry,
    ): MirrorController {
        fun optionsKey(serial: String) = tracker.devices.value.firstOrNull { it.serial == serial }?.optionsKey() ?: serial
        return MirrorController(
            scope = scope,
            devices = tracker.devices,
            optionsFor = { serial -> deviceOptions.workingSet(optionsKey(serial)).value.values },
            newSession = { serial, values ->
                ScrcpySession(
                    serial, values, serverLauncher,
                    decoderFactory = { meta, session ->
                        // video-buffer delays what is shown, not what is recorded (the recorder is another sink).
                        // A failure on the buffer's thread fails the session too (see ScrcpySession.videoPlaybackFailed).
                        DelayedVideoSink.forOptions(
                            VideoDecoder(meta.codecId, session::publishFrame, session::publishFps), values, session::videoPlaybackFailed,
                        )
                    },
                    audioFactory = { codecId, _ -> AudioPlayer.forOptions(codecId, values) },
                    scope = scope,
                    captureDir = { Paths.get(settings.settings.value.captureDir) },
                    telemetry = telemetry,
                )
            },
            setClipboard = clipboard::setText,
            // Lazy: InputFollowing is built on this controller's open sessions.
            clipboardMuted = { following.value.roleOf(it) is FollowRole.Follower },
            telemetry = telemetry,
            usesPreset = { serial -> deviceOptions.effectiveBasePresetId(optionsKey(serial)) != null },
            advancedOptions = { settings.settings.value.advancedDeviceOptions },
        )
    }

    /** Every mirror window's network capture by serial, for app quit (and other front ends); runs stops on [AppScope]. */
    @Singleton
    fun captureRegistry(scope: AppScope): CaptureRegistry = CaptureRegistry(scope)

    /** The open mirror windows (handles and layout info) for Arrange mirror windows; each window registers itself. */
    @Singleton
    fun mirrorWindows(): MirrorWindows = MirrorWindows()

    /** Arrange mirror windows: moves the registered windows into a layout, and keeps them tiled. */
    @Singleton
    fun windowArranger(
        windows: MirrorWindows,
        screens: ScreenGeometry,
        settings: AppSettings,
        scope: AppScope,
        telemetry: Telemetry,
    ): WindowArranger = WindowArranger(
        windows = windows,
        screens = screens,
        animateWindows = { settings.settings.value.animateMirrorWindows },
        scope = scope,
        telemetry = telemetry,
    )

    /** The app-wide follow link between mirror windows; pruned as mirrors close. */
    @Singleton
    fun inputFollowing(mirrors: MirrorController, scope: AppScope, telemetry: Telemetry): InputFollowing =
        InputFollowing(mirrors.open, scope, telemetry)
}

/** App updates, through Nucleus' updater ([UpdateBackend]). */
@Module
class UpdateModule {
    /** Lives as long as the app: the popup, the badge and Settings share it, and `main()` quits on Installing. */
    @Singleton
    fun updateManager(
        backend: UpdateBackend,
        @Provided dataDir: DataDir,
        scope: AppScope,
        settings: AppSettings,
        tools: BundledTools,
        telemetry: Telemetry,
    ): UpdateManager {
        // 1.5.0's own updater downloaded installers and helper scripts here; Nucleus caches in "update-cache".
        runCatching { dataDir.path.resolve(LEGACY_UPDATES_DIR).toFile().deleteRecursively() }
        return UpdateManager(
            backend = backend,
            scope = scope,
            // Stop the adb server before installing only when it is the app's own adb.
            bundledAdbInUse = { if (settings.settings.value.adbPathOverride == null) tools.adbExecutable() else null },
            autoDownload = settings.settings.map { it.autoDownloadUpdates }
                .stateIn(scope, SharingStarted.Eagerly, settings.settings.value.autoDownloadUpdates),
            telemetry = telemetry,
        )
    }

    private companion object {
        const val LEGACY_UPDATES_DIR = "updates"
    }
}

/** The local MCP server AI agents connect to (Settings › AI), and what they did. */
@Module
class AgentModule {
    /** In memory only: cleared on quit. */
    @Singleton
    fun agentActivity(): AgentActivity = AgentActivity()

    /** The mirror windows' Logcat tabs; agents read them before asking the phone. */
    @Singleton
    fun logcatBuffers(): LogcatBufferRegistry = LogcatBufferRegistry()

    /** The mirror windows' Data tabs; agents use `su` only where the user granted root there. */
    @Singleton
    fun databaseRoots(): DatabaseRootRegistry = DatabaseRootRegistry()

    /** What agents read of the captures. */
    @Singleton
    fun agentCaptures(
        registry: CaptureRegistry,
        tracker: DeviceTracker,
        settings: AppSettings,
        mirrors: Lazy<MirrorController>,
    ): AgentCaptures = AgentCaptures(
        registry, { tracker.devices.value }, { settings.settings.value.agent }, Dispatchers.IO,
        sessionOf = { serial -> mirrors.value.sessionKind(serial)?.wire },
    )

    /** Agents' questions about emulators, for the main window. */
    @Singleton
    fun appQuestions(): AppQuestions = AppQuestions()

    /** Those questions as system notifications while the main window isn't in front; it says when it is. */
    @Singleton
    fun appQuestionNotices(
        questions: AppQuestions,
        notifier: Notifier,
        mainWindow: MainWindowRequests,
        scope: AppScope,
    ): AppQuestionNotices = AppQuestionNotices(notifier, questions::answer) { mainWindow.show(TopLevelRoute.Devices) }
        .also { notices -> scope.launch { notices.follow(questions.current) } }

    /**
     * Each change tool's Off / Ask / Allow for agent control; the mirror window's banner takes grants back through it,
     * and a prompt's "Always allow" sets the tool to Allow here.
     */
    @Singleton
    fun permissionGate(
        windows: DeviceWindows,
        settings: AppSettings,
        notices: ControlNotices,
        board: AgentBoard,
        questions: AppQuestions,
    ): PermissionGate =
        PermissionGate(
            { settings.settings.value.agent }, windows, events = notices + board,
            alwaysAllow = { s -> settings.update { it.copy(agent = it.agent.withLevel(s, ChangeLevel.Allow)) } },
            questions = questions,
        )

    /** The gate as the mirror window sees it (its banner's Take back). */
    @Singleton
    fun agentGrants(gate: PermissionGate): AgentGrants = gate

    /** What every agent controls right now, for the Agents screen. */
    @Singleton
    fun agentBoard(
        server: Lazy<AgentServer>,
        background: BackgroundSessions,
        registry: CaptureRegistry,
        tracker: DeviceTracker,
        scope: AppScope,
    ): AgentBoard = AgentBoard(
        // The server needs the gate, which needs this board: read its sessions on first collect.
        sessions = flow { emitAll(server.value.sessions) },
        background = background.sessions,
        windowActivity = windowActivityFrom(registry.controllers) { it.agentActivity },
        deviceName = { serial -> deviceName(tracker, serial) },
        scope = scope,
    )

    /** Sessions agents run with no mirror window; their permission question is a system notification. */
    @Singleton
    fun backgroundSessions(
        mirrors: MirrorController,
        tracker: DeviceTracker,
        notifier: Notifier,
        mainWindow: MainWindowRequests,
        scope: AppScope,
    ): BackgroundSessions = BackgroundSessions(
        mirrors,
        deviceName = { serial -> deviceName(tracker, serial) },
        notifier = notifier,
        onShowAgents = { serial -> mainWindow.showAgents(serial) },
        scope = scope,
    )

    /** Where the user oversees each phone an agent works on: its mirror window, else its background session. */
    @Singleton
    fun deviceWindows(registry: CaptureRegistry, background: BackgroundSessions): DeviceWindows = registry + background

    /** System notifications (agent control). */
    @Singleton
    fun notifier(): Notifier = NucleusNotifier()

    /** A system notification when an agent takes or loses control of a phone (Settings › AI › Overview). */
    @Singleton
    fun controlNotices(
        settings: AppSettings,
        notifier: Notifier,
        tracker: DeviceTracker,
        windows: MirrorWindows,
        mirrors: Lazy<MirrorController>,
        registry: CaptureRegistry,
        background: BackgroundSessions,
        gate: Lazy<PermissionGate>,
        mainWindow: MainWindowRequests,
    ): ControlNotices = ControlNotices(
        enabled = { settings.settings.value.agent.notifyControl },
        notifier = notifier,
        deviceName = { serial -> deviceName(tracker, serial) },
        // An Allow on a background session's notification is the user's own action too.
        windowInFront = { serial -> windows.isFocused(serial) || background.allowedRecently(serial) },
        showWindow = { serial -> mirrors.value.showWindow(serial) },
        // As Agents' Take back: a background session ends only with its last agent (saving the recording); a mirror
        // window runs its chip's Take back. The gate needs these notices, so it is read when a button is pressed.
        takeBack = { serial, tool ->
            takeBackControl(serial, tool, gate.value, background) { s, t ->
                registry.controller(s)?.let { it.requestTakeBack(t); true } ?: false
            }
        },
        inBackground = { serial -> serial in mirrors.value.background.value },
        showAgents = { serial -> mainWindow.showAgents(serial) },
    )

    private fun deviceName(tracker: DeviceTracker, serial: String): String =
        tracker.devices.value.firstOrNull { it.serial == serial }?.let(::deviceTitle) ?: serial

    @Singleton
    fun agentTools(
        captures: AgentCaptures,
        gate: PermissionGate,
        registry: CaptureRegistry,
        settings: AppSettings,
        adb: AdbClient,
        tracker: DeviceTracker,
        bugReports: BugReportJobs,
        saveDir: BugReportSaveDir,
        actions: ActionStore,
        @Provided dataDir: DataDir,
        logcat: LogcatBufferRegistry,
        databaseRoots: DatabaseRootRegistry,
        mirrors: Lazy<MirrorController>,
        following: Lazy<InputFollowing>,
        scope: AppScope,
        windows: DeviceWindows,
        background: BackgroundSessions,
        sends: com.programmersbox.scrcpyviewer.send.SendStore,
        inspectFindings: com.programmersbox.scrcpyviewer.ui.mirror.inspect.InspectFindings,
        macroRunner: com.programmersbox.scrcpyviewer.actions.macros.MacroRunner,
        reproSaves: com.programmersbox.scrcpyviewer.repro.auto.ReproSaves,
        dumper: ScreenDumper,
        emulators: EmulatorControl,
    ): AgentTools {
        val dbCache = dataDir.path.resolve(PhoneDeps.DB_CACHE)
        // db_query's private copies from the last run go at start, off the UI thread, as the Data tab's do.
        val pushCache = dataDir.path.resolve(PhoneDeps.PUSH_CACHE)
        // push_file's temp copies left by a crash mid-push go too.
        scope.launch(Dispatchers.IO) {
            sweepAgentDbCache(dbCache)
            sweepAgentPushCache(pushCache)
        }
        return AgentToolsImpl(
            captures, gate, registry, { settings.settings.value.agent }, APP_VERSION,
            phone = PhoneDeps(
                adb = AdbAgentAdb(adb),
                devices = { tracker.devices.value },
                bugReports = bugReports,
                bugReportDir = { saveDir.path },
                cacheDir = { dataDir.path.resolve("agent-cache") },
                actions = { actions.actions.value },
                logcat = logcat,
                mirror = MirrorControllerAgentMirror(mirrors, following),
                captureDir = { Path.of(settings.settings.value.captureDir) },
                agentDownloads = { Path.of(System.getProperty("user.home"), "Downloads", "Scrcpy Vwr", "agent") },
                databases = { serial -> DeviceDatabases(adb, ShellRunner(adb, serial), serial) },
                rootProbe = { serial -> RootProbe(ShellRunner(adb, serial)) },
                grantedRoot = databaseRoots::granted,
                dbCacheDir = { dbCache },
                pushCacheDir = { pushCache },
                sends = sends,
                inspectFindings = inspectFindings,
                macros = macroRunner,
                repros = reproSaves,
                dumper = dumper,
                emulators = emulators,
            ),
            windows = windows,
            sessions = MirrorAgentSessions(mirrors, background) { serial -> deviceName(tracker, serial) },
        )
    }

    /** Connect a tool: writes the server into each AI tool's user settings under the home folder. */
    @Singleton
    fun agentToolConfigs(): AgentToolConfigs = AgentConfigInstaller(
        Path.of(System.getProperty("user.home")),
        codexHome = System.getenv("CODEX_HOME")?.takeIf { it.isNotBlank() }?.let { Path.of(it) },
    )

    /** What Settings › AI shows of the agent server. */
    @Singleton
    fun agentAccess(server: AgentServer, activity: AgentActivity, configs: AgentToolConfigs): AgentAccess =
        AppAgentAccess(server, activity, configs)

    /** Follows Settings › AI once `main()` calls [AgentServer.followSettings]; stopped by the app's shutdown. */
    @Singleton
    fun agentServer(
        settings: AppSettings,
        tools: AgentTools,
        activity: AgentActivity,
        scope: AppScope,
        registry: CaptureRegistry,
        gate: PermissionGate,
        notifier: Notifier,
    ): AgentServer =
        AgentServer(
            settings = settings.settings.map { it.agent }.stateIn(scope, SharingStarted.Eagerly, settings.settings.value.agent),
            tools = tools,
            activity = activity,
            appVersion = APP_VERSION,
            toolsInUse = registry::agentToolsInUse,
        ).also { server ->
            // An agent's control ends when it leaves or access turns off; the first agent asks to notify (macOS).
            scope.followAgentPresence(
                server.sessions, settings.settings.map { it.agent.enabled }, gate,
                onAgents = { if (settings.settings.value.agent.notifyControl) notifier.prepare() },
            )
            scope.followAgentSettings(settings.settings.map { it.agent }, gate)
        }
}

/** Where Nucleus keeps the last downloaded installer, the base for the next differential download. */
private const val UPDATE_CACHE_DIR = "update-cache"

/**
 * Starts the app's Koin graph and opens a mirror window for each [MirrorRequests] serial. Tests pass their own
 * [dataDir], an [adbClientFactory], an [updateBackend] and [TelemetryConfig.Disabled] so no adb server, device or
 * network is touched; they call `stopKoin()` when done.
 */
fun startAppKoin(
    dataDir: Path = AppDataDir.root(),
    adbClientFactory: AdbClientFactory = AdbClientFactory { AdbClient(adbPath = it) },
    updateBackend: UpdateBackend = NucleusUpdateBackend(cacheDir = dataDir.resolve(UPDATE_CACHE_DIR)),
    emulatorEnvironment: EmulatorEnvironment = EmulatorEnvironment.system(),
    telemetryConfig: TelemetryConfig = TelemetryConfig.fromBuildInfo(),
): Koin {
    val koin = startKoin<ScrcpyKoinApp> {
        koin.declare(DataDir(dataDir))
        koin.declare(adbClientFactory)
        koin.declare(updateBackend)
        koin.declare(emulatorEnvironment)
        koin.declare(telemetryConfig)
    }.koin
    val mirrors = koin.get<MirrorController>()
    koin.get<AppScope>().launch { koin.get<MirrorRequests>().collect { mirrors.open(it) } }
    return koin
}
