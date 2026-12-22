package com.programmersbox.scrcpyviewer.ui.settings

import com.programmersbox.scrcpyviewer.ui.common.revealInFolder
import com.programmersbox.scrcpyviewer.skins.SkinId
import com.programmersbox.scrcpyviewer.ui.common.openExternally
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import com.programmersbox.scrcpyviewer.ui.common.LocalReduceMotion
import com.programmersbox.scrcpyviewer.ui.common.LocalSnackbarHostState
import com.programmersbox.scrcpyviewer.ui.common.itemSwitchTransform
import com.programmersbox.scrcpyviewer.ui.common.rememberPickerGuard
import com.programmersbox.scrcpyviewer.ui.common.switchDirection
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.lerp
import com.programmersbox.scrcpyviewer.ui.common.layoutFraction
import androidx.compose.ui.unit.dp
import com.programmersbox.scrcpyviewer.ui.update.UpdateUiState
import com.programmersbox.scrcpyviewer.ui.update.UpdateViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.nio.file.Paths

/** About's "Open-source licenses" opens the licenses this long after About starts closing. */
internal const val ABOUT_TO_LICENSES_DELAY_MILLIS = 180L

@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    updateViewModel: UpdateViewModel,
    files: SettingsFileDialogs,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val nav by viewModel.nav.collectAsStateWithLifecycle()
    val updates by updateViewModel.state.collectAsStateWithLifecycle()
    var showAiSkillDialog by remember { mutableStateOf(false) }
    var showAgentAddDialog by remember { mutableStateOf(false) }
    var showAbout by remember { mutableStateOf(false) }
    var showLicenses by remember { mutableStateOf(false) }
    // The licence list loads the first time the licenses open, then stays for the next time.
    var licensesLoaded by remember { mutableStateOf(false) }
    val openLicenses = {
        licensesLoaded = true
        showLicenses = true
    }
    val dialogScope = rememberCoroutineScope()
    val snackbar = LocalSnackbarHostState.current
    LaunchedEffect(viewModel, snackbar) { viewModel.messages.collect { snackbar?.showSnackbar(it) } }
    // Pickers run through onPickerThread (off the UI thread on Windows / Linux), so they are suspending.
    // One at a time (PickerGuard): off macOS the UI stays live while a picker is open.
    val pickerScope = rememberCoroutineScope()
    val picker = rememberPickerGuard()
    val actions = SettingsActions(
        onTheme = viewModel::setTheme,
        onPalette = viewModel::setPalette,
        onPureBlack = viewModel::setPureBlack,
        onCustomPalette = viewModel::setCustomPalette,
        onNeon = viewModel::setNeon,
        onCustomNeon = viewModel::setCustomNeon,
        onStyle = viewModel::setStyle,
        onRetroPalette = viewModel::setRetroPalette,
        onDesktopBlur = viewModel::setDesktopBlur,
        onGlassOpacity = viewModel::setGlassOpacity,
        onPickSkin = viewModel::pickSkin,
        onNewSkin = viewModel::newSkin,
        // The screen's own pickers, so a picker that can't open says so in the snackbar.
        onImportSkin = { viewModel.importSkinFromDialog(files) },
        onExportSkin = { viewModel.exportSkin(it, files) },
        onDuplicateSkin = { viewModel.duplicateSkin(it) },
        onDuplicateSkinToEdit = { viewModel.duplicateSkin(it, edit = true) },
        onSaveLook = viewModel::saveLookAsSkin,
        onAskDeleteSkin = viewModel::askDeleteSkin,
        onConfirmDeleteSkin = viewModel::confirmDeleteSkin,
        onResolveSkinClash = viewModel::resolveClash,
        onDismissSkinDialog = viewModel::dismissSkinDialog,
        onUseImportedSkin = viewModel::useImportedSkin,
        onOpenImportedSkin = viewModel::openImportedSkin,
        onEditSkin = { viewModel.editSkin(SkinId(it)) },
        onRevealSkin = { revealInFolder(viewModel.skinsDir.resolve(it)) },
        onOpenSkinsFolder = { openExternally(viewModel.skinsDir.toString()) },
        onDefaultPreset = viewModel::setDefaultPreset,
        onAnimateMirrorWindows = viewModel::setAnimateMirrorWindows,
        onShowTrayIcon = viewModel::setShowTrayIcon,
        onLaunchQuitAnimation = viewModel::setLaunchQuitAnimation,
        onUseBundledAdb = viewModel::useBundledAdb,
        onUseCustomAdb = viewModel::useCustomAdb,
        onBrowseAdb = { picker.launch(pickerScope) { files.chooseAdbFile()?.let { viewModel.useCustomAdb(it.toString()) } } },
        onBrowseCaptureDir = {
            val current = Paths.get(state.settings.captureDir)
            picker.launch(pickerScope) { files.chooseFolder(current)?.let { viewModel.setCaptureDir(it.toString()) } }
        },
        onAfterScreenshot = viewModel::setAfterScreenshot,
        onShowOnboarding = viewModel::showOnboarding,
        onShowAbout = { showAbout = true },
        onShowLicenses = openLicenses,
        onCheckUpdates = updateViewModel::check,
        onUpdate = updateViewModel::update,
        onCancelUpdate = updateViewModel::cancel,
        onRestartToUpdate = updateViewModel::restart,
        onAutoDownloadUpdates = viewModel::setAutoDownloadUpdates,
        onOpenAiSkill = { showAiSkillDialog = true },
        onInstallAiSkill = { targets ->
            showAiSkillDialog = false
            viewModel.installAiSkill(targets)
        },
        onChooseAiSkillFolder = { picker.launch(pickerScope) { files.chooseFolder("Choose a skills folder")?.let(viewModel::addAiSkillFolder) } },
        onDismissAiInstall = viewModel::dismissAiInstallResult,
        onBlockQuic = viewModel::setBlockQuic,
        onRepro = viewModel::setRepro,
        onEmulatorHostAccess = viewModel::setEmulatorHostAccess,
        onUsageStats = viewModel::setUsageStats,
        onCrashReports = viewModel::setCrashReports,
        onResetInstallId = viewModel::resetInstallId,
        onAgentEnabled = viewModel::setAgentEnabled,
        onAgentLevel = viewModel::setAgentLevel,
        onAgentAllChanges = { viewModel.setAllAgentChanges(it) },
        onAgentRestoreLevels = viewModel::restoreAgentLevels,
        onAgentSessionMode = viewModel::setAgentSessionMode,
        onAgentSwitch = viewModel::setAgentSwitch,
        onAgentGroup = viewModel::setAgentGroup,
        onAgentNotifyControl = viewModel::setAgentNotifyControl,
        onAgentHideSecrets = viewModel::setAgentHideSecrets,
        onAgentAddSecretName = viewModel::addAgentSecretName,
        onAgentRemoveSecretName = viewModel::removeAgentSecretName,
        onAgentBodyLimit = viewModel::setAgentBodyLimit,
        onAgentPort = viewModel::setAgentPort,
        onAgentPortFallback = viewModel::setAgentPortFallback,
        onAgentNewKey = viewModel::newAgentKey,
        onAgentDisconnectAll = viewModel::disconnectAgents,
        onAgentOpenAddTools = { showAgentAddDialog = true },
        onAgentAddToTools = { tools ->
            showAgentAddDialog = false
            viewModel.addAgentToTools(tools)
        },
        onAgentUpdateTool = viewModel::updateAgentTool,
        onAgentRemoveFromTool = viewModel::removeAgentFromTool,
        onAgentDismissAdd = viewModel::dismissAgentAddResult,
        onToolsDownload = viewModel::downloadTraceTool,
        onToolsCancel = viewModel::cancelTraceTool,
        onToolsRemove = viewModel::removeTraceTool,
        onToolsReveal = { revealInFolder(it) },
        onSelectCategory = viewModel::selectCategory,
        onQuery = viewModel::setQuery,
    )
    // A mirror window's "Turn on" link asks for a category by name.
    val requests: com.programmersbox.scrcpyviewer.ui.navigation.MainWindowRequests? = org.koin.compose.getKoin().getOrNull()
    if (requests != null) {
        val asked by requests.settingsCategory.collectAsState()
        LaunchedEffect(asked) {
            val id = SettingsCategoryId.entries.firstOrNull { it.name == asked } ?: return@LaunchedEffect
            viewModel.selectCategory(id)
            requests.settingsCategoryTaken()
        }
    }
    // Settings › Repro's memory line counts the mirror windows open when the page draws.
    val openMirrors: com.programmersbox.scrcpyviewer.ui.mirror.OpenMirrors? = org.koin.compose.getKoin().getOrNull()
    SettingsContent(state.copy(openMirrorCount = openMirrors?.serials()?.size ?: 0), updates, nav, actions, modifier)
    SkinDialogs(state.skinDialog, actions)
    if (showAiSkillDialog) {
        AddAiSkillDialog(
            rows = state.aiSkill, home = System.getProperty("user.home"),
            onInstall = actions.onInstallAiSkill, onChooseFolder = actions.onChooseAiSkillFolder,
            onDismiss = { showAiSkillDialog = false },
        )
    }
    state.aiInstallResult?.let { AiInstallResultDialog(it, actions.onDismissAiInstall) }
    if (showAgentAddDialog) {
        AgentAddToolsDialog(
            rows = state.agent.tools, onAdd = actions.onAgentAddToTools, onDismiss = { showAgentAddDialog = false },
        )
    }
    state.agent.addResult?.let { AgentAddResultDialog(it, actions.onAgentDismissAdd) }
    AboutDialog(
        visible = showAbout,
        info = remember(state.bundledAdbVersion) { AboutInfo.current(state.bundledAdbVersion) },
        onOpenLicenses = {
            // About closes first, then the licenses open over the settling scrim.
            showAbout = false
            dialogScope.launch {
                delay(ABOUT_TO_LICENSES_DELAY_MILLIS)
                openLicenses()
            }
        },
        onDismiss = { showAbout = false },
    )
    if (licensesLoaded) {
        val entries by rememberLicenseEntries(platformToolsVersion(state.bundledAdbVersion))
        LicensesDialog(visible = showLicenses, entries = entries, onDismiss = { showLicenses = false })
    }
}

