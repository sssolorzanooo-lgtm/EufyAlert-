package com.example.data

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import java.util.Locale
import java.util.UUID
import kotlin.math.abs

data class LiveCaptureResult(
    val bundle: BundleWithEvents,
    val eventId: String,
    val isUpdate: Boolean,
    val wasExtended: Boolean = false,
    val isSwiped: Boolean = false,
    val unswipedByNewAlert: Boolean = false,
    val newBundleReason: String = ""
)

data class FaceScanUpdateOutcome(
    val bundle: BundleWithEvents,
    val previousBestEventId: String?,
    val newBestEventId: String?,
    val coverChanged: Boolean
)

/**
 * Shared rules deciding whether a follow-up notification reusing the same system key
 * (sbn.key) is clearly an update to the same alert (for example, late thumbnail backfill)
 * rather than a brand-new alert replacing the same notification ID slot.
 */
object AlertUpdateMatcher {
    const val DEFAULT_UPDATE_WINDOW_MS = 10_000L
    private const val IDENTICAL_WITH_IMAGES_GRACE_MS = 2_000L
    private val whitespaceRegex = Regex("\\s+")

    fun updateWindowForSettle(settleSeconds: Int): Long =
        ((settleSeconds.coerceIn(
            UserPreferences.MIN_THUMBNAIL_SETTLE_SECONDS,
            UserPreferences.MAX_THUMBNAIL_SETTLE_SECONDS
        ) * 1000L) + 5_000L).coerceAtLeast(DEFAULT_UPDATE_WINDOW_MS)

    private fun normalize(value: String): String =
        value.trim().lowercase(Locale.ROOT).replace(whitespaceRegex, " ")

    fun isSameAlert(
        existingTitle: String,
        existingCaption: String,
        existingTimestampMillis: Long,
        existingHasImage: Boolean,
        incomingTitle: String,
        incomingCaption: String,
        incomingTimestampMillis: Long,
        incomingHasImage: Boolean,
        updateWindowMs: Long = DEFAULT_UPDATE_WINDOW_MS
    ): Boolean {
        val gapMs = abs(incomingTimestampMillis - existingTimestampMillis)
        if (gapMs > updateWindowMs) return false

        val oldTitle = normalize(existingTitle)
        val newTitle = normalize(incomingTitle)
        val oldCaption = normalize(existingCaption)
        val newCaption = normalize(incomingCaption)

        // Different title or caption means a new camera/event reused the same notification slot.
        if (oldTitle != newTitle) return false
        if (oldCaption != newCaption) return false

        // If the existing alert already has a snapshot image and a new alert with its own image
        // arrives more than 2 seconds later, treat it as a separate motion event.
        if (existingHasImage && incomingHasImage && gapMs > IDENTICAL_WITH_IMAGES_GRACE_MS) {
            return false
        }

        // If both have no image and the incoming notification was posted noticeably later,
        // treat it as a new alert rather than a silent refresh of the previous text-only alert.
        if (!existingHasImage && !incomingHasImage && gapMs > IDENTICAL_WITH_IMAGES_GRACE_MS) {
            return false
        }

        return true
    }
}

