package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AlertBundlerRepository
import com.example.data.AlertFoldDatabase
import com.example.data.AppRuleEntity
import com.example.data.BackupResult
import com.example.data.BundleStatus
import com.example.data.BundleWithEvents
import com.example.data.CachedThumbnailItem
import com.example.data.CameraEventEntity
import com.example.data.CameraPriorityEntity
import com.example.data.CameraPriorityMatcher
import com.example.data.DeviceBackupManager
import com.example.data.DiagnosticLogger
import com.example.data.FaceDetectorProvider
import com.example.data.FaceScanResult
import com.example.data.FaceScanStatus
import com.example.data.ImageUtils
import com.example.data.PrioritySelectionResult
import com.example.data.RestoreResult
import com.example.data.ThumbnailExportManager
import com.example.data.ThumbnailExportResult
import com.example.data.ThumbnailPriority
import com.example.data.UserPreferences
import com.example.data.UserPreferencesRepository
import com.example.BuildConfig
import com.example.R
import com.example.notifications.BatteryOptimizationHelper
import com.example.notifications.LocalNotificationPublisher
import com.example.notifications.NotificationAccessHelper
import com.example.ui.screens.BundleDayGrouping
import com.example.ui.screens.BundleScrollRequest
import com.example.ui.screens.SettingsSection
import com.example.ui.screens.initialExpandedSettingsSections
import com.example.updates.AppReleaseInfo
import com.example.updates.AppUpdateManager
import com.example.updates.AppUpdateStatus
import com.example.updates.UpdateCheckResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AppTab(val label: String) {
    BUNDLES("Bundles"),
    SIMULATE("Simulate"),
    RULES("Rules"),
    SETTINGS("Settings")
}

sealed interface UiToast {
    data class Info(val message: String) : UiToast
    data class DismissedBundle(val bundleId: String, val message: String) : UiToast
}

data class ActiveSimulationState(
    val scenarioTitle: String,
    val bundleId: String,
    val framesSent: Int,
    val totalFrames: Int,
    val isRunning: Boolean
)

data class SaveThumbnailUiState(
    val isVisible: Boolean = false,
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val items: List<CachedThumbnailItem> = emptyList(),
    val selectedEventIds: Set<String> = emptySet(),
    val savedEventIds: Set<String> = emptySet()
)

data class SimulatePhotoItem(
    val id: String,
    val uriString: String,
    val imageRef: String,
    val scanResult: FaceScanResult? = null,
    val isScanning: Boolean = false
)

data class SimulateLabState(
    val selectedCameraTitle: String = "Doorbell",
    val items: List<SimulatePhotoItem> = emptyList(),
    val comparePreferFaces: Boolean = true,
    val hasInitializedCompare: Boolean = false,
    val isCopying: Boolean = false,
    val isSavingBundle: Boolean = false
)

fun evaluateSimulateLab(
    lab: SimulateLabState,
    orderedPriorities: List<CameraPriorityEntity>,
    mode: ThumbnailPriority = ThumbnailPriority.PRIORITY_ORDER,
    baseTimeMillis: Long = 1_700_000_000_000L
): PrioritySelectionResult? {
    if (lab.items.isEmpty()) return null
    val events = lab.items.mapIndexed { index, item ->
        val scan = item.scanResult
        CameraEventEntity(
            id = item.id,
            bundleId = "sim_preview",
            cameraZone = lab.selectedCameraTitle.ifBlank { "Doorbell" },
            caption = "Photo #${index + 1}",
            imageRef = item.imageRef,
            capturedAtMillis = baseTimeMillis + index * 1_000L,
            faceScanStatus = scan?.status?.name ?: FaceScanStatus.UNSCANNED.name,
            faceFound = scan?.faceFound ?: false,
            faceScore = scan?.bestScore ?: 0f,
            faceCount = scan?.faceCount ?: 0
        )
    }
    return CameraPriorityMatcher.selectCover(
        events = events,
        orderedPriorities = orderedPriorities,
        mode = mode,
        preferFacesForCover = lab.comparePreferFaces
    )
}