@Composable
fun SettingsContent(
    state: SettingsUiState,
    updates: UpdateUiState,
    nav: SettingsNav,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
    categories: List<SettingsCategory> = settingsCategories,
) {
    val bindings = SettingsBindings(state, updates, actions)
    // A search never lists a row the page folds away (the color rows under Custom).
    val matches = searchSettings(categories, nav.query) { it.shown(bindings) }
    val shown = nav.shown(matches.map { it.category.id })
    val match = matches.firstOrNull { it.category.id == shown }
    val reduceMotion = LocalReduceMotion.current
    // The sidebar follows the window, not this content: a drag inside one form moves it the same frame. Only the
    // switch between the list and the icons springs.
    val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val icons = settingsSidebarIcons(windowWidth)
    val toIcons by layoutFraction(icons, glide = !reduceMotion)
    val listWidth = settingsSidebarWidth(maxOf(windowWidth, SidebarListMinWindow))
    // The spring can undershoot; a width never goes below 0.
    val sidebarWidth = lerp(listWidth, SidebarIconsWidth, toIcons).coerceAtLeast(0.dp)
    // Composed at layout, as AdaptiveListDetail composes its panes: the sidebar's and the page's entrances keep the
    // frame they started on when Settings used it. Its constraints go unread on purpose. Without it the last category
    // row is still mid-entrance in SettingsScreenshotTest and StylesScreenshotTest (styles-settings-*) renders, which
    // then differ (up to 2/255 on the Help row) from the renders before the sidebar stayed. Keep it unless those
    // renders are meant to change.
    BoxWithConstraints(modifier.fillMaxSize()) {
        Row(Modifier.fillMaxSize()) {
            SettingsListPane(
                matches = matches, selected = shown, query = nav.query, searching = nav.query.isNotBlank(),
                updateAvailable = updates.available != null, onQuery = actions.onQuery, onSelect = actions.onSelectCategory,
                icons = icons,
                modifier = Modifier.width(sidebarWidth).fillMaxHeight().testTag(SettingsSidebarTag),
            )
            // Hairline so the divider reads in the light theme too.
            Box(Modifier.width(1.dp).fillMaxHeight().background(MaterialTheme.colorScheme.outlineVariant))
            // Keyed by category, so filtering rows while typing updates in place instead of re-animating.
            AnimatedContent(
                targetState = match,
                contentKey = { it?.category?.id },
                transitionSpec = {
                    val from = categories.indexOfFirst { it.id == initialState?.category?.id }
                    val to = categories.indexOfFirst { it.id == targetState?.category?.id }
                    itemSwitchTransform(switchDirection(from, to), reduceMotion)
                },
                modifier = Modifier.weight(1f).fillMaxHeight().clipToBounds(),
                label = "settingsCategory",
            ) { shownMatch ->
                SettingsDetailPane(
                    category = shownMatch?.category, entries = shownMatch?.entries.orEmpty(), query = nav.query,
                    bindings = bindings,
                )
            }
        }
    }
}

/** The sidebar's test tag. */
const val SettingsSidebarTag = "settingsSidebar"

