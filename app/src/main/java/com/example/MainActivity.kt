package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.notifications.EXTRA_BUNDLE_ID
import com.example.ui.AppTab
import com.example.ui.MainViewModel
import com.example.ui.UiToast
import com.example.ui.components.AppUpdateBanner
import com.example.ui.components.FirstTimeSetupDialog
import com.example.ui.components.FrameInspectorSheet
import com.example.ui.components.SaveThumbnailSheet
import com.example.ui.screens.BundlesScreen
import com.example.ui.screens.RulesScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SimulateScreen
import com.example.ui.theme.EufyAlertTheme
import com.example.ui.theme.AmberContainer
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.SignalAmber
import com.example.ui.theme.SlateSurface
import kotlinx.coroutines.flow.collectLatest

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        viewModel.requestListenerRebindOnAppOpen()
        handleNotificationIntent(intent)

        setContent {
            EufyAlertTheme {
                Surface(color = ObsidianCanvas, modifier = Modifier.fillMaxSize()) {
                    EufyAlertApp(viewModel = viewModel)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotificationIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshNotificationPermission()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            viewModel.collapseAllBundles()
        }
    }

    private fun handleNotificationIntent(intent: Intent?) {
        val bundleId = intent?.getStringExtra(EXTRA_BUNDLE_ID)
        if (!bundleId.isNullOrBlank()) {
            viewModel.focusBundleFromNotification(bundleId)
        }
    }
}