data class MainUiState(
    val currentTab: AppTab = AppTab.BUNDLES,
    val bundles: List<BundleWithEvents> = emptyList(),
    val dismissedCount: Int = 0,
    val rules: List<AppRuleEntity> = emptyList(),
    val cameraPriorities: List<CameraPriorityEntity> = emptyList(),
    val preferences: UserPreferences = UserPreferences(),
    val hasNotificationPermission: Boolean = false,
    val hasNotificationAccess: Boolean = false,
    val isIgnoringBatteryOptimizations: Boolean = false,
    val nowMillis: Long = System.currentTimeMillis(),
    val activeSimulation: ActiveSimulationState? = null,
    val selectedRuleIdForSim: String = "rule_eufy",
    val inspectedBundleId: String? = null,
    val inspectedEvent: CameraEventEntity? = null,
    val isPreferencesLoaded: Boolean = false,
    val isSetupPausedForRules: Boolean = false,
    val preferredRulesSectionIndex: Int = 0,
    val expandedDayKeys: Set<String> = emptySet(),
    val updateStatus: AppUpdateStatus = AppUpdateStatus.Idle,
    val bannerDismissedForBuild: Int? = null,
    val scrollToUpdatesToken: Int = 0,
    val scrollToBundleRequest: BundleScrollRequest? = null,
    val expandedSettingsSections: Set<SettingsSection> = emptySet()
) {
    val activeRulesCount: Int get() = rules.count { it.enabled }
    val totalAlertsFolded: Int get() = bundles.sumOf { it.events.size }
    val notificationsSaved: Int get() = bundles.sumOf { (it.events.size - 1).coerceAtLeast(0) }
    val showFirstTimeSetup: Boolean
        get() = isPreferencesLoaded && !preferences.hasCompletedInitialSetup && !isSetupPausedForRules
    val updateBannerRelease: AppReleaseInfo?
        get() = (updateStatus as? AppUpdateStatus.UpdateAvailable)
            ?.release
            ?.takeIf { bannerDismissedForBuild != it.buildNumber }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AlertFoldDatabase.getInstance(application)
    private val repository = AlertBundlerRepository(database)
    private val prefsRepository = UserPreferencesRepository(application)
    private val notificationPublisher = LocalNotificationPublisher(application)
    private val updateManager = AppUpdateManager()

    private val _currentTab = MutableStateFlow(AppTab.BUNDLES)
    private val _nowMillis = MutableStateFlow(System.currentTimeMillis())
    private val _hasNotifPerm = MutableStateFlow(notificationPublisher.hasNotificationPermission())
    private val _hasNotifAccess = MutableStateFlow(NotificationAccessHelper.isNotificationAccessEnabled(application))
    private val _isIgnoringBatteryOpt = MutableStateFlow(
        BatteryOptimizationHelper.isIgnoringBatteryOptimizations(application)
    )
    private val _activeSimulation = MutableStateFlow<ActiveSimulationState?>(null)
    private val _selectedRuleIdForSim = MutableStateFlow("rule_eufy")
    private val _inspectedBundleId = MutableStateFlow<String?>(null)
    private val _inspectedEvent = MutableStateFlow<CameraEventEntity?>(null)
    private val _isPreferencesLoaded = MutableStateFlow(false)
    private val _isSetupPausedForRules = MutableStateFlow(false)
    private val _preferredRulesSectionIndex = MutableStateFlow(0)
    private val _expandedDayKeys = MutableStateFlow<Set<String>>(emptySet())
    private val _updateStatus = MutableStateFlow<AppUpdateStatus>(AppUpdateStatus.Idle)
    private val _bannerDismissedForBuild = MutableStateFlow<Int?>(null)
    private val _scrollToUpdatesToken = MutableStateFlow(0)
    private val _scrollToBundleRequest = MutableStateFlow<BundleScrollRequest?>(null)
    private val _expandedSettingsSections = MutableStateFlow(
        initialExpandedSettingsSections(
            hasNotificationPermission = _hasNotifPerm.value,
            hasNotificationAccess = _hasNotifAccess.value,
            isIgnoringBatteryOptimizations = _isIgnoringBatteryOpt.value
        )
    )
    private var nextBundleScrollToken = 1L

    private val _toasts = MutableSharedFlow<UiToast>(extraBufferCapacity = 8)
    val toasts: SharedFlow<UiToast> = _toasts.asSharedFlow()

    private val _restorePickerEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val restorePickerEvents: SharedFlow<Unit> = _restorePickerEvents.asSharedFlow()

    private val _saveThumbnailState = MutableStateFlow(SaveThumbnailUiState())
    val saveThumbnailState: StateFlow<SaveThumbnailUiState> = _saveThumbnailState

    private val _simulateLabState = MutableStateFlow(SimulateLabState())
    val simulateLabState: StateFlow<SimulateLabState> = _simulateLabState

    val uiState: StateFlow<MainUiState> = combine(
        combine(
            _currentTab,
            repository.activeBundles,
            repository.dismissedBundles,
            repository.rules,
            repository.cameraPriorities
        ) { tab, active, dismissed, rules, priorities ->
            Tuple5(tab, active, dismissed.size, rules, priorities)
        },
        combine(
            prefsRepository.preferences,
            _hasNotifPerm,
            combine(_hasNotifAccess, _isIgnoringBatteryOpt) { access, battery -> access to battery },
            _nowMillis,
            _activeSimulation
        ) { prefs, hasPerm, accessAndBattery, now, activeSim ->
            TuplePrefs(prefs, hasPerm, accessAndBattery.first, accessAndBattery.second, now, activeSim)
        },
        combine(
            _selectedRuleIdForSim,
            _inspectedBundleId,
            _inspectedEvent,
            _isPreferencesLoaded,
            combine(
                combine(
                    _isSetupPausedForRules,
                    _preferredRulesSectionIndex,
                    _expandedDayKeys
                ) { paused, sectionIdx, expandedDays -> Triple(paused, sectionIdx, expandedDays) },
                combine(
                    _updateStatus,
                    _bannerDismissedForBuild,
                    combine(
                        _scrollToUpdatesToken,
                        _scrollToBundleRequest,
                        _expandedSettingsSections
                    ) { uToken, bReq, expSettings -> Triple(uToken, bReq, expSettings) }
                ) { updateStatus, dismissedBuild, scrollTriple ->
                    Triple(updateStatus, dismissedBuild, scrollTriple)
                }
            ) { setupFlags, updateFlags -> setupFlags to updateFlags }
        ) { simRuleId, inspectedId, inspectedEv, prefsLoaded, combinedFlags ->
            val setupFlags = combinedFlags.first
            val updateFlags = combinedFlags.second
            TupleSetup(
                simRuleId,
                inspectedId,
                inspectedEv,
                prefsLoaded,
                setupFlags.first,
                setupFlags.second,
                setupFlags.third,
                updateFlags.first,
                updateFlags.second,
                updateFlags.third.first,
                updateFlags.third.second,
                updateFlags.third.third
            )
        }
    ) { first, second, extra ->
        MainUiState(
            currentTab = first.tab,
            bundles = first.active,
            dismissedCount = first.dismissedCount,
            rules = first.rules,
            cameraPriorities = first.priorities,
            preferences = second.prefs,
            hasNotificationPermission = second.hasNotifPerm,
            hasNotificationAccess = second.hasNotifAccess,
            isIgnoringBatteryOptimizations = second.isIgnoringBatteryOpt,
            nowMillis = second.nowMillis,
            activeSimulation = second.activeSim,
            selectedRuleIdForSim = extra.simRuleId,
            inspectedBundleId = extra.inspectedBundleId,
            inspectedEvent = extra.inspectedEvent,
            isPreferencesLoaded = extra.isPreferencesLoaded,
            isSetupPausedForRules = extra.isSetupPausedForRules,
            preferredRulesSectionIndex = extra.preferredRulesSectionIndex,
            expandedDayKeys = extra.expandedDayKeys,
            updateStatus = extra.updateStatus,
            bannerDismissedForBuild = extra.bannerDismissedForBuild,
            scrollToUpdatesToken = extra.scrollToUpdatesToken,
            scrollToBundleRequest = extra.scrollToBundleRequest,
            expandedSettingsSections = extra.expandedSettingsSections
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MainUiState(
            hasNotificationPermission = notificationPublisher.hasNotificationPermission(),
            hasNotificationAccess = NotificationAccessHelper.isNotificationAccessEnabled(application),
            isIgnoringBatteryOptimizations = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(application)
        )
    )

    init {
        viewModelScope.launch {
            repository.ensureSeeded()
            prefsRepository.ensureAutoDeleteDefaultMigrated(
                hasExistingBundles = repository.hasAnyBundles()
            )
            val initialPrefs = prefsRepository.preferences.first()
            DiagnosticLogger.setEnabled(getApplication(), initialPrefs.diagnosticLoggingEnabled)
            if (!_simulateLabState.value.hasInitializedCompare) {
                val defaultCamera = repository.getPrioritiesSnapshot()
                    .sortedBy { it.sortOrder }
                    .firstOrNull { it.enabled }?.title
                    ?: "Doorbell"
                _simulateLabState.value = _simulateLabState.value.copy(
                    selectedCameraTitle = defaultCamera,
                    comparePreferFaces = initialPrefs.preferFacesForCover,
                    hasInitializedCompare = true
                )
            }
            val retentionDays = initialPrefs.autoDeleteDays
            _isPreferencesLoaded.value = true
            pruneExpiredBundlesInternal(
                retentionDays = retentionDays,
                minUpdatedAtMillis = initialPrefs.autoDeleteProtectedBeforeMillis,
                notifyUser = false
            )
            com.example.notifications.RingingExpiryScheduler.rescheduleAll(getApplication())
            if (AppUpdateManager.shouldAutoCheckNow(
                    lastCheckMillis = initialPrefs.lastUpdateCheckMillis,
                    nowMillis = System.currentTimeMillis()
                )
            ) {
                checkForUpdates(isAutomatic = true)
            }
        }
        viewModelScope.launch {
            while (true) {
                delay(1_000L)
                _nowMillis.value = System.currentTimeMillis()
                refreshNotificationPermission()
            }
        }
    }

    fun selectTab(tab: AppTab) {
        val previous = _currentTab.value
        _currentTab.value = tab
        if (previous == AppTab.BUNDLES && tab != AppTab.BUNDLES) {
            collapseAllBundles()
        }
    }

    fun toggleSettingsSection(section: SettingsSection) {
        val current = _expandedSettingsSections.value
        _expandedSettingsSections.value = if (section in current) {
            current - section
        } else {
            current + section
        }
    }

    fun collapseAllBundles() {
        viewModelScope.launch {
            repository.collapseAllBundles()
        }
    }

    fun pauseSetupForRules(openAppRules: Boolean) {
        _preferredRulesSectionIndex.value = if (openAppRules) 1 else 0
        _isSetupPausedForRules.value = true
        val previous = _currentTab.value
        _currentTab.value = AppTab.RULES
        if (previous == AppTab.BUNDLES) {
            collapseAllBundles()
        }
    }

    fun resumeSetupPopup() {
        _isSetupPausedForRules.value = false
    }

    fun completeInitialSetup() {
        _isSetupPausedForRules.value = false
        viewModelScope.launch {
            prefsRepository.setHasCompletedInitialSetup(true)
        }
    }

    fun requestRestoreFilePicker() {
        _restorePickerEvents.tryEmit(Unit)
    }

    fun refreshNotificationPermission() {
        val app = getApplication<Application>()
        _hasNotifPerm.value = notificationPublisher.hasNotificationPermission()
        _hasNotifAccess.value = NotificationAccessHelper.isNotificationAccessEnabled(app)
        _isIgnoringBatteryOpt.value = BatteryOptimizationHelper.isIgnoringBatteryOptimizations(app)
        val status = _updateStatus.value
        if (status is AppUpdateStatus.NeedsInstallPermission && AppUpdateManager.canInstallUnknownApps(app)) {
            _updateStatus.value = AppUpdateStatus.ReadyToInstall(status.release, status.apkFile)
        }
    }

    // --- GitHub Releases in-app updates ---

    fun checkForUpdatesManually() {
        checkForUpdates(isAutomatic = false)
    }

    private fun checkForUpdates(isAutomatic: Boolean) {
        val currentStatus = _updateStatus.value
        if (currentStatus is AppUpdateStatus.Checking || currentStatus is AppUpdateStatus.Downloading) {
            return
        }
        viewModelScope.launch {
            if (!isAutomatic) {
                _updateStatus.value = AppUpdateStatus.Checking
            }
            val result = updateManager.checkAndRecordIfSuccessful(
                currentBuild = BuildConfig.VERSION_CODE,
                nowMillis = System.currentTimeMillis()
            ) { savedAtMillis ->
                prefsRepository.setLastUpdateCheckMillis(savedAtMillis)
            }
            when (result) {
                is UpdateCheckResult.UpdateAvailable -> {
                    _bannerDismissedForBuild.value = null
                    _updateStatus.value = AppUpdateStatus.UpdateAvailable(result.release)
                }
                is UpdateCheckResult.UpToDate -> {
                    if (!isAutomatic) {
                        _updateStatus.value = AppUpdateStatus.UpToDate(result.currentBuild)
                    }
                }
                UpdateCheckResult.NoReleaseYet -> {
                    if (!isAutomatic) {
                        _updateStatus.value = AppUpdateStatus.NoReleaseYet
                    }
                }
                is UpdateCheckResult.Error -> {
                    if (!isAutomatic) {
                        _updateStatus.value = AppUpdateStatus.Error(result.message)
                    }
                }
            }
        }
    }

    fun dismissUpdateBanner(buildNumber: Int) {
        _bannerDismissedForBuild.value = buildNumber
    }

    fun downloadAndInstallUpdate(release: AppReleaseInfo, openSettingsTab: Boolean = false) {
        if (_updateStatus.value is AppUpdateStatus.Downloading) return
        if (openSettingsTab) {
            val previous = _currentTab.value
            _currentTab.value = AppTab.SETTINGS
            _scrollToUpdatesToken.value = _scrollToUpdatesToken.value + 1
            if (previous == AppTab.BUNDLES) {
                collapseAllBundles()
            }
        }
        viewModelScope.launch {
            val app = getApplication<Application>()
            _updateStatus.value = AppUpdateStatus.Downloading(
                release = release,
                downloadedBytes = 0L,
                totalBytes = release.sizeBytes
            )
            var lastReportedBytes = 0L
            val result = updateManager.downloadApk(
                context = app,
                release = release
            ) { downloaded, total ->
                val done = total > 0L && downloaded >= total
                if (done || downloaded - lastReportedBytes >= 64L * 1024L) {
                    lastReportedBytes = downloaded
                    _updateStatus.value = AppUpdateStatus.Downloading(
                        release = release,
                        downloadedBytes = downloaded,
                        totalBytes = total
                    )
                }
            }
            result.fold(
                onSuccess = { apkFile ->
                    if (AppUpdateManager.canInstallUnknownApps(app)) {
                        _updateStatus.value = AppUpdateStatus.ReadyToInstall(release, apkFile)
                        val launched = AppUpdateManager.launchInstaller(app, apkFile)
                        if (!launched) {
                            _updateStatus.value = AppUpdateStatus.Error(
                                message = app.getString(R.string.settings_updates_installer_failed),
                                failedRelease = release
                            )
                        }
                    } else {
                        _updateStatus.value = AppUpdateStatus.NeedsInstallPermission(release, apkFile)
                    }
                },
                onFailure = { error ->
                    _updateStatus.value = AppUpdateStatus.Error(
                        message = error.message
                            ?: app.getString(R.string.settings_updates_download_failed),
                        failedRelease = release
                    )
                }
            )
        }
    }

    fun openInstallPermissionSettings() {
        AppUpdateManager.openUnknownAppsSettings(getApplication())
    }

    fun installDownloadedUpdate() {
        val app = getApplication<Application>()
        val (release, apkFile) = when (val status = _updateStatus.value) {
            is AppUpdateStatus.ReadyToInstall -> status.release to status.apkFile
            is AppUpdateStatus.NeedsInstallPermission -> status.release to status.apkFile
            else -> return
        }
        if (!AppUpdateManager.canInstallUnknownApps(app)) {
            _updateStatus.value = AppUpdateStatus.NeedsInstallPermission(release, apkFile)
            return
        }
        _updateStatus.value = AppUpdateStatus.ReadyToInstall(release, apkFile)
        val launched = AppUpdateManager.launchInstaller(app, apkFile)
        if (!launched) {
            _updateStatus.value = AppUpdateStatus.Error(
                message = app.getString(R.string.settings_updates_installer_failed),
                failedRelease = release
            )
        }
    }

    fun openNotificationAccessSettings() {
        NotificationAccessHelper.openNotificationAccessSettings(getApplication())
    }

    fun openAppNotificationSettings() {
        NotificationAccessHelper.openAppNotificationSettings(getApplication())
    }

    fun requestBatteryOptimizationFromSetup() {
        viewModelScope.launch {
            prefsRepository.setHasPromptedBatteryOptimization(true)
        }
        BatteryOptimizationHelper.openBatteryOptimizationPrompt(getApplication())
    }

    fun dismissBatteryOptimizationPrompt() {
        viewModelScope.launch {
            prefsRepository.setHasPromptedBatteryOptimization(true)
        }
    }

    fun requestBatteryOptimizationFromSettings() {
        val app = getApplication<Application>()
        if (BatteryOptimizationHelper.isIgnoringBatteryOptimizations(app)) {
            BatteryOptimizationHelper.openBatteryOptimizationSettings(app)
        } else {
            BatteryOptimizationHelper.openBatteryOptimizationPrompt(app)
        }
    }

    fun markNotificationPermissionRequested() {
        viewModelScope.launch {
            prefsRepository.setHasRequestedNotificationPermission(true)
        }
    }

    fun selectSimulationRule(ruleId: String) {
        _selectedRuleIdForSim.value = ruleId
    }

    fun toggleBundleExpanded(bundleId: String, currentlyExpanded: Boolean) {
        viewModelScope.launch {
            repository.setExpanded(bundleId, !currentlyExpanded)
        }
    }

    fun toggleDayExpanded(dayKey: String) {
        val current = _expandedDayKeys.value
        _expandedDayKeys.value = if (dayKey in current) current - dayKey else current + dayKey
    }

    fun requestListenerRebindOnAppOpen() {
        val app = getApplication<Application>()
        val rebound = NotificationAccessHelper.requestListenerRebind(app)
        if (rebound) {
            DiagnosticLogger.log(app, "REBIND", "source=app_open requested=true")
        }
    }

    fun focusBundleFromNotification(bundleId: String) {
        _currentTab.value = AppTab.BUNDLES
        viewModelScope.launch {
            val target = repository.getBundleWithEvents(bundleId) ?: return@launch
            if (target.bundle.status == BundleStatus.DISMISSED) return@launch
            val dayKey = BundleDayGrouping.formatDayKey(BundleDayGrouping.latestAlertMillis(target))
            _expandedDayKeys.value = _expandedDayKeys.value + dayKey
            repository.setExpanded(bundleId, true)
            _scrollToBundleRequest.value = BundleScrollRequest(
                bundleId = bundleId,
                dayKey = dayKey,
                token = nextBundleScrollToken++
            )
        }
    }

    fun consumeScrollToBundleRequest(token: Long) {
        if (_scrollToBundleRequest.value?.token == token) {
            _scrollToBundleRequest.value = null
        }
    }

    fun dismissBundle(bundleId: String, title: String) {
        viewModelScope.launch {
            val target = repository.getBundleWithEvents(bundleId)
            repository.dismissBundle(bundleId)
            com.example.notifications.RingingExpiryScheduler.cancel(getApplication(), bundleId)
            if (target != null) {
                notificationPublisher.cancelBundleNotification(target.bundle.notificationId)
            }
            _toasts.tryEmit(UiToast.DismissedBundle(bundleId, "Dismissed \"$title\""))
        }
    }

    fun undoDismiss(bundleId: String) {
        viewModelScope.launch {
            repository.restoreBundle(bundleId)
        }
    }

    fun openSourceApp(packageName: String, appName: String) {
        val opened = notificationPublisher.tryOpenSourceApp(packageName)
        if (!opened) {
            _toasts.tryEmit(
                UiToast.Info("$appName isn't installed on this device — showing event inside EufyAlert.")
            )
        }
    }

    fun inspectEvent(bundleId: String, event: CameraEventEntity) {
        _inspectedBundleId.value = bundleId
        _inspectedEvent.value = event
    }

    fun openCapturedEvent(
        event: CameraEventEntity,
        fallbackPackageName: String,
        appName: String
    ) {
        val result = com.example.notifications.EventActionVault.launchEventAction(
            context = getApplication(),
            eventId = event.id,
            sourceKey = event.sourceKey,
            fallbackPackageName = fallbackPackageName
        )
        when (result) {
            com.example.notifications.EventLaunchResult.OPENED_EVENT -> Unit
            com.example.notifications.EventLaunchResult.FALLBACK_APP_LAUNCHED -> {
                _toasts.tryEmit(
                    UiToast.Info("Saved event link expired — opened $appName instead.")
                )
            }
            com.example.notifications.EventLaunchResult.UNAVAILABLE -> {
                _toasts.tryEmit(
                    UiToast.Info("Couldn't open $appName — showing event inside EufyAlert.")
                )
            }
        }
    }

    fun openEndedRingingDoorbell(item: BundleWithEvents) {
        val primaryRinging = item.resolveCoverDisplay(System.currentTimeMillis()).ringingEvent
            ?: com.example.data.CameraPriorityMatcher.findPrimaryRingingEvent(item.sortedEvents)
        val closestSameDoorbell = primaryRinging?.let {
            com.example.data.CameraPriorityMatcher.findClosestSameDoorbellNonRingingEvent(
                events = item.sortedEvents,
                ringingEvent = it
            )
        }
        com.example.notifications.EventActionVault.launchEndedRingingDoorbellAction(
            context = getApplication(),
            closestSameDoorbellEventId = closestSameDoorbell?.id,
            ringingEventId = primaryRinging?.id,
            fallbackPackageName = item.bundle.packageName
        )
    }

    fun closeInspector() {
        _inspectedBundleId.value = null
        _inspectedEvent.value = null
    }

    fun pinEventAsCover(bundleId: String, eventId: String) {
        viewModelScope.launch {
            repository.setManualCover(bundleId, eventId)
            _inspectedBundleId.value = null
            _inspectedEvent.value = null
            _toasts.tryEmit(UiToast.Info("Pinned selected notification as cover."))
            val updated = repository.getBundleWithEvents(bundleId) ?: return@launch
            val rule = repository.getRule(updated.bundle.ruleId)
            val prefs = uiState.value.preferences
            if (!updated.bundle.isSwiped && rule?.autoNotify == true && prefs.autoNotifyEnabled) {
                val posted = notificationPublisher.publishBundleNotification(
                    item = updated,
                    silentUpdate = true,
                    maxOtherRows = prefs.maxShadeExtraRows,
                    showOverflowLink = prefs.showNotifOverflowLink,
                    compactGridLargeBundles = prefs.compactGridLargeBundles,
                    ringerIconKey = prefs.ringerIconKey
                )
                if (posted) {
                    repository.markBundlePosted(bundleId)
                }
            }
        }
    }

    fun reapplyPriorityOrder(bundleId: String) {
        viewModelScope.launch {
            val prefs = uiState.value.preferences
            val updated = repository.applyPriorityToBundle(
                bundleId = bundleId,
                forceClearManual = true,
                preferFacesForCover = prefs.preferFacesForCover
            )
            if (updated != null) {
                val winner = updated.bestEvent?.cameraZone ?: "latest"
                val rule = repository.getRule(updated.bundle.ruleId)
                if (updated.bundle.isSwiped) {
                    _toasts.tryEmit(UiToast.Info("Applied order ($winner) — kept notification hidden."))
                } else if (rule?.autoNotify == true && prefs.autoNotifyEnabled) {
                    val posted = notificationPublisher.publishBundleNotification(
                        item = updated,
                        silentUpdate = true,
                        maxOtherRows = prefs.maxShadeExtraRows,
                        showOverflowLink = prefs.showNotifOverflowLink,
                        compactGridLargeBundles = prefs.compactGridLargeBundles,
                        ringerIconKey = prefs.ringerIconKey
                    )
                    if (posted) {
                        repository.markBundlePosted(bundleId)
                        if (prefs.autoDismissOriginals) {
                            com.example.notifications.AlertFoldNotificationListener.dismissOriginalsIfConnected(
                                com.example.notifications.buildDismissTargets(updated.events)
                            )
                        }
                        _toasts.tryEmit(UiToast.Info("Bundled & posted — $winner selected."))
                    } else {
                        val reason = notificationPublisher.getBlockReason() ?: "check notification settings"
                        _toasts.tryEmit(UiToast.Info("Applied order ($winner), but alert blocked: $reason."))
                    }
                } else {
                    _toasts.tryEmit(UiToast.Info("Applied device order — $winner selected."))
                }
            }
        }
    }

    // --- Device Title Priority CRUD ---

    fun addCameraTitle(title: String) {
        viewModelScope.launch {
            val added = repository.addCameraTitle(title)
            if (added) {
                _toasts.tryEmit(UiToast.Info("Added \"${title.trim()}\" to device order."))
            } else {
                _toasts.tryEmit(UiToast.Info("Enter a unique device title."))
            }
        }
    }

    fun toggleCameraTitleEnabled(item: CameraPriorityEntity) {
        viewModelScope.launch {
            repository.toggleCameraTitleEnabled(item)
        }
    }

    fun moveCameraTitle(id: String, moveUp: Boolean) {
        viewModelScope.launch {
            repository.moveCameraTitle(id, moveUp)
        }
    }

    fun deleteCameraTitle(item: CameraPriorityEntity) {
        viewModelScope.launch {
            repository.deleteCameraTitle(item.id)
            _toasts.tryEmit(UiToast.Info("Removed \"${item.title}\" and re-ranked active bundles."))
        }
    }

    fun resetDefaultCameraTitles() {
        viewModelScope.launch {
            repository.resetDefaultCameraTitles()
            _toasts.tryEmit(UiToast.Info("Restored default 7-device priority order."))
        }
    }

    fun backupDevicesToDocuments() {
        viewModelScope.launch {
            val prefs = prefsRepository.preferences.first()
            val snapshot = repository.createBackupSnapshot(prefs)
            val result = withContext(Dispatchers.IO) {
                DeviceBackupManager.backupAll(getApplication(), snapshot)
            }
            when (result) {
                is BackupResult.Success -> {
                    val summary = "Backed up ${result.deviceCount} devices, ${result.ruleCount} rules, " +
                        "and settings to ${result.location}."
                    _toasts.tryEmit(UiToast.Info(summary))
                }
                is BackupResult.Error -> {
                    _toasts.tryEmit(UiToast.Info("Backup failed: ${result.message}"))
                }
            }
        }
    }

    fun restoreDevicesFromDocuments() {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                DeviceBackupManager.restoreFromDocumentsFolder(getApplication())
            }
            handleRestoreResult(result)
        }
    }

    fun restoreDevicesFromUri(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                DeviceBackupManager.restoreFromUri(getApplication(), uri)
            }
            handleRestoreResult(result)
        }
    }

    private suspend fun handleRestoreResult(result: RestoreResult) {
        when (result) {
            is RestoreResult.Success -> {
                val payload = result.payload
                repository.restoreFullBackup(payload)
                val wasInitialSetupIncomplete = !prefsRepository.preferences.first().hasCompletedInitialSetup
                payload.preferences?.let { prefsRepository.restorePreferences(it) }
                if (wasInitialSetupIncomplete) {
                    prefsRepository.setHasCompletedInitialSetup(true)
                    _isSetupPausedForRules.value = false
                }
                val summary = if (payload.isFullBackup) {
                    val ruleCount = payload.rules?.size ?: 0
                    "Restored ${payload.devices.size} devices, $ruleCount rules, " +
                        "and settings from ${result.location}."
                } else {
                    "Restored ${payload.devices.size} devices from ${result.location}."
                }
                _toasts.tryEmit(UiToast.Info(summary))
            }
            RestoreResult.NeedsPicker -> {
                _toasts.tryEmit(
                    UiToast.Info("Select your backup file in Documents/EufyAlert.")
                )
                _restorePickerEvents.tryEmit(Unit)
            }
            is RestoreResult.Error -> {
                _toasts.tryEmit(UiToast.Info("Restore failed: ${result.message}"))
            }
        }
    }

    // --- Custom Burst ---

    fun runCustomPhotoBurst(items: List<Pair<Uri, String>>) {
        if (items.size < 2) {
            _toasts.tryEmit(UiToast.Info("Pick at least 2 photos so EufyAlert can pick by device title."))
            return
        }
        viewModelScope.launch {
            val rule = repository.getRule(_selectedRuleIdForSim.value)
                ?: repository.getRule("rule_eufy")
                ?: return@launch

            val copyResult = withContext(Dispatchers.IO) {
                val copiedFrames = mutableListOf<Triple<String, String, String>>()
                var failedCount = 0
                items.forEachIndexed { idx, (uri, cameraTitle) ->
                    val fileUri = ImageUtils.copyUriToPrivateThumbnail(getApplication(), uri)
                    if (fileUri != null) {
                        copiedFrames.add(
                            Triple(
                                cameraTitle.ifBlank { "Extra Camera" },
                                "Snapshot #${idx + 1}",
                                fileUri
                            )
                        )
                    } else {
                        failedCount++
                    }
                }
                copiedFrames to failedCount
            }

            val frames = copyResult.first
            val failedCount = copyResult.second

            if (frames.size < 2) {
                withContext(Dispatchers.IO) {
                    frames.forEach { ImageUtils.deletePrivateThumbnail(it.third) }
                }
                val message = if (failedCount > 0) {
                    "Could not copy $failedCount photo${if (failedCount == 1) "" else "s"} — no bundle created."
                } else {
                    "Pick at least 2 readable photos to fold a burst."
                }
                _toasts.tryEmit(UiToast.Info(message))
                return@launch
            }

            _currentTab.value = AppTab.BUNDLES
            val prefs = uiState.value.preferences
            val bundle = repository.createBundleFromImages(
                rule = rule,
                title = "Simulated Burst",
                frames = frames,
                continueWindowSeconds = prefs.continueBundleWindowSeconds,
                preferFacesForCover = prefs.preferFacesForCover
            )
            val winner = bundle.bestEvent?.cameraZone ?: "latest"
            val wasStacked = bundle.events.size > frames.size
            val baseMessage = if (wasStacked) {
                "Added ${frames.size} to simulated bundle (${bundle.events.size} total) · Cover set to $winner."
            } else {
                "Saved simulated bundle (${frames.size} photos) · Cover set to $winner."
            }
            val finalMessage = if (failedCount > 0) {
                "$baseMessage ($failedCount photo${if (failedCount == 1) "" else "s"} failed to copy.)"
            } else {
                baseMessage
            }
            _toasts.tryEmit(UiToast.Info(finalMessage))
            // Offline simulated bursts must never post, open, or dismiss real notifications.
        }
    }

    // --- Simulate Lab (Single-camera ordered burst + face comparison) ---

    fun selectSimulateCamera(title: String) {
        val cleaned = title.trim().ifBlank { return }
        _simulateLabState.value = _simulateLabState.value.copy(selectedCameraTitle = cleaned)
    }

    fun setSimulateComparePreferFaces(enabled: Boolean) {
        // Comparison-only switch: never modifies the saved DataStore setting.
        _simulateLabState.value = _simulateLabState.value.copy(
            comparePreferFaces = enabled,
            hasInitializedCompare = true
        )
    }

    fun addSimulatePhotos(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _simulateLabState.value = _simulateLabState.value.copy(isCopying = true)
        viewModelScope.launch {
            val app = getApplication<Application>()
            val copyResult = withContext(Dispatchers.IO) {
                val added = mutableListOf<SimulatePhotoItem>()
                var failed = 0
                uris.forEach { uri ->
                    val ref = ImageUtils.copyUriToPrivateThumbnail(app, uri)
                    if (ref != null) {
                        added.add(
                            SimulatePhotoItem(
                                id = "sim_${java.util.UUID.randomUUID().toString().take(8)}",
                                uriString = uri.toString(),
                                imageRef = ref,
                                scanResult = null,
                                isScanning = true
                            )
                        )
                    } else {
                        failed++
                    }
                }
                added to failed
            }
            val addedItems = copyResult.first
            val failedCount = copyResult.second
            val current = _simulateLabState.value
            _simulateLabState.value = current.copy(
                items = current.items + addedItems,
                isCopying = false
            )
            if (failedCount > 0) {
                val msg = if (addedItems.isEmpty()) {
                    "Could not copy selected photos."
                } else {
                    "Added ${addedItems.size} photo${if (addedItems.size == 1) "" else "s"} ($failedCount failed to copy)."
                }
                _toasts.tryEmit(UiToast.Info(msg))
            }
            addedItems.forEach { item ->
                launch(Dispatchers.IO) {
                    val result = runCatching {
                        FaceDetectorProvider.engine.scanImageRef(app, item.imageRef)
                    }.getOrElse { FaceScanResult.failed() }
                    val latest = _simulateLabState.value
                    val updatedList = latest.items.map { existing ->
                        if (existing.id == item.id) {
                            existing.copy(scanResult = result, isScanning = false)
                        } else {
                            existing
                        }
                    }
                    _simulateLabState.value = latest.copy(items = updatedList)
                }
            }
        }
    }

    fun moveSimulatePhoto(id: String, moveUp: Boolean) {
        val current = _simulateLabState.value
        val list = current.items.toMutableList()
        val index = list.indexOfFirst { it.id == id }
        if (index == -1) return
        val target = if (moveUp) index - 1 else index + 1
        if (target !in list.indices) return
        val item = list[index]
        list[index] = list[target]
        list[target] = item
        _simulateLabState.value = current.copy(items = list)
    }

    fun removeSimulatePhoto(id: String) {
        val current = _simulateLabState.value
        val removed = current.items.firstOrNull { it.id == id } ?: return
        _simulateLabState.value = current.copy(items = current.items.filterNot { it.id == id })
        viewModelScope.launch(Dispatchers.IO) {
            val referenced = repository.getAllReferencedImageRefs()
            if (removed.imageRef !in referenced) {
                ImageUtils.deletePrivateThumbnail(removed.imageRef)
            }
        }
    }

    fun clearSimulateDraft() {
        val current = _simulateLabState.value
        val refs = current.items.map { it.imageRef }
        _simulateLabState.value = current.copy(items = emptyList())
        if (refs.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                val referenced = repository.getAllReferencedImageRefs()
                refs.filter { it !in referenced }.forEach { ImageUtils.deletePrivateThumbnail(it) }
            }
        }
    }

    fun saveSimulateLabAsBundle() {
        val lab = _simulateLabState.value
        if (lab.items.isEmpty() || lab.isSavingBundle) return
        _simulateLabState.value = lab.copy(isSavingBundle = true)
        viewModelScope.launch {
            try {
                val rule = repository.getRule(_selectedRuleIdForSim.value)
                    ?: repository.getRule("rule_eufy")
                    ?: return@launch
                val prefs = uiState.value.preferences
                val cameraTitle = lab.selectedCameraTitle.ifBlank { "Doorbell" }
                val frames = lab.items.mapIndexed { idx, item ->
                    Triple(cameraTitle, "Photo #${idx + 1}", item.imageRef)
                }
                val scanResults = lab.items.map {
                    it.scanResult ?: FaceScanResult(
                        status = FaceScanStatus.UNSCANNED,
                        faceFound = false,
                        faceCount = 0,
                        bestScore = 0f
                    )
                }
                val bundle = repository.createBundleFromImages(
                    rule = rule,
                    title = "Simulated · $cameraTitle",
                    frames = frames,
                    continueWindowSeconds = prefs.continueBundleWindowSeconds,
                    faceResults = scanResults,
                    preferFacesForCover = lab.comparePreferFaces
                )
                val winnerIdx = bundle.sortedEvents.indexOfFirst { it.id == bundle.bundle.bestEventId }
                    .let { if (it >= 0) "#${it + 1}" else "first photo" }
                _toasts.tryEmit(
                    UiToast.Info("Saved simulated bundle (${frames.size} photos) · Cover: $winnerIdx.")
                )
                // Offline only: never post, open, or dismiss real eufy notifications.
            } finally {
                _simulateLabState.value = _simulateLabState.value.copy(isSavingBundle = false)
            }
        }
    }

    fun clearSimulatedBundlesOnly() {
        viewModelScope.launch {
            val removedCount = repository.clearSimulatedBundles()
            val remainingRefs = repository.getAllReferencedImageRefs()
            ImageUtils.pruneUnusedThumbnails(getApplication(), remainingRefs)
            com.example.notifications.EventActionVault.pruneTo(
                activeEventIds = repository.getAllEventIds(),
                activeSourceKeys = repository.getAllSourceKeys()
            )
            val label = if (removedCount == 1) "simulated bundle" else "simulated bundles"
            _toasts.tryEmit(
                UiToast.Info(
                    if (removedCount == 0) "No simulated bundles to clear." else "Cleared $removedCount $label."
                )
            )
        }
    }

    fun saveRule(rule: AppRuleEntity) {
        viewModelScope.launch {
            repository.upsertRule(rule)
            _toasts.tryEmit(UiToast.Info("Saved rule for ${rule.appName}."))
        }
    }

    fun toggleRuleEnabled(rule: AppRuleEntity) {
        viewModelScope.launch {
            repository.upsertRule(rule.copy(enabled = !rule.enabled))
        }
    }

    fun deleteRule(ruleId: String, appName: String) {
        viewModelScope.launch {
            repository.deleteRule(ruleId)
            _toasts.tryEmit(UiToast.Info("Removed rule for $appName."))
        }
    }

    fun setDefaultWindowSeconds(seconds: Int) {
        viewModelScope.launch {
            prefsRepository.setDefaultWindowSeconds(seconds)
            val eufy = repository.getRule("rule_eufy")
            if (eufy != null) {
                repository.upsertRule(eufy.copy(windowSeconds = seconds))
            }
        }
    }

    fun setContinueBundleWindowSeconds(seconds: Int) {
        viewModelScope.launch {
            val snapped = ((seconds.coerceIn(60, 600) + 15) / 30) * 30
            prefsRepository.setContinueBundleWindowSeconds(snapped.coerceIn(60, 600))
        }
    }

    fun setMaxShadeExtraRows(rows: Int) {
        viewModelScope.launch {
            prefsRepository.setMaxShadeExtraRows(rows.coerceIn(2, 12))
        }
    }

    fun setShowNotifOverflowLink(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepository.setShowNotifOverflowLink(enabled)
        }
    }

    fun setCompactGridLargeBundles(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepository.setCompactGridLargeBundles(enabled)
        }
    }

    fun setPreferFacesForCover(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepository.setPreferFacesForCover(enabled)
            repository.rerankAllActiveBundles(
                ignoreManualCover = false,
                preferFacesForCover = enabled
            )
            val prefs = prefsRepository.preferences.first()
            val active = repository.activeBundles.first()
            active.forEach { item ->
                if (!item.bundle.isSwiped && !item.bundle.isManualCover && !item.isSimulated) {
                    notificationPublisher.updateBundleCoverSilentlyIfActive(
                        item = item,
                        ringerIconKey = prefs.ringerIconKey,
                        maxOtherRows = prefs.maxShadeExtraRows,
                        showOverflowLink = prefs.showNotifOverflowLink,
                        compactGridLargeBundles = prefs.compactGridLargeBundles
                    )
                }
            }
        }
    }

    fun setAutoNotifyEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepository.setAutoNotifyEnabled(enabled)
        }
    }

    fun setThumbnailSettleSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(
            com.example.data.UserPreferences.MIN_THUMBNAIL_SETTLE_SECONDS,
            com.example.data.UserPreferences.MAX_THUMBNAIL_SETTLE_SECONDS
        )
        viewModelScope.launch {
            prefsRepository.setThumbnailSettleSeconds(clamped)
            _toasts.tryEmit(UiToast.Info("Thumbnail settle wait set to up to ${clamped}s."))
        }
    }

    fun setAutoDismissOriginals(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepository.setAutoDismissOriginals(enabled)
        }
    }

    fun addBundleTriggerWord(rawWord: String) {
        val cleaned = rawWord.trim().replace(Regex("\\s+"), " ")
        if (cleaned.isEmpty()) {
            _toasts.tryEmit(UiToast.Info("Enter a word or phrase to add."))
            return
        }
        viewModelScope.launch {
            val current = prefsRepository.preferences.first().bundleTriggerWords
            val alreadyExists = current.any { it.equals(cleaned, ignoreCase = true) }
            if (alreadyExists) {
                _toasts.tryEmit(UiToast.Info("\"$cleaned\" is already in the list."))
                return@launch
            }
            prefsRepository.setBundleTriggerWords(current + cleaned)
            _toasts.tryEmit(UiToast.Info("Added \"$cleaned\" to bundle trigger words."))
        }
    }

    fun removeBundleTriggerWord(word: String) {
        viewModelScope.launch {
            val current = prefsRepository.preferences.first().bundleTriggerWords
            val updated = current.filterNot { it.equals(word, ignoreCase = true) }
            prefsRepository.setBundleTriggerWords(updated)
            _toasts.tryEmit(UiToast.Info("Removed \"$word\" from bundle trigger words."))
        }
    }

    fun resetBundleTriggerWords() {
        viewModelScope.launch {
            prefsRepository.setBundleTriggerWords(
                com.example.notifications.EufyNotificationFilter.DEFAULT_TRIGGER_WORDS
            )
            _toasts.tryEmit(UiToast.Info("Restored default bundle trigger words."))
        }
    }

    fun sendShadePreviewNotification() {
        viewModelScope.launch {
            refreshNotificationPermission()
            val sample = uiState.value.bundles.firstOrNull { it.bundle.status == BundleStatus.READY }
                ?: uiState.value.bundles.firstOrNull()
            if (sample == null) {
                _toasts.tryEmit(UiToast.Info("Wait for a notification or fold a custom burst first."))
                return@launch
            }
            val prefs = uiState.value.preferences
            val posted = notificationPublisher.publishBundleNotification(
                item = sample,
                silentUpdate = true,
                maxOtherRows = prefs.maxShadeExtraRows,
                showOverflowLink = prefs.showNotifOverflowLink,
                compactGridLargeBundles = prefs.compactGridLargeBundles,
                ringerIconKey = prefs.ringerIconKey
            )
            if (posted) {
                repository.markBundlePosted(sample.bundle.id)
                _toasts.tryEmit(UiToast.Info("Summary notification sent — pull down your shade!"))
            } else {
                val reason = notificationPublisher.getBlockReason() ?: "Allow notification permission first."
                _toasts.tryEmit(UiToast.Info("Preview blocked: $reason."))
            }
        }
    }

    fun setAutoDeleteDays(days: Int) {
        viewModelScope.launch {
            prefsRepository.setAutoDeleteDays(days)
            pruneExpiredBundlesInternal(days, minUpdatedAtMillis = 0L, notifyUser = true)
        }
    }

    fun clearAllBundles() {
        viewModelScope.launch {
            val removedIds = repository.clearActiveBundles()
            removedIds.forEach { notificationPublisher.cancelBundleNotification(it) }
            val remainingRefs = repository.getAllReferencedImageRefs()
            ImageUtils.pruneUnusedThumbnails(getApplication(), remainingRefs)
            com.example.notifications.EventActionVault.pruneTo(
                activeEventIds = repository.getAllEventIds(),
                activeSourceKeys = repository.getAllSourceKeys()
            )
            val label = if (removedIds.size == 1) "bundle" else "bundles"
            _toasts.tryEmit(
                UiToast.Info(
                    if (removedIds.isEmpty()) "No bundles to clear." else "Cleared ${removedIds.size} $label."
                )
            )
        }
    }

    private suspend fun pruneExpiredBundlesInternal(
        retentionDays: Int,
        minUpdatedAtMillis: Long = 0L,
        notifyUser: Boolean
    ) {
        val removedIds = repository.pruneOldBundles(
            retentionDays = retentionDays,
            minUpdatedAtMillis = minUpdatedAtMillis
        )
        if (removedIds.isNotEmpty()) {
            removedIds.forEach { notificationPublisher.cancelBundleNotification(it) }
            val remainingRefs = repository.getAllReferencedImageRefs()
            ImageUtils.pruneUnusedThumbnails(getApplication(), remainingRefs)
            com.example.notifications.EventActionVault.pruneTo(
                activeEventIds = repository.getAllEventIds(),
                activeSourceKeys = repository.getAllSourceKeys()
            )
            if (notifyUser) {
                val label = if (removedIds.size == 1) "bundle" else "bundles"
                _toasts.tryEmit(UiToast.Info("Auto-deleted ${removedIds.size} old $label."))
            }
        }
    }

    fun clearDismissedHistory() {
        viewModelScope.launch {
            repository.clearDismissedHistory()
            val remainingRefs = repository.getAllReferencedImageRefs()
            ImageUtils.pruneUnusedThumbnails(getApplication(), remainingRefs)
            com.example.notifications.EventActionVault.pruneTo(
                activeEventIds = repository.getAllEventIds(),
                activeSourceKeys = repository.getAllSourceKeys()
            )
            _toasts.tryEmit(UiToast.Info("Dismissed bundle history cleared."))
        }
    }

    fun setDiagnosticLoggingEnabled(enabled: Boolean) {
        DiagnosticLogger.setEnabled(getApplication(), enabled)
        viewModelScope.launch {
            prefsRepository.setDiagnosticLoggingEnabled(enabled)
        }
    }

    fun clearDiagnosticLog() {
        DiagnosticLogger.clear(getApplication())
        _toasts.tryEmit(UiToast.Info("Diagnostic log cleared."))
    }

    fun notifyDiagnosticLogCopied(hasEntries: Boolean) {
        _toasts.tryEmit(
            UiToast.Info(
                if (hasEntries) "Copied diagnostic log." else "Diagnostic log is empty."
            )
        )
    }

    fun setRingerIconKey(key: String) {
        val option = com.example.data.RingerIconOption.fromKey(key)
        viewModelScope.launch {
            prefsRepository.setRingerIconKey(option.key)
            val prefs = prefsRepository.preferences.first()
            notificationPublisher.updateActiveRingingNotificationsForIcon(
                bundles = uiState.value.bundles,
                ringerIconKey = option.key,
                maxOtherRows = prefs.maxShadeExtraRows,
                showOverflowLink = prefs.showNotifOverflowLink,
                compactGridLargeBundles = prefs.compactGridLargeBundles
            )
        }
    }

    fun openSaveThumbnailsSheet() {
        _saveThumbnailState.value = SaveThumbnailUiState(
            isVisible = true,
            isLoading = true
        )
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val bundles = repository.getAllBundlesWithEventsSnapshot()
                ThumbnailExportManager.loadCachedThumbnails(getApplication(), bundles)
            }
            if (_saveThumbnailState.value.isVisible) {
                _saveThumbnailState.value = _saveThumbnailState.value.copy(
                    isLoading = false,
                    items = loaded
                )
            }
        }
    }

    fun closeSaveThumbnailsSheet() {
        _saveThumbnailState.value = SaveThumbnailUiState(isVisible = false)
    }

    fun toggleThumbnailSelection(eventId: String) {
        val current = _saveThumbnailState.value
        val updated = if (eventId in current.selectedEventIds) {
            current.selectedEventIds - eventId
        } else {
            current.selectedEventIds + eventId
        }
        _saveThumbnailState.value = current.copy(selectedEventIds = updated)
    }

    fun saveSelectedThumbnailsToDocuments() {
        val current = _saveThumbnailState.value
        val selectedItems = current.items.filter { it.eventId in current.selectedEventIds }
        if (current.isSaving || selectedItems.isEmpty()) return
        _saveThumbnailState.value = current.copy(isSaving = true)
        viewModelScope.launch {
            val savedIds = mutableSetOf<String>()
            var failedCount = 0
            withContext(Dispatchers.IO) {
                for (item in selectedItems) {
                    when (ThumbnailExportManager.saveThumbnail(getApplication(), item)) {
                        is ThumbnailExportResult.Success -> savedIds.add(item.eventId)
                        is ThumbnailExportResult.Error -> failedCount++
                    }
                }
            }
            val latest = _saveThumbnailState.value
            _saveThumbnailState.value = latest.copy(
                isSaving = false,
                selectedEventIds = latest.selectedEventIds - savedIds,
                savedEventIds = latest.savedEventIds + savedIds
            )
            if (savedIds.isNotEmpty()) {
                val noun = if (savedIds.size == 1) "thumbnail" else "thumbnails"
                val failNote = if (failedCount > 0) " ($failedCount failed)" else ""
                _toasts.tryEmit(
                    UiToast.Info("Saved ${savedIds.size} $noun to ${ThumbnailExportManager.DISPLAY_FOLDER}$failNote")
                )
            } else {
                _toasts.tryEmit(
                    UiToast.Info("Could not save selected thumbnails to ${ThumbnailExportManager.DISPLAY_FOLDER}.")
                )
            }
        }
    }

    private data class Tuple5<A, B, C, D, E>(
        val tab: A,
        val active: B,
        val dismissedCount: C,
        val rules: D,
        val priorities: E
    )

    private data class TuplePrefs(
        val prefs: UserPreferences,
        val hasNotifPerm: Boolean,
        val hasNotifAccess: Boolean,
        val isIgnoringBatteryOpt: Boolean,
        val nowMillis: Long,
        val activeSim: ActiveSimulationState?
    )

    private data class TupleSetup(
        val simRuleId: String,
        val inspectedBundleId: String?,
        val inspectedEvent: CameraEventEntity?,
        val isPreferencesLoaded: Boolean,
        val isSetupPausedForRules: Boolean,
        val preferredRulesSectionIndex: Int,
        val expandedDayKeys: Set<String>,
        val updateStatus: AppUpdateStatus,
        val bannerDismissedForBuild: Int?,
        val scrollToUpdatesToken: Int,
        val scrollToBundleRequest: BundleScrollRequest?,
        val expandedSettingsSections: Set<SettingsSection>
    )
}