class AlertBundlerRepository(
    private val database: AlertFoldDatabase
) {
    private val priorityDao = database.cameraPriorityDao()
    private val ruleDao = database.appRuleDao()
    private val bundleDao = database.alertBundleDao()
    private val eventDao = database.cameraEventDao()

    val cameraPriorities: Flow<List<CameraPriorityEntity>> = priorityDao.observePriorities()
    val rules: Flow<List<AppRuleEntity>> = ruleDao.observeRules()
    val activeBundles: Flow<List<BundleWithEvents>> = bundleDao.observeActiveBundles()
    val dismissedBundles: Flow<List<BundleWithEvents>> = bundleDao.observeDismissedBundles()

    /**
     * Seeds only configuration defaults (device title order and starter app rules).
     * Never inserts fictitious events so first launch opens completely clean.
     */
    suspend fun ensureSeeded(skipDefaultDevices: Boolean = false) {
        if (!skipDefaultDevices && priorityDao.countPriorities() == 0) {
            priorityDao.upsertPriorities(CameraPriorityMatcher.defaultEntities())
        }
        if (ruleDao.countRules() == 0) {
            ruleDao.upsertRules(defaultRules())
        }
    }

    private fun defaultRules(): List<AppRuleEntity> = listOf(
        AppRuleEntity(
            id = "rule_eufy",
            appName = "Eufy Security",
            packageName = "com.oceanwing.battery.cam",
            iconKey = AppIconKey.EUFY,
            accentHex = 0xFF14C8F8,
            enabled = true,
            windowSeconds = 60,
            minEventsToBundle = 1,
            thumbnailPriority = ThumbnailPriority.PRIORITY_ORDER,
            autoNotify = true,
            showFullCollapsedImage = true
        ),
        AppRuleEntity(
            id = "rule_arlo",
            appName = "Arlo",
            packageName = "com.arlo.app",
            iconKey = AppIconKey.ARLO,
            accentHex = 0xFF34D399,
            enabled = false,
            windowSeconds = 90,
            minEventsToBundle = 3,
            thumbnailPriority = ThumbnailPriority.LATEST,
            autoNotify = false,
            showFullCollapsedImage = true
        ),
        AppRuleEntity(
            id = "rule_ring",
            appName = "Ring",
            packageName = "com.ringapp",
            iconKey = AppIconKey.RING,
            accentHex = 0xFF60A5FA,
            enabled = false,
            windowSeconds = 120,
            minEventsToBundle = 2,
            thumbnailPriority = ThumbnailPriority.PRIORITY_ORDER,
            autoNotify = false,
            showFullCollapsedImage = true
        )
    )

    // --- Device Title Priority CRUD & Reordering ---

    suspend fun addCameraTitle(title: String): Boolean {
        val cleaned = title.trim()
        if (cleaned.isEmpty()) return false
        val current = priorityDao.getPrioritiesSnapshot()
        if (current.any { it.title.equals(cleaned, ignoreCase = true) }) return false
        val nextOrder = (current.maxOfOrNull { it.sortOrder } ?: -1) + 1
        priorityDao.upsertPriority(
            CameraPriorityEntity(
                id = "cam_${UUID.randomUUID().toString().take(8)}",
                title = cleaned,
                sortOrder = nextOrder,
                enabled = true
            )
        )
        rerankAllActiveBundles()
        return true
    }

    suspend fun toggleCameraTitleEnabled(item: CameraPriorityEntity) {
        priorityDao.upsertPriority(item.copy(enabled = !item.enabled))
        rerankAllActiveBundles()
    }

    suspend fun moveCameraTitle(id: String, moveUp: Boolean) {
        val current = priorityDao.getPrioritiesSnapshot().sortedBy { it.sortOrder }.toMutableList()
        val index = current.indexOfFirst { it.id == id }
        if (index == -1) return
        val targetIndex = if (moveUp) index - 1 else index + 1
        if (targetIndex !in current.indices) return
        val swapped = current[index]
        current[index] = current[targetIndex]
        current[targetIndex] = swapped
        val normalized = current.mapIndexed { idx, entry -> entry.copy(sortOrder = idx) }
        priorityDao.upsertPriorities(normalized)
        rerankAllActiveBundles()
    }

    suspend fun renameCameraTitle(id: String, newTitle: String): Boolean {
        val cleaned = newTitle.trim()
        if (cleaned.isEmpty()) return false
        val current = priorityDao.getPrioritiesSnapshot()
        val existing = current.find { it.id == id } ?: return false
        if (current.any { it.id != id && it.title.equals(cleaned, ignoreCase = true) }) {
            return false
        }
        if (existing.title == cleaned) return true
        priorityDao.upsertPriority(existing.copy(title = cleaned))
        rerankAllActiveBundles()
        return true
    }

    suspend fun deleteCameraTitle(id: String): Boolean {
        priorityDao.deletePriority(id)
        val remaining = priorityDao.getPrioritiesSnapshot().sortedBy { it.sortOrder }
        priorityDao.upsertPriorities(remaining.mapIndexed { idx, entry -> entry.copy(sortOrder = idx) })
        rerankAllActiveBundles()
        return remaining.isEmpty()
    }

    suspend fun clearAllCameraTitles() {
        priorityDao.clearAll()
        rerankAllActiveBundles()
    }

    suspend fun replaceAllCameraTitles(devices: List<CameraPriorityEntity>) {
        val normalized = devices.mapIndexed { index, item -> item.copy(sortOrder = index) }
        priorityDao.clearAll()
        priorityDao.upsertPriorities(normalized)
        rerankAllActiveBundles()
    }

    suspend fun createBackupSnapshot(preferences: UserPreferences): AppBackupPayload {
        return database.withTransaction {
            AppBackupPayload(
                devices = priorityDao.getPrioritiesSnapshot().sortedBy { it.sortOrder },
                rules = ruleDao.getRulesSnapshot(),
                preferences = preferences
            )
        }
    }

    suspend fun restoreFullBackup(payload: AppBackupPayload): List<Int> {
        val previousActiveNotifIds = bundleDao.getActiveBundlesSnapshot().map { it.bundle.notificationId }
        database.withTransaction {
            if (payload.devices.isNotEmpty()) {
                val normalized = payload.devices.mapIndexed { index, item -> item.copy(sortOrder = index) }
                priorityDao.clearAll()
                priorityDao.upsertPriorities(normalized)
            }
            if (payload.rules != null) {
                ruleDao.clearAll()
                if (payload.rules.isNotEmpty()) {
                    ruleDao.upsertRules(payload.rules)
                }
            }
            if (payload.bundles != null) {
                eventDao.clearAll()
                bundleDao.clearAll()
                if (payload.bundles.isNotEmpty()) {
                    bundleDao.upsertBundles(payload.bundles.map { it.copy(isExpanded = false) })
                    val validBundleIds = payload.bundles.map { it.id }.toSet()
                    val validEvents = payload.events.orEmpty().filter { it.bundleId in validBundleIds }
                    if (validEvents.isNotEmpty()) {
                        eventDao.insertEvents(validEvents)
                    }
                }
            }
        }
        if (payload.bundles == null) {
            if (payload.devices.isNotEmpty()) {
                rerankAllActiveBundles()
            }
            return emptyList()
        }
        val restoredNotifIds = payload.bundles.orEmpty()
            .filter { it.status != BundleStatus.DISMISSED }
            .map { it.notificationId }
            .toSet()
        return previousActiveNotifIds.filter { it != 0 && it !in restoredNotifIds }
    }

    suspend fun rerankAllActiveBundles(
        ignoreManualCover: Boolean = false,
        preferFacesForCover: Boolean = true
    ) {
        val priorities = priorityDao.getPrioritiesSnapshot()
        val active = bundleDao.getActiveBundlesSnapshot()
        active.forEach { item ->
            if (!item.bundle.isManualCover || ignoreManualCover) {
                applyPriorityToBundle(
                    bundleId = item.bundle.id,
                    cachedPriorities = priorities,
                    forceClearManual = ignoreManualCover,
                    preserveCollectingStatus = true,
                    preferFacesForCover = preferFacesForCover
                )
            }
        }
    }

    suspend fun applyPriorityToBundle(
        bundleId: String,
        cachedPriorities: List<CameraPriorityEntity>? = null,
        forceClearManual: Boolean = false,
        preserveCollectingStatus: Boolean = false,
        preferFacesForCover: Boolean = true
    ): BundleWithEvents? {
        val item = bundleDao.getBundleWithEvents(bundleId) ?: return null
        if (item.events.isEmpty()) return item
        val priorities = cachedPriorities ?: priorityDao.getPrioritiesSnapshot()
        val rule = ruleDao.getRuleById(item.bundle.ruleId)
        val mode = rule?.thumbnailPriority ?: ThumbnailPriority.PRIORITY_ORDER

        val result = CameraPriorityMatcher.selectCover(
            events = item.sortedEvents,
            orderedPriorities = priorities,
            mode = mode,
            preferFacesForCover = preferFacesForCover
        )
        eventDao.updateEvents(result.updatedEvents)

        val keepManual = item.bundle.isManualCover && !forceClearManual
        val nextStatus = if (preserveCollectingStatus && item.bundle.status == BundleStatus.COLLECTING) {
            BundleStatus.COLLECTING
        } else {
            BundleStatus.READY
        }
        val winnerEvent = if (keepManual) {
            result.updatedEvents.firstOrNull { it.id == item.bundle.bestEventId }
                ?: result.updatedEvents.firstOrNull { it.id == result.bestEventId }
        } else {
            result.updatedEvents.firstOrNull { it.id == result.bestEventId }
        }
        val winnerTitle = CameraPriorityMatcher.resolveBundleTitle(
            events = result.updatedEvents,
            coverEvent = winnerEvent,
            fallbackTitle = item.bundle.title
        )
        bundleDao.upsertBundle(
            item.bundle.copy(
                title = winnerTitle,
                status = nextStatus,
                bestEventId = if (keepManual) item.bundle.bestEventId else result.bestEventId,
                isManualCover = keepManual,
                movementSummary = result.movementSummary,
                selectionRationale = if (keepManual) {
                    item.bundle.selectionRationale
                } else {
                    result.selectionRationale
                },
                updatedAtMillis = System.currentTimeMillis()
            )
        )
        return bundleDao.getBundleWithEvents(bundleId)
    }

    // --- App Rules ---

    suspend fun getRule(ruleId: String): AppRuleEntity? = ruleDao.getRuleById(ruleId)

    suspend fun getEnabledRuleForPackage(packageName: String): AppRuleEntity? {
        val target = packageName.trim()
        if (target.isEmpty()) return null
        return ruleDao.getRulesSnapshot().firstOrNull {
            it.enabled && it.packageName.trim().equals(target, ignoreCase = true)
        }
    }

    suspend fun upsertRule(rule: AppRuleEntity) {
        ruleDao.upsertRule(rule)
        rerankAllActiveBundles(ignoreManualCover = false)
    }

    suspend fun deleteRule(ruleId: String) {
        ruleDao.deleteRule(ruleId)
    }

    // --- Bundles & Events ---

    suspend fun getBundleWithEvents(bundleId: String): BundleWithEvents? =
        bundleDao.getBundleWithEvents(bundleId)

    suspend fun addEventToBundleWindow(
        rule: AppRuleEntity,
        titleHint: String,
        cameraZone: String,
        caption: String,
        imageRef: String,
        nowMillis: Long = System.currentTimeMillis()
    ): BundleWithEvents {
        val openBundle = bundleDao.findOpenCollectingBundle(rule.id, nowMillis)
        val bundle = if (openBundle != null) {
            openBundle.copy(
                updatedAtMillis = nowMillis,
                title = titleHint.ifBlank { openBundle.title }
            ).also { bundleDao.upsertBundle(it) }
        } else {
            val newId = "bundle_${UUID.randomUUID().toString().take(8)}"
            AlertBundleEntity(
                id = newId,
                ruleId = rule.id,
                appName = rule.appName,
                packageName = rule.packageName,
                iconKey = rule.iconKey,
                accentHex = rule.accentHex,
                title = titleHint.ifBlank { "${rule.appName} Motion Burst" },
                movementSummary = "Collecting alerts within ${rule.windowSeconds}s window…",
                selectionRationale = "Choosing highest-priority device title as alerts arrive…",
                status = BundleStatus.COLLECTING,
                windowSeconds = rule.windowSeconds,
                windowEndsAtMillis = nowMillis + rule.windowSeconds * 1000L,
                startedAtMillis = nowMillis,
                updatedAtMillis = nowMillis,
                isExpanded = false,
                notificationId = safeNotificationId(newId)
            ).also { bundleDao.upsertBundle(it) }
        }

        val event = CameraEventEntity(
            id = "ev_${UUID.randomUUID().toString().take(8)}",
            bundleId = bundle.id,
            cameraZone = cameraZone,
            caption = caption,
            imageRef = imageRef,
            capturedAtMillis = nowMillis
        )
        eventDao.insertEvent(event)

        val priorities = priorityDao.getPrioritiesSnapshot()
        val updatedItem = bundleDao.getBundleWithEvents(bundle.id)!!
        val sel = CameraPriorityMatcher.selectCover(
            events = updatedItem.sortedEvents,
            orderedPriorities = priorities,
            mode = rule.thumbnailPriority,
            preferFacesForCover = true
        )
        eventDao.updateEvents(sel.updatedEvents)
        val keepManual = updatedItem.bundle.isManualCover
        val resolvedBestId = if (keepManual) updatedItem.bundle.bestEventId else sel.bestEventId
        val winnerEvent = sel.updatedEvents.firstOrNull { it.id == resolvedBestId }
            ?: sel.updatedEvents.firstOrNull { it.id == sel.bestEventId }
        val resolvedTitle = CameraPriorityMatcher.resolveBundleTitle(
            events = sel.updatedEvents,
            coverEvent = winnerEvent,
            fallbackTitle = updatedItem.bundle.title
        )
        bundleDao.upsertBundle(
            updatedItem.bundle.copy(
                title = resolvedTitle,
                bestEventId = resolvedBestId,
                movementSummary = sel.movementSummary,
                selectionRationale = if (keepManual) {
                    updatedItem.bundle.selectionRationale
                } else {
                    sel.selectionRationale
                },
                updatedAtMillis = nowMillis
            )
        )
        return bundleDao.getBundleWithEvents(bundle.id)!!
    }

    /**
     * Records a settled real notification captured by AlertFoldNotificationListener.
     * Only treats a reused system notification key as an in-place update when the existing event
     * belongs to an open COLLECTING bundle AND clearly represents the same alert (same title &
     * caption within the short update window). Otherwise inserts a brand-new event so reused
     * notification IDs still bundle and trigger the drawer summary notification.
     */
    suspend fun recordLiveNotification(
        rule: AppRuleEntity,
        sourceKey: String,
        title: String,
        caption: String,
        searchText: String,
        imageRef: String,
        postedAtMillis: Long,
        sameAlertWindowMs: Long = AlertUpdateMatcher.DEFAULT_UPDATE_WINDOW_MS,
        continueWindowSeconds: Int = 180,
        lastPostTimeMillis: Long = 0L,
        isFromMissedScan: Boolean = false,
        preferFacesForCover: Boolean = true
    ): LiveCaptureResult {
        val validPostTimeMillis = lastPostTimeMillis.coerceAtLeast(0L)
        val nowMillis = System.currentTimeMillis()
        val extendDurationMs = continueWindowSeconds.coerceIn(60, 600) * 1000L
        val effectiveTitle = title.ifBlank { rule.appName }
        val effectiveCaption = caption.ifBlank { "Notification captured" }

        val existingEvent = if (sourceKey.isNotBlank()) {
            eventDao.findLatestEventBySourceKeyInOpenBundle(sourceKey, postedAtMillis)
        } else {
            null
        }

        val isSameAlertUpdate = existingEvent != null && AlertUpdateMatcher.isSameAlert(
            existingTitle = existingEvent.cameraZone,
            existingCaption = existingEvent.caption,
            existingTimestampMillis = existingEvent.capturedAtMillis,
            existingHasImage = existingEvent.imageRef.isNotBlank(),
            incomingTitle = effectiveTitle,
            incomingCaption = effectiveCaption,
            incomingTimestampMillis = postedAtMillis,
            incomingHasImage = imageRef.isNotBlank(),
            updateWindowMs = sameAlertWindowMs
        )

        if (existingEvent != null && isSameAlertUpdate) {
            val mergedSearch = listOf(existingEvent.searchText, searchText)
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(" ")
            val hasBothDistinctImages = existingEvent.imageRef.isNotBlank() &&
                imageRef.isNotBlank() &&
                existingEvent.imageRef != imageRef

            val resultEventId = if (hasBothDistinctImages) {
                // Keep every captured picture in the bundle, including updated images for the same alert.
                val newImageEvent = CameraEventEntity(
                    id = "ev_${UUID.randomUUID().toString().take(8)}",
                    bundleId = existingEvent.bundleId,
                    cameraZone = title.ifBlank { existingEvent.cameraZone },
                    caption = caption.ifBlank { existingEvent.caption },
                    imageRef = imageRef,
                    capturedAtMillis = maxOf(postedAtMillis, existingEvent.capturedAtMillis + 1L),
                    sourceKey = sourceKey,
                    searchText = mergedSearch,
                    waveNumber = existingEvent.waveNumber,
                    lastPostTimeMillis = maxOf(existingEvent.lastPostTimeMillis, validPostTimeMillis)
                )
                eventDao.insertEvent(newImageEvent)
                newImageEvent.id
            } else {
                val improvedImage = if (imageRef.isNotBlank()) imageRef else existingEvent.imageRef
                eventDao.updateEvent(
                    existingEvent.copy(
                        cameraZone = title.ifBlank { existingEvent.cameraZone },
                        caption = caption.ifBlank { existingEvent.caption },
                        imageRef = improvedImage,
                        searchText = mergedSearch,
                        lastPostTimeMillis = maxOf(existingEvent.lastPostTimeMillis, validPostTimeMillis)
                    )
                )
                existingEvent.id
            }
            val bundle = bundleDao.getBundleWithEvents(existingEvent.bundleId)
            if (bundle != null) {
                val updated = applyPriorityToBundle(
                    bundleId = bundle.bundle.id,
                    preserveCollectingStatus = true,
                    preferFacesForCover = preferFacesForCover
                ) ?: bundle
                return LiveCaptureResult(
                    bundle = updated,
                    eventId = resultEventId,
                    isUpdate = true,
                    wasExtended = bundle.bundle.status == BundleStatus.READY,
                    isSwiped = updated.bundle.isSwiped,
                    unswipedByNewAlert = false
                )
            }
        }

        val isRealNotification = sourceKey.isNotBlank()
        val openBundle = if (isRealNotification) {
            bundleDao.findOpenCollectingRealBundle(rule.id, postedAtMillis)
        } else {
            bundleDao.findOpenCollectingSimulatedBundle(rule.id, postedAtMillis)
        }

        // If a bundle is still marked COLLECTING after its initial window passed (for example,
        // finalization was delayed by settling or a restart), check whether this alert still
        // falls within its follow-up window; if so, finalize it first instead of splitting.
        var finalizedExpiredBundle: AlertBundleEntity? = null
        if (openBundle == null) {
            val expiredCollecting = if (isRealNotification) {
                bundleDao.findExpiredCollectingRealBundle(rule.id, postedAtMillis)
            } else {
                bundleDao.findExpiredCollectingSimulatedBundle(rule.id, postedAtMillis)
            }
            if (expiredCollecting != null) {
                val expiredWithEvents = bundleDao.getBundleWithEvents(expiredCollecting.id)
                val expiredLastEventAt = expiredWithEvents?.events?.maxOfOrNull { it.capturedAtMillis }
                    ?: expiredCollecting.windowEndsAtMillis
                if (expiredLastEventAt + extendDurationMs > postedAtMillis) {
                    finalizedExpiredBundle = finalizeBundle(
                        bundleId = expiredCollecting.id,
                        continueWindowSeconds = continueWindowSeconds
                    )?.bundle
                }
            }
        }

        val extendableBundle = if (openBundle == null) {
            finalizedExpiredBundle ?: if (isRealNotification) {
                bundleDao.findExtendableRealBundle(rule.id, postedAtMillis)
            } else {
                bundleDao.findExtendableSimulatedBundle(rule.id, postedAtMillis)
            }
        } else null
        val wasExtended = extendableBundle != null

        val targetBundle = openBundle ?: extendableBundle
        val wasTargetSwiped = targetBundle?.isSwiped == true
        val shouldUnswipeTarget = wasTargetSwiped && !isFromMissedScan
        val existingBundleWithEvents = targetBundle?.let { bundleDao.getBundleWithEvents(it.id) }
        val existingMaxWave = existingBundleWithEvents?.events?.maxOfOrNull { it.waveNumber } ?: 0
        val existingLastEventAt = existingBundleWithEvents?.events?.maxOfOrNull { it.capturedAtMillis } ?: 0L
        val waveGapMs = rule.windowSeconds.coerceAtLeast(30) * 1000L
        val nextWaveNumber = when {
            extendableBundle == null -> existingMaxWave
            existingLastEventAt == 0L -> existingMaxWave
            postedAtMillis - existingLastEventAt > waveGapMs -> existingMaxWave + 1
            existingMaxWave == 0 && extendableBundle.windowEndsAtMillis > 0L && postedAtMillis >= extendableBundle.windowEndsAtMillis -> existingMaxWave + 1
            else -> existingMaxWave
        }
        val extendAnchorMillis = maxOf(existingLastEventAt, postedAtMillis)

        var newBundleReason = ""
        val bundle = when {
            openBundle != null -> {
                openBundle.copy(
                    updatedAtMillis = nowMillis,
                    isSwiped = if (shouldUnswipeTarget) false else openBundle.isSwiped,
                    statusReason = if (shouldUnswipeTarget) "" else openBundle.statusReason,
                    statusReasonAtMillis = if (shouldUnswipeTarget) 0L else openBundle.statusReasonAtMillis
                ).also { bundleDao.upsertBundle(it) }
            }
            extendableBundle != null -> {
                extendableBundle.copy(
                    updatedAtMillis = nowMillis,
                    extendUntilMillis = extendAnchorMillis + extendDurationMs,
                    isSwiped = if (shouldUnswipeTarget) false else extendableBundle.isSwiped,
                    statusReason = if (shouldUnswipeTarget) "" else extendableBundle.statusReason,
                    statusReasonAtMillis = if (shouldUnswipeTarget) 0L else extendableBundle.statusReasonAtMillis
                ).also { bundleDao.upsertBundle(it) }
            }
            else -> {
                val previousBundle = if (isRealNotification) {
                    bundleDao.findLatestRealBundle(rule.id)
                } else {
                    bundleDao.findLatestSimulatedBundle(rule.id)
                }
                newBundleReason = when {
                    previousBundle == null -> "no_previous_bundle rule=${rule.id}"
                    previousBundle.status == BundleStatus.DISMISSED ->
                        "previous_dismissed prev=${previousBundle.id} rule=${rule.id}"
                    previousBundle.status == BundleStatus.COLLECTING -> {
                        val prevEvents = bundleDao.getBundleWithEvents(previousBundle.id)?.events.orEmpty()
                        val prevLastAt = prevEvents.maxOfOrNull { it.capturedAtMillis }
                            ?: previousBundle.windowEndsAtMillis
                        val followupEnd = prevLastAt + extendDurationMs
                        "expired_collecting_past_followup prev=${previousBundle.id} winDeltaMs=${postedAtMillis - previousBundle.windowEndsAtMillis} fuDeltaMs=${postedAtMillis - followupEnd}"
                    }
                    previousBundle.status == BundleStatus.READY && previousBundle.extendUntilMillis <= postedAtMillis ->
                        "followup_window_ended prev=${previousBundle.id} fuDeltaMs=${postedAtMillis - previousBundle.extendUntilMillis}"
                    else ->
                        "no_matching_open_bundle prev=${previousBundle.id} status=${previousBundle.status.name} rule=${rule.id}"
                }
                val newId = "bundle_${UUID.randomUUID().toString().take(8)}"
                AlertBundleEntity(
                    id = newId,
                    ruleId = rule.id,
                    appName = rule.appName,
                    packageName = rule.packageName,
                    iconKey = rule.iconKey,
                    accentHex = rule.accentHex,
                    title = "${rule.appName} Alert Bundle",
                    movementSummary = "Collecting alerts within ${rule.windowSeconds}s window…",
                    selectionRationale = "Choosing highest-priority device title as alerts arrive…",
                    status = BundleStatus.COLLECTING,
                    windowSeconds = rule.windowSeconds,
                    windowEndsAtMillis = postedAtMillis + rule.windowSeconds * 1000L,
                    startedAtMillis = postedAtMillis,
                    updatedAtMillis = nowMillis,
                    isExpanded = false,
                    notificationId = safeNotificationId(newId),
                    extendUntilMillis = 0L,
                    isSwiped = false,
                    statusReason = "",
                    statusReasonAtMillis = 0L,
                    hasPostedNotification = false
                ).also { bundleDao.upsertBundle(it) }
            }
        }

        val event = CameraEventEntity(
            id = "ev_${UUID.randomUUID().toString().take(8)}",
            bundleId = bundle.id,
            cameraZone = effectiveTitle,
            caption = effectiveCaption,
            imageRef = imageRef,
            capturedAtMillis = postedAtMillis,
            sourceKey = sourceKey,
            searchText = searchText,
            waveNumber = nextWaveNumber,
            lastPostTimeMillis = validPostTimeMillis
        )
        eventDao.insertEvent(event)

        val priorities = priorityDao.getPrioritiesSnapshot()
        val updatedItem = bundleDao.getBundleWithEvents(bundle.id)!!
        val sel = CameraPriorityMatcher.selectCover(
            events = updatedItem.sortedEvents,
            orderedPriorities = priorities,
            mode = rule.thumbnailPriority,
            preferFacesForCover = preferFacesForCover
        )
        eventDao.updateEvents(sel.updatedEvents)
        val keepManual = updatedItem.bundle.isManualCover
        val resolvedBestId = if (keepManual) updatedItem.bundle.bestEventId else sel.bestEventId
        val winnerEvent = sel.updatedEvents.firstOrNull { it.id == resolvedBestId }
            ?: sel.updatedEvents.firstOrNull { it.id == sel.bestEventId }
        val dynamicTitle = CameraPriorityMatcher.resolveBundleTitle(
            events = sel.updatedEvents,
            coverEvent = winnerEvent,
            fallbackTitle = title.ifBlank { rule.appName }
        )
        val latestEventAt = updatedItem.events.maxOfOrNull { it.capturedAtMillis } ?: postedAtMillis
        bundleDao.upsertBundle(
            updatedItem.bundle.copy(
                title = dynamicTitle,
                bestEventId = resolvedBestId,
                movementSummary = sel.movementSummary,
                selectionRationale = if (keepManual) {
                    updatedItem.bundle.selectionRationale
                } else {
                    sel.selectionRationale
                },
                updatedAtMillis = nowMillis,
                extendUntilMillis = if (wasExtended) {
                    latestEventAt + extendDurationMs
                } else {
                    updatedItem.bundle.extendUntilMillis
                }
            )
        )
        val finalBundle = bundleDao.getBundleWithEvents(bundle.id)!!
        return LiveCaptureResult(
            bundle = finalBundle,
            eventId = event.id,
            isUpdate = false,
            wasExtended = wasExtended,
            isSwiped = finalBundle.bundle.isSwiped,
            unswipedByNewAlert = shouldUnswipeTarget,
            newBundleReason = newBundleReason
        )
    }

    suspend fun hasAnyBundles(): Boolean = bundleDao.countAllBundles() > 0

    suspend fun isEventAlreadyRecorded(
        sourceKey: String,
        rawPostTimeMillis: Long,
        title: String,
        caption: String,
        postedAtMillis: Long,
        hasImage: Boolean,
        sameAlertWindowMs: Long = AlertUpdateMatcher.DEFAULT_UPDATE_WINDOW_MS
    ): Boolean {
        if (sourceKey.isBlank()) return false
        if (rawPostTimeMillis > 0L && eventDao.existsBySourceKeyAndPostTime(sourceKey, rawPostTimeMillis)) {
            return true
        }
        val candidates = eventDao.findEventsBySourceKey(sourceKey)
        if (candidates.isEmpty()) return false
        val effectiveTitle = title.trim()
        val effectiveCaption = caption.trim()
        return candidates.any { existing ->
            if (rawPostTimeMillis > 0L && existing.lastPostTimeMillis == rawPostTimeMillis) {
                return@any true
            }
            AlertUpdateMatcher.isSameAlert(
                existingTitle = existing.cameraZone,
                existingCaption = existing.caption,
                existingTimestampMillis = existing.capturedAtMillis,
                existingHasImage = existing.imageRef.isNotBlank(),
                incomingTitle = effectiveTitle.ifBlank { existing.cameraZone },
                incomingCaption = effectiveCaption.ifBlank { existing.caption },
                incomingTimestampMillis = postedAtMillis,
                incomingHasImage = hasImage,
                updateWindowMs = sameAlertWindowMs
            )
        }
    }

    suspend fun getCollectingBundlesSnapshot(): List<BundleWithEvents> =
        bundleDao.getCollectingBundlesSnapshot()

    suspend fun getReadyWithExtendWindowBundlesSnapshot(): List<BundleWithEvents> =
        bundleDao.getReadyWithExtendWindowBundlesSnapshot()

    /**
     * Marks a collecting bundle READY, starts the sliding follow-up window (default 3 min),
     * and re-runs device title priority across all collected events.
     */
    suspend fun finalizeBundle(
        bundleId: String,
        continueWindowSeconds: Int = 180,
        preferFacesForCover: Boolean = true
    ): BundleWithEvents? {
        val item = bundleDao.getBundleWithEvents(bundleId) ?: return null
        if (item.events.isEmpty()) return item
        val rule = ruleDao.getRuleById(item.bundle.ruleId)
        val priorities = priorityDao.getPrioritiesSnapshot()
        val mode = rule?.thumbnailPriority ?: ThumbnailPriority.PRIORITY_ORDER
        val sel = CameraPriorityMatcher.selectCover(
            events = item.sortedEvents,
            orderedPriorities = priorities,
            mode = mode,
            preferFacesForCover = preferFacesForCover
        )
        eventDao.updateEvents(sel.updatedEvents)

        val nowMillis = System.currentTimeMillis()
        val extendDurationMs = continueWindowSeconds.coerceIn(60, 600) * 1000L
        val lastEventAt = item.events.maxOfOrNull { it.capturedAtMillis } ?: nowMillis
        val anchorMillis = lastEventAt
        val keepManual = item.bundle.isManualCover
        val resolvedBestId = if (keepManual) item.bundle.bestEventId else sel.bestEventId
        val winnerEvent = sel.updatedEvents.firstOrNull { it.id == resolvedBestId }
        val dynamicTitle = CameraPriorityMatcher.resolveBundleTitle(
            events = sel.updatedEvents,
            coverEvent = winnerEvent,
            fallbackTitle = item.bundle.title
        )
        bundleDao.upsertBundle(
            item.bundle.copy(
                title = dynamicTitle,
                status = BundleStatus.READY,
                bestEventId = resolvedBestId,
                movementSummary = sel.movementSummary,
                selectionRationale = if (keepManual) {
                    item.bundle.selectionRationale
                } else {
                    sel.selectionRationale
                },
                updatedAtMillis = nowMillis,
                extendUntilMillis = anchorMillis + extendDurationMs
            )
        )
        return bundleDao.getBundleWithEvents(bundleId)
    }

    suspend fun findEventBySourceKey(sourceKey: String): CameraEventEntity? {
        if (sourceKey.isBlank()) return null
        return eventDao.findBySourceKey(sourceKey)
    }

    suspend fun getAllEventIds(): Set<String> = eventDao.getAllEventIds().toSet()

    suspend fun getAllSourceKeys(): Set<String> = eventDao.getAllSourceKeys().toSet()

    suspend fun getAllReferencedImageRefs(): Set<String> = eventDao.getAllImageRefs().toSet()

    suspend fun recordFaceScanResult(
        eventId: String,
        scanResult: FaceScanResult,
        preferFacesForCover: Boolean = true
    ): FaceScanUpdateOutcome? {
        val event = eventDao.getEventById(eventId) ?: return null
        eventDao.updateFaceScanResult(
            eventId = eventId,
            status = scanResult.status.name,
            faceFound = scanResult.faceFound,
            faceScore = scanResult.bestScore,
            faceCount = scanResult.faceCount
        )
        val before = bundleDao.getBundleWithEvents(event.bundleId) ?: return null
        val prevBestId = before.bundle.bestEventId
        if (scanResult.status == FaceScanStatus.FAILED || before.bundle.isManualCover || !preferFacesForCover) {
            return FaceScanUpdateOutcome(
                bundle = before,
                previousBestEventId = prevBestId,
                newBestEventId = prevBestId,
                coverChanged = false
            )
        }
        val after = applyPriorityToBundle(
            bundleId = event.bundleId,
            preserveCollectingStatus = true,
            preferFacesForCover = preferFacesForCover
        ) ?: before
        return FaceScanUpdateOutcome(
            bundle = after,
            previousBestEventId = prevBestId,
            newBestEventId = after.bundle.bestEventId,
            coverChanged = after.bundle.bestEventId != prevBestId
        )
    }

    suspend fun getPrioritiesSnapshot(): List<CameraPriorityEntity> =
        priorityDao.getPrioritiesSnapshot()

    suspend fun getEventById(eventId: String): CameraEventEntity? =
        eventDao.getEventById(eventId)

    suspend fun createBundleFromImages(
        rule: AppRuleEntity,
        title: String,
        frames: List<Triple<String, String, String>>,
        nowMillis: Long = System.currentTimeMillis(),
        continueWindowSeconds: Int = 180,
        faceResults: List<FaceScanResult>? = null,
        preferFacesForCover: Boolean = true
    ): BundleWithEvents {
        val extendDurationMs = continueWindowSeconds.coerceIn(60, 600) * 1000L
        val priorities = priorityDao.getPrioritiesSnapshot()

        // Stack simulated bursts only with other simulated bundles (blank sourceKey) for the
        // same rule inside the keep-adding window; never merge with real notifications.
        val openBundle = bundleDao.findOpenCollectingSimulatedBundle(rule.id, nowMillis)
            ?: bundleDao.findExtendableSimulatedBundle(rule.id, nowMillis)
        val existingBundleWithEvents = openBundle?.let { bundleDao.getBundleWithEvents(it.id) }

        if (existingBundleWithEvents != null) {
            val targetId = existingBundleWithEvents.bundle.id
            val nextWave = (existingBundleWithEvents.events.maxOfOrNull { it.waveNumber } ?: 0) + 1
            val lastExistingTs = existingBundleWithEvents.events.maxOfOrNull { it.capturedAtMillis } ?: nowMillis
            val baseStart = maxOf(nowMillis, lastExistingTs + 1_000L)
            val newEvents = frames.mapIndexed { index, (zone, caption, imageRef) ->
                val scan = faceResults?.getOrNull(index)
                CameraEventEntity(
                    id = "ev_${UUID.randomUUID().toString().take(8)}",
                    bundleId = targetId,
                    cameraZone = zone,
                    caption = caption,
                    imageRef = imageRef,
                    capturedAtMillis = baseStart + index * 1_000L,
                    waveNumber = nextWave,
                    faceScanStatus = scan?.status?.name ?: FaceScanStatus.UNSCANNED.name,
                    faceFound = scan?.faceFound ?: false,
                    faceScore = scan?.bestScore ?: 0f,
                    faceCount = scan?.faceCount ?: 0
                )
            }
            eventDao.insertEvents(newEvents)
            val combinedEvents = existingBundleWithEvents.events + newEvents
            val sel = CameraPriorityMatcher.selectCover(
                events = combinedEvents,
                orderedPriorities = priorities,
                mode = rule.thumbnailPriority,
                preferFacesForCover = preferFacesForCover
            )
            eventDao.updateEvents(sel.updatedEvents)
            val keepManual = existingBundleWithEvents.bundle.isManualCover
            val resolvedBestId = if (keepManual) existingBundleWithEvents.bundle.bestEventId else sel.bestEventId
            val winnerEvent = sel.updatedEvents.firstOrNull { it.id == resolvedBestId }
            val bundleTitle = CameraPriorityMatcher.resolveBundleTitle(
                events = sel.updatedEvents,
                coverEvent = winnerEvent,
                fallbackTitle = existingBundleWithEvents.bundle.title
            )
            val latestEventMillis = newEvents.maxOfOrNull { it.capturedAtMillis } ?: baseStart
            bundleDao.upsertBundle(
                existingBundleWithEvents.bundle.copy(
                    title = bundleTitle,
                    status = BundleStatus.READY,
                    movementSummary = sel.movementSummary,
                    selectionRationale = if (keepManual) {
                        existingBundleWithEvents.bundle.selectionRationale
                    } else {
                        sel.selectionRationale
                    },
                    bestEventId = resolvedBestId,
                    updatedAtMillis = latestEventMillis,
                    extendUntilMillis = latestEventMillis + extendDurationMs
                )
            )
            return bundleDao.getBundleWithEvents(targetId)!!
        }

        val newId = "bundle_${UUID.randomUUID().toString().take(8)}"
        val rawEvents = frames.mapIndexed { index, (zone, caption, imageRef) ->
            val scan = faceResults?.getOrNull(index)
            CameraEventEntity(
                id = "ev_${UUID.randomUUID().toString().take(8)}",
                bundleId = newId,
                cameraZone = zone,
                caption = caption,
                imageRef = imageRef,
                capturedAtMillis = nowMillis + index * 1_000L,
                waveNumber = 0,
                faceScanStatus = scan?.status?.name ?: FaceScanStatus.UNSCANNED.name,
                faceFound = scan?.faceFound ?: false,
                faceScore = scan?.bestScore ?: 0f,
                faceCount = scan?.faceCount ?: 0
            )
        }
        val sel = CameraPriorityMatcher.selectCover(
            events = rawEvents,
            orderedPriorities = priorities,
            mode = rule.thumbnailPriority,
            preferFacesForCover = preferFacesForCover
        )
        val winnerEvent = sel.updatedEvents.firstOrNull { it.id == sel.bestEventId }
        val bundleTitle = CameraPriorityMatcher.resolveBundleTitle(
            events = sel.updatedEvents,
            coverEvent = winnerEvent,
            fallbackTitle = title
        )
        val latestEventMillis = rawEvents.maxOfOrNull { it.capturedAtMillis } ?: nowMillis
        val bundle = AlertBundleEntity(
            id = newId,
            ruleId = rule.id,
            appName = rule.appName,
            packageName = rule.packageName,
            iconKey = rule.iconKey,
            accentHex = rule.accentHex,
            title = bundleTitle,
            movementSummary = sel.movementSummary,
            selectionRationale = sel.selectionRationale,
            status = BundleStatus.READY,
            windowSeconds = rule.windowSeconds,
            windowEndsAtMillis = nowMillis,
            startedAtMillis = nowMillis,
            updatedAtMillis = latestEventMillis,
            bestEventId = sel.bestEventId,
            isExpanded = false,
            notificationId = safeNotificationId(newId),
            extendUntilMillis = latestEventMillis + extendDurationMs
        )
        bundleDao.upsertBundle(bundle)
        eventDao.insertEvents(sel.updatedEvents)
        return bundleDao.getBundleWithEvents(newId)!!
    }

    suspend fun setManualCover(bundleId: String, eventId: String) {
        val existingItem = bundleDao.getBundleWithEvents(bundleId) ?: return
        val existing = existingItem.bundle
        val pickedEvent = existingItem.events.firstOrNull { it.id == eventId } ?: existingItem.bestEvent
        val resolvedTitle = CameraPriorityMatcher.resolveBundleTitle(
            events = existingItem.events,
            coverEvent = pickedEvent,
            fallbackTitle = existing.title
        )
        bundleDao.upsertBundle(
            existing.copy(
                title = resolvedTitle,
                bestEventId = eventId,
                isManualCover = true,
                selectionRationale = "Manually pinned as cover thumbnail from the timeline.",
                updatedAtMillis = System.currentTimeMillis()
            )
        )
    }

    suspend fun setExpanded(bundleId: String, expanded: Boolean) {
        bundleDao.setExpanded(bundleId, expanded)
    }

    suspend fun collapseAllBundles() {
        bundleDao.collapseAllBundles()
    }

    suspend fun setShadeExpanded(bundleId: String, expanded: Boolean): BundleWithEvents? {
        bundleDao.setShadeExpanded(bundleId, expanded)
        return bundleDao.getBundleWithEvents(bundleId)
    }

    suspend fun toggleShadeExpanded(bundleId: String): BundleWithEvents? {
        val current = bundleDao.getBundleWithEvents(bundleId) ?: return null
        val next = !current.bundle.isShadeExpanded
        bundleDao.setShadeExpanded(bundleId, next)
        return bundleDao.getBundleWithEvents(bundleId)
    }

    suspend fun markBundleSwipedByNotificationId(
        notificationId: Int,
        reason: String,
        reasonAtMillis: Long = System.currentTimeMillis()
    ): List<String> {
        if (notificationId == 0) return emptyList()
        val ids = bundleDao.getActiveBundleIdsByNotificationId(notificationId)
        bundleDao.markSwipedByNotificationId(
            notificationId = notificationId,
            reason = reason,
            reasonAtMillis = reasonAtMillis
        )
        return ids
    }

    suspend fun recordSystemRemovalReasonByNotificationId(
        notificationId: Int,
        reasonCode: Int,
        reasonAtMillis: Long = System.currentTimeMillis()
    ): List<String> {
        if (notificationId == 0) return emptyList()
        val ids = bundleDao.getActiveBundleIdsByNotificationId(notificationId)
        if (ids.isEmpty()) return emptyList()
        bundleDao.setStatusReasonByNotificationId(
            notificationId = notificationId,
            reason = BundleReasons.removedBySystemOrOtherApp(reasonCode),
            reasonAtMillis = reasonAtMillis
        )
        return ids
    }

    suspend fun markBundlePosted(bundleId: String) {
        bundleDao.markPosted(bundleId)
    }

    suspend fun closeExtendWindowForNotificationId(notificationId: Int): List<String> {
        if (notificationId == 0) return emptyList()
        val ids = bundleDao.getActiveBundleIdsByNotificationId(notificationId)
        bundleDao.closeExtendWindowByNotificationId(notificationId)
        return ids
    }

    suspend fun dismissBundle(bundleId: String) {
        bundleDao.dismissBundleAndCloseExtend(bundleId, reason = BundleReasons.DISMISSED_IN_APP)
    }

    suspend fun restoreBundle(bundleId: String) {
        bundleDao.restoreBundleState(bundleId, BundleStatus.READY)
    }

    suspend fun clearDismissedHistory() {
        bundleDao.deleteDismissedBundles()
    }

    suspend fun getAllBundlesWithEventsSnapshot(): List<BundleWithEvents> =
        bundleDao.getAllBundlesWithEventsSnapshot()

    suspend fun clearActiveBundles(): List<Int> {
        val activeIds = bundleDao.getActiveBundlesSnapshot().map { it.bundle.notificationId }
        bundleDao.deleteAllActiveBundles()
        return activeIds
    }

    suspend fun clearSimulatedBundles(): Int =
        bundleDao.deleteAllSimulatedBundles()

    suspend fun pruneOldBundles(
        retentionDays: Int,
        minUpdatedAtMillis: Long = 0L,
        nowMillis: Long = System.currentTimeMillis()
    ): List<Int> {
        if (retentionDays <= 0) return emptyList()
        val cutoffMillis = nowMillis - retentionDays.toLong() * 86_400_000L
        val notifIds = bundleDao.getNotificationIdsOlderThan(cutoffMillis, nowMillis, minUpdatedAtMillis)
        if (notifIds.isNotEmpty()) {
            bundleDao.deleteBundlesOlderThan(cutoffMillis, nowMillis, minUpdatedAtMillis)
        }
        return notifIds
    }

    private fun safeNotificationId(bundleId: String): Int =
        (abs(bundleId.hashCode() and 0x7FFFFFFF)).coerceAtLeast(1000)
}
