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
import com.example.data.DeviceBackupManager
import com.example.data.DiagnosticLogger
import com.example.data.ImageUtils
import com.example.data.RestoreResult
import com.example.data.ThumbnailExportManager
import com.example.data.ThumbnailExportResult
import com.example.data.UserPreferences
import com.example.data.UserPreferencesRepository
import com.example.notifications.LocalNotificationPublisher
import com.example.notifications.NotificationAccessHelper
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

data class MainUiState(
    val currentTab: AppTab = AppTab.BUNDLES,
    val bundles: List<BundleWithEvents> = emptyList(),
    val dismissedCount: Int = 0,
    val rules: List<AppRuleEntity> = emptyList(),
    val cameraPriorities: List<CameraPriorityEntity> = emptyList(),
    val preferences: UserPreferences = UserPreferences(),
    val hasNotificationPermission: Boolean = false,
    val hasNotificationAccess: Boolean = false,
    val nowMillis: Long = System.currentTimeMillis(),
    val activeSimulation: ActiveSimulationState? = null,
    val selectedRuleIdForSim: String = "rule_eufy",
    val inspectedBundleId: String? = null,
    val inspectedEvent: CameraEventEntity? = null,
    val isPreferencesLoaded: Boolean = false,
    val isSetupPausedForRules: Boolean = false,
    val preferredRulesSectionIndex: Int = 0
) {
    val activeRulesCount: Int get() = rules.count { it.enabled }
    val totalAlertsFolded: Int get() = bundles.sumOf { it.events.size }
    val notificationsSaved: Int get() = bundles.sumOf { (it.events.size - 1).coerceAtLeast(0) }
    val showFirstTimeSetup: Boolean
        get() = isPreferencesLoaded && !preferences.hasCompletedInitialSetup && !isSetupPausedForRules
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val database = AlertFoldDatabase.getInstance(application)
    private val repository = AlertBundlerRepository(database)
    private val prefsRepository = UserPreferencesRepository(application)
    private val notificationPublisher = LocalNotificationPublisher(application)

    private val _currentTab = MutableStateFlow(AppTab.BUNDLES)
    private val _nowMillis = MutableStateFlow(System.currentTimeMillis())
    private val _hasNotifPerm = MutableStateFlow(notificationPublisher.hasNotificationPermission())
    private val _hasNotifAccess = MutableStateFlow(NotificationAccessHelper.isNotificationAccessEnabled(application))
    private val _activeSimulation = MutableStateFlow<ActiveSimulationState?>(null)
    private val _selectedRuleIdForSim = MutableStateFlow("rule_eufy")
    private val _inspectedBundleId = MutableStateFlow<String?>(null)
    private val _inspectedEvent = MutableStateFlow<CameraEventEntity?>(null)
    private val _isPreferencesLoaded = MutableStateFlow(false)
    private val _isSetupPausedForRules = MutableStateFlow(false)
    private val _preferredRulesSectionIndex = MutableStateFlow(0)

    private val _toasts = MutableSharedFlow<UiToast>(extraBufferCapacity = 8)
    val toasts: SharedFlow<UiToast> = _toasts.asSharedFlow()

    private val _restorePickerEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val restorePickerEvents: SharedFlow<Unit> = _restorePickerEvents.asSharedFlow()

    private val _saveThumbnailState = MutableStateFlow(SaveThumbnailUiState())
    val saveThumbnailState: StateFlow<SaveThumbnailUiState> = _saveThumbnailState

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
            _hasNotifAccess,
            _nowMillis,
            _activeSimulation
        ) { prefs, hasPerm, hasAccess, now, activeSim ->
            TuplePrefs(prefs, hasPerm, hasAccess, now, activeSim)
        },
        combine(
            _selectedRuleIdForSim,
            _inspectedBundleId,
            _inspectedEvent,
            _isPreferencesLoaded,
            combine(_isSetupPausedForRules, _preferredRulesSectionIndex) { paused, sectionIdx -> paused to sectionIdx }
        ) { simRuleId, inspectedId, inspectedEv, prefsLoaded, setupFlags ->
            TupleSetup(simRuleId, inspectedId, inspectedEv, prefsLoaded, setupFlags.first, setupFlags.second)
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
            nowMillis = second.nowMillis,
            activeSimulation = second.activeSim,
            selectedRuleIdForSim = extra.simRuleId,
            inspectedBundleId = extra.inspectedBundleId,
            inspectedEvent = extra.inspectedEvent,
            isPreferencesLoaded = extra.isPreferencesLoaded,
            isSetupPausedForRules = extra.isSetupPausedForRules,
            preferredRulesSectionIndex = extra.preferredRulesSectionIndex
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MainUiState(
            hasNotificationPermission = notificationPublisher.hasNotificationPermission(),
            hasNotificationAccess = NotificationAccessHelper.isNotificationAccessEnabled(application)
        )
    )

    init {
        viewModelScope.launch {
            repository.ensureSeeded()
            val initialPrefs = prefsRepository.preferences.first()
            DiagnosticLogger.setEnabled(getApplication(), initialPrefs.diagnosticLoggingEnabled)
            val retentionDays = initialPrefs.autoDeleteDays
            _isPreferencesLoaded.value = true
            pruneExpiredBundlesInternal(retentionDays, notifyUser = false)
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
        _hasNotifPerm.value = notificationPublisher.hasNotificationPermission()
        _hasNotifAccess.value = NotificationAccessHelper.isNotificationAccessEnabled(getApplication())
    }

    fun openNotificationAccessSettings() {
        NotificationAccessHelper.openNotificationAccessSettings(getApplication())
    }

    fun openAppNotificationSettings() {
        NotificationAccessHelper.openAppNotificationSettings(getApplication())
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

    fun focusBundleFromNotification(bundleId: String) {
        _currentTab.value = AppTab.BUNDLES
        viewModelScope.launch {
            repository.setExpanded(bundleId, true)
        }
    }

    fun dismissBundle(bundleId: String, title: String) {
        viewModelScope.launch {
            val target = repository.getBundleWithEvents(bundleId)
            repository.dismissBundle(bundleId)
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
            val updated = repository.applyPriorityToBundle(bundleId, forceClearManual = true)
            if (updated != null) {
                val winner = updated.bestEvent?.cameraZone ?: "latest"
                val rule = repository.getRule(updated.bundle.ruleId)
                val prefs = uiState.value.preferences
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
                title = "Custom Camera Burst",
                frames = frames,
                continueWindowSeconds = prefs.continueBundleWindowSeconds
            )
            val winner = bundle.bestEvent?.cameraZone ?: "latest"
            val wasStacked = bundle.events.size > frames.size
            val baseMessage = if (wasStacked) {
                "Added ${frames.size} to active bundle (${bundle.events.size} total) · Cover set to $winner."
            } else {
                "Folded ${frames.size} notifications · Cover set to $winner."
            }
            val finalMessage = if (failedCount > 0) {
                "$baseMessage ($failedCount photo${if (failedCount == 1) "" else "s"} failed to copy.)"
            } else {
                baseMessage
            }
            _toasts.tryEmit(UiToast.Info(finalMessage))
            if (!bundle.bundle.isSwiped && rule.autoNotify && prefs.autoNotifyEnabled) {
                val posted = notificationPublisher.publishBundleNotification(
                    item = bundle,
                    silentUpdate = wasStacked || bundle.bundle.hasPostedNotification,
                    maxOtherRows = prefs.maxShadeExtraRows,
                    showOverflowLink = prefs.showNotifOverflowLink,
                    compactGridLargeBundles = prefs.compactGridLargeBundles,
                    ringerIconKey = prefs.ringerIconKey
                )
                if (posted) {
                    repository.markBundlePosted(bundle.bundle.id)
                }
            }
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

    fun setAutoNotifyEnabled(enabled: Boolean) {
        viewModelScope.launch {
            prefsRepository.setAutoNotifyEnabled(enabled)
        }
    }

    fun setThumbnailSettleSeconds(seconds: Int) {
        viewModelScope.launch {
            prefsRepository.setThumbnailSettleSeconds(seconds)
            _toasts.tryEmit(UiToast.Info("Thumbnail settle wait set to up to ${seconds}s."))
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
            pruneExpiredBundlesInternal(days, notifyUser = true)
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

    private suspend fun pruneExpiredBundlesInternal(retentionDays: Int, notifyUser: Boolean) {
        val removedIds = repository.pruneOldBundles(retentionDays)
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
            if (prefs.autoNotifyEnabled) {
                uiState.value.bundles
                    .filter { item ->
                        item.bundle.hasPostedNotification &&
                            !item.bundle.isSwiped &&
                            item.bundle.status != BundleStatus.DISMISSED &&
                            item.resolveCoverDisplay().isRinging
                    }
                    .forEach { item ->
                        notificationPublisher.publishBundleNotification(
                            item = item,
                            silentUpdate = true,
                            maxOtherRows = prefs.maxShadeExtraRows,
                            showOverflowLink = prefs.showNotifOverflowLink,
                            compactGridLargeBundles = prefs.compactGridLargeBundles,
                            ringerIconKey = option.key
                        )
                    }
            }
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
        val nowMillis: Long,
        val activeSim: ActiveSimulationState?
    )

    private data class TupleSetup(
        val simRuleId: String,
        val inspectedBundleId: String?,
        val inspectedEvent: CameraEventEntity?,
        val isPreferencesLoaded: Boolean,
        val isSetupPausedForRules: Boolean,
        val preferredRulesSectionIndex: Int
    )
}