@Composable
fun EufyAlertApp(viewModel: MainViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val fullScreenViewerState by viewModel.fullScreenViewerState.collectAsStateWithLifecycle()
    val saveThumbnailState by viewModel.saveThumbnailState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    val restorePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.restoreDevicesFromUri(uri)
        }
    }

    BackHandler(enabled = state.currentTab != AppTab.BUNDLES) {
        viewModel.selectTab(AppTab.BUNDLES)
    }

    LaunchedEffect(Unit) {
        viewModel.restorePickerEvents.collectLatest {
            restorePickerLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        }
    }

    LaunchedEffect(Unit) {
        viewModel.toasts.collectLatest { toast ->
            when (toast) {
                is UiToast.Info -> {
                    snackbarHostState.showSnackbar(
                        message = toast.message,
                        duration = SnackbarDuration.Short
                    )
                }
                is UiToast.DismissedBundle -> {
                    val result = snackbarHostState.showSnackbar(
                        message = toast.message,
                        actionLabel = "Undo",
                        duration = SnackbarDuration.Long
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        viewModel.undoDismiss(toast.bundleId)
                    }
                }
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 840.dp

        Scaffold(
            containerColor = ObsidianCanvas,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = ObsidianCanvas,
                        tonalElevation = 0.dp
                    ) {
                        AppTab.entries.forEach { tab ->
                            val selected = state.currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(tab) },
                                icon = {
                                    Icon(
                                        imageVector = tabIcon(tab, selected),
                                        contentDescription = tab.label
                                    )
                                },
                                label = {
                                    Text(
                                        text = tab.label,
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = SignalAmber,
                                    selectedTextColor = SignalAmber,
                                    indicatorColor = AmberContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag("nav_${tab.name.lowercase()}")
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = ObsidianCanvas,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        AppTab.entries.forEach { tab ->
                            val selected = state.currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(tab) },
                                icon = {
                                    Icon(
                                        imageVector = tabIcon(tab, selected),
                                        contentDescription = tab.label
                                    )
                                },
                                label = { Text(tab.label) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = SignalAmber,
                                    selectedTextColor = SignalAmber,
                                    indicatorColor = AmberContainer,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag("nav_rail_${tab.name.lowercase()}")
                            )
                        }
                    }
                }

                Box(
                    contentAlignment = Alignment.TopCenter,
                    modifier = Modifier.fillMaxSize()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 680.dp)
                    ) {
                        val contentModifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)

                        val bannerRelease = state.updateBannerRelease
                        if (bannerRelease != null) {
                            AppUpdateBanner(
                                release = bannerRelease,
                                onUpdate = {
                                    viewModel.downloadAndInstallUpdate(
                                        release = bannerRelease,
                                        openSettingsTab = true
                                    )
                                },
                                onLater = {
                                    viewModel.dismissUpdateBanner(bannerRelease.buildNumber)
                                },
                                modifier = Modifier.padding(
                                    start = 16.dp,
                                    end = 16.dp,
                                    top = 10.dp,
                                    bottom = 2.dp
                                )
                            )
                        }

                        when (state.currentTab) {
                        AppTab.BUNDLES -> BundlesScreen(
                            bundles = state.bundles,
                            activeRulesCount = state.activeRulesCount,
                            totalAlertsFolded = state.totalAlertsFolded,
                            notificationsSaved = state.notificationsSaved,
                            hasNotificationPermission = state.hasNotificationPermission,
                            hasNotificationAccess = state.hasNotificationAccess,
                            cameraOrderPreview = state.cameraPriorities
                                .filter { it.enabled }
                                .sortedBy { it.sortOrder }
                                .joinToString(" → ") { it.title },
                            nowMillis = state.nowMillis,
                            activeSimulation = state.activeSimulation,
                            onPermissionResult = {
                                viewModel.markNotificationPermissionRequested()
                                viewModel.refreshNotificationPermission()
                            },
                            onOpenNotificationAccess = viewModel::openNotificationAccessSettings,
                            onOpenAppNotificationSettings = viewModel::openAppNotificationSettings,
                            onToggleExpand = viewModel::toggleBundleExpanded,
                            onDismissBundle = viewModel::dismissBundle,
                            onOpenApp = viewModel::openSourceApp,
                            onReapplyPriority = viewModel::reapplyPriorityOrder,
                            onInspectEvent = viewModel::inspectEvent,
                            onOpenEvent = viewModel::openCapturedEvent,
                            onOpenEndedRingingDoorbell = viewModel::openEndedRingingDoorbell,
                            onGoToRules = { viewModel.selectTab(AppTab.RULES) },
                            onClearAllBundles = viewModel::clearAllBundles,
                            onClearSimulatedBundles = viewModel::clearSimulatedBundlesOnly,
                            ringerIconKey = state.preferences.ringerIconKey,
                            expandedDayKeys = state.expandedDayKeys,
                            onToggleDayExpanded = viewModel::toggleDayExpanded,
                            scrollToBundleRequest = state.scrollToBundleRequest,
                            onConsumeScrollToBundle = viewModel::consumeScrollToBundleRequest,
                            modifier = contentModifier
                        )
                        AppTab.SIMULATE -> SimulateScreen(
                            rules = state.rules,
                            cameraPriorities = state.cameraPriorities,
                            selectedRuleId = state.selectedRuleIdForSim,
                            isSimulationRunning = state.activeSimulation?.isRunning == true,
                            onSelectRule = viewModel::selectSimulationRule,
                            onCustomBurstSubmitted = viewModel::runCustomPhotoBurst,
                            modifier = contentModifier
                        )
                        AppTab.RULES -> RulesScreen(
                            rules = state.rules,
                            cameraPriorities = state.cameraPriorities,
                            preferredSectionIndex = state.preferredRulesSectionIndex,
                            showReturnToSetupBanner = state.isSetupPausedForRules && !state.preferences.hasCompletedInitialSetup,
                            onReturnToSetup = viewModel::resumeSetupPopup,
                            onToggleRule = viewModel::toggleRuleEnabled,
                            onSaveRule = viewModel::saveRule,
                            onDeleteRule = viewModel::deleteRule,
                            onAddCameraTitle = viewModel::addCameraTitle,
                            onRenameCameraTitle = viewModel::renameCameraTitle,
                            onToggleCameraTitle = viewModel::toggleCameraTitleEnabled,
                            onMoveCameraTitle = viewModel::moveCameraTitle,
                            onDeleteCameraTitle = viewModel::deleteCameraTitle,
                            onDeleteAllCameraTitles = viewModel::deleteAllCameraTitles,
                            modifier = contentModifier
                        )
                        AppTab.SETTINGS -> SettingsScreen(
                            hasNotificationPermission = state.hasNotificationPermission,
                            hasNotificationAccess = state.hasNotificationAccess,
                            preferences = state.preferences,
                            dismissedCount = state.dismissedCount,
                            onPermissionResult = {
                                viewModel.markNotificationPermissionRequested()
                                viewModel.refreshNotificationPermission()
                            },
                            onOpenNotificationAccess = viewModel::openNotificationAccessSettings,
                            onToggleAutoNotify = viewModel::setAutoNotifyEnabled,
                            onToggleAutoDismissOriginals = viewModel::setAutoDismissOriginals,
                            onSelectSettleDelay = viewModel::setThumbnailSettleSeconds,
                            onSelectDefaultWindow = viewModel::setDefaultWindowSeconds,
                            onChangeContinueWindow = viewModel::setContinueBundleWindowSeconds,
                            onChangeMaxShadeRows = viewModel::setMaxShadeExtraRows,
                            onToggleOverflowLink = viewModel::setShowNotifOverflowLink,
                            onToggleCompactGrid = viewModel::setCompactGridLargeBundles,
                            onTogglePreferFaces = viewModel::setPreferFacesForCover,
                            onSendShadePreview = viewModel::sendShadePreviewNotification,
                            onBackupDevices = viewModel::backupDevicesToDocuments,
                            onRestoreDevices = viewModel::restoreDevicesFromDocuments,
                            onOpenSaveThumbnails = viewModel::openSaveThumbnailsSheet,
                            onSelectAutoDeleteDays = viewModel::setAutoDeleteDays,
                            onClearDismissed = viewModel::clearDismissedHistory,
                            onAddTriggerWord = viewModel::addBundleTriggerWord,
                            onRemoveTriggerWord = viewModel::removeBundleTriggerWord,
                            onResetTriggerWords = viewModel::resetBundleTriggerWords,
                            onToggleDiagnosticLogging = viewModel::setDiagnosticLoggingEnabled,
                            onClearDiagnosticLog = viewModel::clearDiagnosticLog,
                            onDiagnosticLogCopied = viewModel::notifyDiagnosticLogCopied,
                            onSelectRingerIcon = viewModel::setRingerIconKey,
                            isIgnoringBatteryOptimizations = state.isIgnoringBatteryOptimizations,
                            onRequestBatteryOptimization = viewModel::requestBatteryOptimizationFromSettings,
                            updateStatus = state.updateStatus,
                            onCheckForUpdates = viewModel::checkForUpdatesManually,
                            onDownloadUpdate = { release ->
                                viewModel.downloadAndInstallUpdate(release, openSettingsTab = false)
                            },
                            onOpenInstallPermissionSettings = viewModel::openInstallPermissionSettings,
                            onInstallDownloadedUpdate = viewModel::installDownloadedUpdate,
                            scrollToUpdatesToken = state.scrollToUpdatesToken,
                            expandedSections = state.expandedSettingsSections,
                            onToggleSection = viewModel::toggleSettingsSection,
                            modifier = contentModifier
                        )
                        }
                    }
                }
            }
        }
    }

    if (state.showFirstTimeSetup) {
        FirstTimeSetupDialog(
            hasNotificationPermission = state.hasNotificationPermission,
            hasNotificationAccess = state.hasNotificationAccess,
            rules = state.rules,
            cameraPriorities = state.cameraPriorities,
            activeRulesCount = state.activeRulesCount,
            cameraOrderPreview = state.cameraPriorities
                .filter { it.enabled }
                .sortedBy { it.sortOrder }
                .joinToString(" → ") { it.title },
            onPermissionResult = {
                viewModel.markNotificationPermissionRequested()
                viewModel.refreshNotificationPermission()
            },
            onOpenNotificationAccess = viewModel::openNotificationAccessSettings,
            onOpenAppNotificationSettings = viewModel::openAppNotificationSettings,
            onEditDeviceOrder = { viewModel.pauseSetupForRules(openAppRules = false) },
            onEditAppRules = { viewModel.pauseSetupForRules(openAppRules = true) },
            onToggleRule = viewModel::toggleRuleEnabled,
            onSaveRule = viewModel::saveRule,
            onDeleteRule = viewModel::deleteRule,
            onAddCameraTitle = viewModel::addCameraTitle,
            onMoveCameraTitle = viewModel::moveCameraTitle,
            onDeleteCameraTitle = viewModel::deleteCameraTitle,
            onRestoreFromFile = viewModel::requestRestoreFilePicker,
            onFinishSetup = viewModel::completeInitialSetup,
            isIgnoringBatteryOptimizations = state.isIgnoringBatteryOptimizations,
            hasPromptedBatteryOptimization = state.preferences.hasPromptedBatteryOptimization,
            onRequestBatteryOptimization = viewModel::requestBatteryOptimizationFromSetup,
            onDismissBatteryOptimizationPrompt = viewModel::dismissBatteryOptimizationPrompt
        )
    }

    val inspectedEvent = state.inspectedEvent
    val inspectedBundle = state.bundles.firstOrNull { it.bundle.id == state.inspectedBundleId }
    if (inspectedEvent != null && inspectedBundle != null) {
        val isBest = inspectedBundle.bestEvent?.id == inspectedEvent.id
        FrameInspectorSheet(
            event = inspectedEvent,
            isBestCover = isBest,
            isManualCover = inspectedBundle.bundle.isManualCover && isBest,
            hasCopiedAction = com.example.notifications.EventActionVault.hasAction(
                inspectedEvent.id,
                inspectedEvent.sourceKey
            ),
            onOpenEvent = {
                viewModel.closeInspector()
                viewModel.openCapturedEvent(
                    inspectedEvent,
                    inspectedBundle.bundle.packageName,
                    inspectedBundle.bundle.appName
                )
            },
            onSetAsCover = {
                viewModel.pinEventAsCover(inspectedBundle.bundle.id, inspectedEvent.id)
            },
            onDismiss = viewModel::closeInspector,
            onOpenFullScreen = viewModel::openFullScreenViewer,
            onUpdatePinchFullScreen = viewModel::updateFullScreenViewerTransform
        )
        val galleryItems = remember(inspectedBundle, state.nowMillis) {
            com.example.ui.components.FullScreenImageMath.resolveBundleGalleryItems(
                bundle = inspectedBundle,
                nowMillis = state.nowMillis
            )
        }
        if (fullScreenViewerState.isOpen && galleryItems.isNotEmpty()) {
            com.example.ui.components.FullScreenImageViewerDialog(
                items = galleryItems,
                currentEventId = inspectedEvent.id,
                viewerState = fullScreenViewerState,
                onPageSelected = { eventId ->
                    inspectedBundle.events.firstOrNull { it.id == eventId }
                        ?.let(viewModel::selectFullScreenEvent)
                },
                onTransformChanged = viewModel::updateFullScreenViewerTransform,
                onDismiss = viewModel::closeFullScreenViewer
            )
        }
    }

    if (saveThumbnailState.isVisible) {
        SaveThumbnailSheet(
            thumbnails = saveThumbnailState.items,
            isLoading = saveThumbnailState.isLoading,
            isSaving = saveThumbnailState.isSaving,
            selectedEventIds = saveThumbnailState.selectedEventIds,
            savedEventIds = saveThumbnailState.savedEventIds,
            onToggleSelect = viewModel::toggleThumbnailSelection,
            onSaveSelected = viewModel::saveSelectedThumbnailsToDocuments,
            onDismiss = viewModel::closeSaveThumbnailsSheet
        )
    }
}

private fun tabIcon(tab: AppTab, selected: Boolean) = when (tab) {
    AppTab.BUNDLES -> if (selected) Icons.Rounded.Layers else Icons.Outlined.Layers
    AppTab.SIMULATE -> if (selected) Icons.Rounded.PlayCircle else Icons.Outlined.PlayCircle
    AppTab.RULES -> if (selected) Icons.Rounded.Tune else Icons.Outlined.Tune
    AppTab.SETTINGS -> if (selected) Icons.Rounded.Settings else Icons.Outlined.Settings
}
