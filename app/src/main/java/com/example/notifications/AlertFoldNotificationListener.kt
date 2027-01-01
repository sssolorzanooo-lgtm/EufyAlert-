package com.example.notifications

import android.app.Notification
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.data.AlertBundlerRepository
import com.example.data.AlertFoldDatabase
import com.example.data.AlertUpdateMatcher
import com.example.data.AppRuleEntity
import com.example.data.BundleReasons
import com.example.data.BundleStatus
import com.example.data.CameraEventEntity
import com.example.data.DiagnosticLogger
import com.example.data.ImageUtils
import com.example.data.UserPreferencesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

private const val TAG = "EufyAlertListener"
private const val MIN_SNAPSHOT_EDGE_PX = 128
private const val POST_SETTLE_GRACE_MS = 150L
private const val PENDING_WAIT_POLL_MS = 500L
private const val PENDING_WAIT_MARGIN_MS = 2_000L

internal fun pendingSettleMaxWaitMs(settleSeconds: Int): Long =
    (settleSeconds.coerceIn(
        com.example.data.UserPreferences.MIN_THUMBNAIL_SETTLE_SECONDS,
        com.example.data.UserPreferences.MAX_THUMBNAIL_SETTLE_SECONDS
    ) * 1000L) + PENDING_WAIT_MARGIN_MS

internal fun pendingSettleMaxWaitLoops(
    settleSeconds: Int,
    pollMs: Long = PENDING_WAIT_POLL_MS
): Int {
    val safePoll = pollMs.coerceAtLeast(1L)
    val maxWaitMs = pendingSettleMaxWaitMs(settleSeconds)
    return ((maxWaitMs + safePoll - 1L) / safePoll).toInt().coerceAtLeast(1)
}

internal fun remainingSettleWaitMs(
    settleStartedAtMillis: Long,
    settleSeconds: Int,
    nowMillis: Long
): Long {
    val deadlineMillis = settleStartedAtMillis + (settleSeconds.coerceIn(
        com.example.data.UserPreferences.MIN_THUMBNAIL_SETTLE_SECONDS,
        com.example.data.UserPreferences.MAX_THUMBNAIL_SETTLE_SECONDS
    ) * 1000L)
    return (deadlineMillis - nowMillis).coerceAtLeast(0L)
}

/**
 * Builds a map of sourceKey -> latest known Android StatusBarNotification.postTime for dismissal.
 * Events with blank sourceKeys are ignored; unknown postTimes remain 0L and will never be cancelled.
 */
internal fun buildDismissTargets(events: List<CameraEventEntity>): Map<String, Long> {
    val targets = LinkedHashMap<String, Long>()
    events.forEach { ev ->
        if (ev.sourceKey.isBlank()) return@forEach
        val existing = targets[ev.sourceKey]
        if (existing == null || ev.lastPostTimeMillis > existing) {
            targets[ev.sourceKey] = ev.lastPostTimeMillis
        }
    }
    return targets
}

/**
 * Strict safety guard for cancelling an original notification after bundling.
 * Returns true ONLY when no newer capture is pending on the key, both postTimes are known (> 0),
 * and the active notification's postTime matches the exact captured postTime.
 * If anything is missing or uncertain, returns false so we never cancel a reused alarm/alert.
 */
internal fun shouldDismissActiveNotification(
    activePostTime: Long?,
    capturedPostTime: Long,
    hasPendingCaptureForKey: Boolean
): Boolean {
    if (hasPendingCaptureForKey) return false
    if (activePostTime == null || activePostTime <= 0L) return false
    if (capturedPostTime <= 0L) return false
    return activePostTime == capturedPostTime
}

internal fun shouldLogRemoval(isOwnPackage: Boolean, isBundledApp: Boolean): Boolean =
    isOwnPackage || isBundledApp

internal fun shouldInspectStatusBarNotification(
    sbn: StatusBarNotification?,
    ownPackageName: String
): Boolean {
    val statusBarNotif = sbn ?: return false
    val sourcePkg = statusBarNotif.packageName ?: return false
    if (sourcePkg == ownPackageName) return false
    val notification = statusBarNotif.notification ?: return false
    val flags = notification.flags
    if (statusBarNotif.isOngoing ||
        (flags and Notification.FLAG_ONGOING_EVENT) != 0 ||
        (flags and Notification.FLAG_FOREGROUND_SERVICE) != 0 ||
        (flags and Notification.FLAG_GROUP_SUMMARY) != 0
    ) {
        return false
    }
    return true
}

internal fun isOwnPackageSelfCancel(reason: Int): Boolean =
    reason == NotificationListenerService.REASON_APP_CANCEL ||
        reason == NotificationListenerService.REASON_APP_CANCEL_ALL

internal fun isUserDismissRemoval(reason: Int): Boolean =
    reason == NotificationListenerService.REASON_CANCEL ||
        reason == NotificationListenerService.REASON_CANCEL_ALL

internal fun isSystemOrOtherAppOwnRemoval(reason: Int): Boolean =
    reason >= 0 && !isOwnPackageSelfCancel(reason) && !isUserDismissRemoval(reason)

internal fun formatOwnRemovalLogMessage(notifId: Int, reason: Int): String {
    val reasonLabel = DiagnosticLogger.removalReasonName(reason)
    return if (isSystemOrOtherAppOwnRemoval(reason)) {
        "pkg=self notifId=$notifId reason=$reason ($reasonLabel) ${BundleReasons.removedBySystemOrOtherApp(reason)}"
    } else {
        "pkg=self notifId=$notifId reason=$reason ($reasonLabel)"
    }
}

internal enum class CapturePhase {
    SETTLING,
    CANCELLED,
    COMMITTING,
    DONE
}

/**
 * Atomic phase gate separating cancellable settle waits from uncancelled save/publish commits.
 */
internal class CaptureLifecycleState {
    private val phaseRef = AtomicReference(CapturePhase.SETTLING)

    val phase: CapturePhase
        get() = phaseRef.get()

    val isSettling: Boolean
        get() = phaseRef.get() == CapturePhase.SETTLING

    fun tryCancelSettle(): Boolean =
        phaseRef.compareAndSet(CapturePhase.SETTLING, CapturePhase.CANCELLED)

    fun tryBeginCommit(): Boolean =
        phaseRef.compareAndSet(CapturePhase.SETTLING, CapturePhase.COMMITTING)

    fun markDone() {
        phaseRef.set(CapturePhase.DONE)
    }
}

internal class PendingSlot<T>(
    val key: String,
    val payload: T,
    val receivedAtMillis: Long,
    val settleStartedAtMillis: Long = receivedAtMillis,
    @Volatile var settleWindowMs: Long = AlertUpdateMatcher.DEFAULT_UPDATE_WINDOW_MS,
    val state: CaptureLifecycleState = CaptureLifecycleState(),
    @Volatile var waitJob: Job? = null
)

/**
 * Coordinates per-key notification settle waits and commits so:
 * - Removing or superseding (same-alert update) during SETTLING abandons the old capture (never saved).
 * - Displacing a distinct alert during SETTLING saves the displaced alert once in an independent
 *   job that subsequent notifications on the same key cannot cancel.
 * - Transitioning SETTLING -> COMMITTING is atomic; once COMMITTING starts, saving/publishing runs
 *   uninterrupted to completion.
 */
internal class PendingCaptureCoordinator<T>(
    private val scope: CoroutineScope,
    private val isSameAlert: (previous: PendingSlot<T>, incoming: T) -> Boolean,
    private val mergeSameAlert: (previous: PendingSlot<T>, incoming: T) -> T,
    private val prepareAndWait: suspend (slot: PendingSlot<T>) -> Boolean,
    private val commitSlot: suspend (payload: T, pendingToRemove: PendingSlot<T>?) -> Unit,
    private val commitDisplaced: suspend (payload: T) -> Unit
) {
    private val swapLock = Any()
    private val pendingByKey = ConcurrentHashMap<String, PendingSlot<T>>()
    private val activeDisplacedCommits = ConcurrentHashMap.newKeySet<PendingSlot<T>>()

    fun hasKey(key: String): Boolean = pendingByKey.containsKey(key)

    fun anyActiveMatching(predicate: (PendingSlot<T>) -> Boolean): Boolean =
        pendingByKey.values.any { slot ->
            (slot.state.phase == CapturePhase.SETTLING || slot.state.phase == CapturePhase.COMMITTING) &&
                predicate(slot)
        } || activeDisplacedCommits.any(predicate)

    fun removeIfSame(key: String, slot: PendingSlot<T>) {
        synchronized(swapLock) {
            pendingByKey.computeIfPresent(key) { _, current ->
                if (current === slot) null else current
            }
        }
    }

    fun clearAll() {
        synchronized(swapLock) {
            pendingByKey.values.forEach { slot ->
                if (slot.state.tryCancelSettle()) {
                    slot.waitJob?.cancel()
                }
            }
            pendingByKey.clear()
        }
        activeDisplacedCommits.clear()
    }

    fun submit(key: String, incoming: T, nowMillis: Long): PendingSlot<T> {
        val previousToCancel: PendingSlot<T>?
        val displacedToFlush: PendingSlot<T>?
        val newSlot: PendingSlot<T>

        synchronized(swapLock) {
            val previous = pendingByKey.remove(key)
            if (previous != null && previous.state.tryCancelSettle()) {
                previousToCancel = previous
                val same = isSameAlert(previous, incoming)
                val effectivePayload = if (same) mergeSameAlert(previous, incoming) else incoming
                displacedToFlush = if (same) null else previous
                newSlot = PendingSlot(
                    key = key,
                    payload = effectivePayload,
                    receivedAtMillis = nowMillis,
                    settleStartedAtMillis = if (same) previous.settleStartedAtMillis else nowMillis,
                    settleWindowMs = if (same) previous.settleWindowMs else AlertUpdateMatcher.DEFAULT_UPDATE_WINDOW_MS
                )
            } else {
                // Either no previous capture or previous already transitioned to COMMITTING/DONE.
                previousToCancel = null
                displacedToFlush = null
                newSlot = PendingSlot(
                    key = key,
                    payload = incoming,
                    receivedAtMillis = nowMillis
                )
            }
            pendingByKey[key] = newSlot
        }

        // Wake the cancelled settle wait outside the lock.
        previousToCancel?.waitJob?.cancel()

        // Flush displaced distinct alert in its own independent job so later notifications can't cancel it.
        if (displacedToFlush != null) {
            activeDisplacedCommits.add(displacedToFlush)
            scope.launch {
                try {
                    commitDisplaced(displacedToFlush.payload)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    Log.e(TAG, "Error flushing displaced alert key=$key", e)
                } finally {
                    displacedToFlush.state.markDone()
                    activeDisplacedCommits.remove(displacedToFlush)
                }
            }
        }

        val waitJob = scope.launch {
            var handedOffToCommit = false
            try {
                val shouldCommit = prepareAndWait(newSlot)
                if (!shouldCommit) return@launch

                // Atomic SETTLING -> COMMITTING gate: if cancelled concurrently, abandon without saving.
                if (!newSlot.state.tryBeginCommit()) return@launch
                handedOffToCommit = true

                // Launch save/publish in a separate job so a racing waitJob.cancel() can never interrupt it.
                scope.launch {
                    try {
                        commitSlot(newSlot.payload, newSlot)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (e: Exception) {
                        Log.e(TAG, "Error committing alert key=$key", e)
                    } finally {
                        newSlot.state.markDone()
                        removeIfSame(key, newSlot)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.e(TAG, "Error handling notification key=$key", e)
            } finally {
                if (!handedOffToCommit) {
                    newSlot.state.tryCancelSettle()
                    removeIfSame(key, newSlot)
                }
            }
        }
        newSlot.waitJob = waitJob
        if (!newSlot.state.isSettling) {
            waitJob.cancel()
        }
        return newSlot
    }

    /**
     * Cancels a pending capture only if it is still SETTLING and passes [shouldCancel].
     * Returns true if abandoned during settling, false if absent, skipped, or already committing.
     */
    fun cancelIfSettling(key: String, shouldCancel: (PendingSlot<T>) -> Boolean = { true }): Boolean {
        val toCancel: PendingSlot<T> = synchronized(swapLock) {
            val current = pendingByKey[key] ?: return false
            if (!shouldCancel(current)) return false
            if (!current.state.tryCancelSettle()) return false
            pendingByKey.computeIfPresent(key) { _, slot ->
                if (slot === current) null else slot
            }
            current
        }
        toCancel.waitJob?.cancel()
        return true
    }
}

class AlertFoldNotificationListener : NotificationListenerService() {

    private data class CapturePayload(
        val notifKey: String,
        val sourcePkg: String,
        val extracted: ExtractedSnapshot,
        val postedAtMillis: Long,
        val rawPostTimeMillis: Long
    )

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val windowFinalizeJobs = ConcurrentHashMap<String, Job>()
    private val selfDismissedAtMillis = ConcurrentHashMap<String, Long>()
    private val bundleMutex = Mutex()
    private val postedBundleIds = ConcurrentHashMap.newKeySet<String>()

    private lateinit var repository: AlertBundlerRepository
    private lateinit var prefsRepository: UserPreferencesRepository
    private lateinit var notificationPublisher: LocalNotificationPublisher
    private lateinit var captureCoordinator: PendingCaptureCoordinator<CapturePayload>

    companion object {
        @Volatile
        private var instanceRef: WeakReference<AlertFoldNotificationListener>? = null

        @Volatile
        var isConnected: Boolean = false
            private set

        /**
         * Safely dismisses the specified original notification keys if the listener is connected
         * and each active notification's postTime still matches the captured postTime.
         * Called only after a bundled summary notification has been successfully posted.
         */
        fun dismissOriginalsIfConnected(targets: Map<String, Long>) {
            val service = instanceRef?.get() ?: return
            val validTargets = targets.filterKeys { it.isNotBlank() }
            if (validTargets.isEmpty()) return
            service.serviceScope.launch {
                service.dismissSourceKeys(validTargets)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instanceRef = WeakReference(this)
        val db = AlertFoldDatabase.getInstance(applicationContext)
        repository = AlertBundlerRepository(db)
        prefsRepository = UserPreferencesRepository(applicationContext)
        notificationPublisher = LocalNotificationPublisher(applicationContext)
        captureCoordinator = PendingCaptureCoordinator(
            scope = serviceScope,
            isSameAlert = { previous, incoming ->
                AlertUpdateMatcher.isSameAlert(
                    existingTitle = previous.payload.extracted.title,
                    existingCaption = previous.payload.extracted.caption,
                    existingTimestampMillis = previous.payload.postedAtMillis,
                    existingHasImage = previous.payload.extracted.hasSnapshotImage,
                    incomingTitle = incoming.extracted.title,
                    incomingCaption = incoming.extracted.caption,
                    incomingTimestampMillis = incoming.postedAtMillis,
                    incomingHasImage = incoming.extracted.hasSnapshotImage,
                    updateWindowMs = previous.settleWindowMs
                )
            },
            mergeSameAlert = { previous, incoming ->
                val prevExt = previous.payload.extracted
                val incExt = incoming.extracted
                incoming.copy(
                    extracted = incExt.copy(
                        title = incExt.title.ifBlank { prevExt.title },
                        caption = incExt.caption.ifBlank { prevExt.caption },
                        searchText = listOf(prevExt.searchText, incExt.searchText)
                            .filter { it.isNotBlank() }
                            .distinct()
                            .joinToString(" "),
                        bitmap = if (incExt.hasSnapshotImage) {
                            incExt.bitmap
                        } else {
                            incExt.bitmap ?: prevExt.bitmap
                        },
                        hasSnapshotImage = incExt.hasSnapshotImage || prevExt.hasSnapshotImage,
                        contentIntent = incExt.contentIntent ?: prevExt.contentIntent
                    ),
                    // Keep the larger postTime so a slower, older delivery can't overwrite a newer one.
                    rawPostTimeMillis = maxOf(previous.payload.rawPostTimeMillis, incoming.rawPostTimeMillis)
                )
            },
            prepareAndWait = { slot -> prepareAndWaitForSettle(slot) },
            commitSlot = { payload, pendingToRemove -> commitCapturedPayload(payload, pendingToRemove) },
            commitDisplaced = { payload -> flushDisplacedPayload(payload) }
        )
        serviceScope.launch {
            val cleared = prefsRepository.preferences.first().devicesClearedByUser
            repository.ensureSeeded(skipDefaultDevices = cleared)
            rescheduleOpenBundles()
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instanceRef = WeakReference(this)
        isConnected = true
        serviceScope.launch {
            val cleared = prefsRepository.preferences.first().devicesClearedByUser
            repository.ensureSeeded(skipDefaultDevices = cleared)
            rescheduleOpenBundles()
            processMissedActiveNotifications()
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        isConnected = false
        if (instanceRef?.get() === this) {
            instanceRef = null
        }
        val rebound = NotificationAccessHelper.requestListenerRebind(applicationContext)
        DiagnosticLogger.log(applicationContext, "REBIND", "source=disconnected requested=$rebound")
    }

    override fun onDestroy() {
        isConnected = false
        if (instanceRef?.get() === this) {
            instanceRef = null
        }
        if (::captureCoordinator.isInitialized) {
            captureCoordinator.clearAll()
        }
        windowFinalizeJobs.values.forEach { it.cancel() }
        windowFinalizeJobs.clear()
        selfDismissedAtMillis.clear()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (!shouldInspectStatusBarNotification(sbn, applicationContext.packageName)) return
        val statusBarNotif = sbn ?: return
        val sourcePkg = statusBarNotif.packageName ?: return

        val notifKey = statusBarNotif.key
        val nowMillis = System.currentTimeMillis()
        val rawPostTimeMillis = statusBarNotif.postTime.takeIf { it > 0L } ?: 0L
        val postedAtMillis = rawPostTimeMillis.takeIf { it > 0L } ?: nowMillis
        val extracted = extractNotificationSnapshot(statusBarNotif)

        captureCoordinator.submit(
            key = notifKey,
            incoming = CapturePayload(
                notifKey = notifKey,
                sourcePkg = sourcePkg,
                extracted = extracted,
                postedAtMillis = postedAtMillis,
                rawPostTimeMillis = rawPostTimeMillis
            ),
            nowMillis = nowMillis
        )
    }

    internal suspend fun processMissedActiveNotifications(
        activeOverride: Array<StatusBarNotification>? = null
    ): Int {
        val activeList = activeOverride ?: runCatching { activeNotifications }.getOrNull() ?: return 0
        if (activeList.isEmpty()) return 0

        val sorted = activeList
            .filter { shouldInspectStatusBarNotification(it, applicationContext.packageName) }
            .sortedBy { it.postTime }
        if (sorted.isEmpty()) return 0

        val prefs = prefsRepository.preferences.first()
        val sameAlertWindowMs = AlertUpdateMatcher.updateWindowForSettle(prefs.thumbnailSettleSeconds)
        var capturedCount = 0

        for (sbn in sorted) {
            val notifKey = sbn.key ?: continue
            if (::captureCoordinator.isInitialized && captureCoordinator.hasKey(notifKey)) continue
            val sourcePkg = sbn.packageName ?: continue
            val rule = repository.getEnabledRuleForPackage(sourcePkg) ?: continue
            val extracted = extractNotificationSnapshot(sbn)
            val rawPostTimeMillis = sbn.postTime.takeIf { it > 0L } ?: 0L
            val postedAtMillis = rawPostTimeMillis.takeIf { it > 0L } ?: System.currentTimeMillis()

            if (EufyNotificationFilter.isEufyRule(rule, sourcePkg)) {
                val priorities = repository.cameraPriorities.first()
                val shouldCapture = EufyNotificationFilter.shouldBundle(
                    title = extracted.title,
                    caption = extracted.caption,
                    searchText = extracted.searchText,
                    orderedPriorities = priorities,
                    triggerWords = prefs.bundleTriggerWords
                )
                if (!shouldCapture) continue
            }

            val alreadyRecorded = bundleMutex.withLock {
                repository.isEventAlreadyRecorded(
                    sourceKey = notifKey,
                    rawPostTimeMillis = rawPostTimeMillis,
                    title = extracted.title,
                    caption = extracted.caption,
                    postedAtMillis = postedAtMillis,
                    hasImage = extracted.hasSnapshotImage,
                    sameAlertWindowMs = sameAlertWindowMs
                )
            }
            if (alreadyRecorded) continue

            captureAndScheduleWindow(
                rule = rule,
                sourceKey = notifKey,
                sourcePkg = sourcePkg,
                title = extracted.title,
                caption = extracted.caption,
                searchText = extracted.searchText,
                bitmap = extracted.bitmap,
                contentIntent = extracted.contentIntent,
                postedAtMillis = postedAtMillis,
                rawPostTimeMillis = rawPostTimeMillis,
                sameAlertWindowMs = sameAlertWindowMs,
                pendingToRemove = null,
                isFromMissedScan = true
            )
            capturedCount++
        }

        if (capturedCount > 0) {
            DiagnosticLogger.log(
                applicationContext,
                "REBIND",
                "missed_processed=$capturedCount"
            )
        }
        return capturedCount
    }

    private suspend fun prepareAndWaitForSettle(slot: PendingSlot<CapturePayload>): Boolean {
        val payload = slot.payload
        val rule = repository.getEnabledRuleForPackage(payload.sourcePkg) ?: return false
        val prefs = prefsRepository.preferences.first()
        val sameAlertWindowMs = AlertUpdateMatcher.updateWindowForSettle(prefs.thumbnailSettleSeconds)

        // For real Eufy notifications, decide BEFORE settling, capturing, bundling, or dismissing.
        if (EufyNotificationFilter.isEufyRule(rule, payload.sourcePkg)) {
            val priorities = repository.cameraPriorities.first()
            val shouldCapture = EufyNotificationFilter.shouldBundle(
                title = payload.extracted.title,
                caption = payload.extracted.caption,
                searchText = payload.extracted.searchText,
                orderedPriorities = priorities,
                triggerWords = prefs.bundleTriggerWords
            )
            if (!shouldCapture) {
                Log.i(
                    TAG,
                    "Leaving Eufy notification untouched key=${payload.notifKey} title=\"${payload.extracted.title}\""
                )
                return false
            }
        }

        // Refresh settle window based on user's preference for subsequent updates on this slot.
        slot.settleWindowMs = sameAlertWindowMs

        // If a rich snapshot image hasn't arrived yet, wait up to thumbnailSettleSeconds
        // from the original alert's settle start time (same-alert updates without a picture
        // keep the original deadline). If an update with a picture arrives sooner, submit cancels this wait.
        if (!payload.extracted.hasSnapshotImage) {
            val waitMs = remainingSettleWaitMs(
                settleStartedAtMillis = slot.settleStartedAtMillis,
                settleSeconds = prefs.thumbnailSettleSeconds,
                nowMillis = System.currentTimeMillis()
            )
            if (waitMs > 0L) {
                delay(waitMs)
            }
        }
        return true
    }

    private suspend fun flushDisplacedPayload(payload: CapturePayload) {
        val rule = repository.getEnabledRuleForPackage(payload.sourcePkg) ?: return
        val prefs = prefsRepository.preferences.first()
        val sameAlertWindowMs = AlertUpdateMatcher.updateWindowForSettle(prefs.thumbnailSettleSeconds)
        val shouldCaptureDisplaced = if (EufyNotificationFilter.isEufyRule(rule, payload.sourcePkg)) {
            val priorities = repository.cameraPriorities.first()
            EufyNotificationFilter.shouldBundle(
                title = payload.extracted.title,
                caption = payload.extracted.caption,
                searchText = payload.extracted.searchText,
                orderedPriorities = priorities,
                triggerWords = prefs.bundleTriggerWords
            )
        } else {
            true
        }
        if (!shouldCaptureDisplaced) {
            Log.i(
                TAG,
                "Leaving displaced Eufy notification untouched key=${payload.notifKey} title=\"${payload.extracted.title}\""
            )
            return
        }
        Log.i(
            TAG,
            "Distinct alert reused key=${payload.notifKey}; flushing displaced alert title=\"${payload.extracted.title}\""
        )
        captureAndScheduleWindow(
            rule = rule,
            sourceKey = payload.notifKey,
            sourcePkg = payload.sourcePkg,
            title = payload.extracted.title,
            caption = payload.extracted.caption,
            searchText = payload.extracted.searchText,
            bitmap = payload.extracted.bitmap,
            contentIntent = payload.extracted.contentIntent,
            postedAtMillis = payload.postedAtMillis,
            rawPostTimeMillis = payload.rawPostTimeMillis,
            sameAlertWindowMs = sameAlertWindowMs,
            pendingToRemove = null
        )
    }

    private suspend fun commitCapturedPayload(
        payload: CapturePayload,
        pendingToRemove: PendingSlot<CapturePayload>?
    ) {
        val rule = repository.getEnabledRuleForPackage(payload.sourcePkg) ?: return
        val prefs = prefsRepository.preferences.first()
        val sameAlertWindowMs = AlertUpdateMatcher.updateWindowForSettle(prefs.thumbnailSettleSeconds)
        captureAndScheduleWindow(
            rule = rule,
            sourceKey = payload.notifKey,
            sourcePkg = payload.sourcePkg,
            title = payload.extracted.title,
            caption = payload.extracted.caption,
            searchText = payload.extracted.searchText,
            bitmap = payload.extracted.bitmap,
            contentIntent = payload.extracted.contentIntent,
            postedAtMillis = payload.postedAtMillis,
            rawPostTimeMillis = payload.rawPostTimeMillis,
            sameAlertWindowMs = sameAlertWindowMs,
            pendingToRemove = pendingToRemove
        )
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        handleNotificationRemoved(sbn, reason = -1)
    }

    override fun onNotificationRemoved(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
        reason: Int
    ) {
        handleNotificationRemoved(sbn, reason = reason)
    }

    private fun handleNotificationRemoved(sbn: StatusBarNotification?, reason: Int) {
        val statusBarNotif = sbn ?: return
        val key = statusBarNotif.key
        val sourcePkg = statusBarNotif.packageName
        val removedAtMillis = System.currentTimeMillis()
        val isOwnPackage = sourcePkg == applicationContext.packageName

        if (isOwnPackage) {
            val notifId = statusBarNotif.id
            DiagnosticLogger.log(
                applicationContext,
                "REMOVAL",
                formatOwnRemovalLogMessage(notifId = notifId, reason = reason),
                timestampMillis = removedAtMillis
            )
            if (reason < 0 || isOwnPackageSelfCancel(reason)) {
                return
            }
            if (isUserDismissRemoval(reason)) {
                val swipeReason = if (reason == REASON_CANCEL_ALL) {
                    BundleReasons.CLEARED_ALL
                } else {
                    BundleReasons.SWIPED_AWAY
                }
                serviceScope.launch {
                    val swipedIds = bundleMutex.withLock {
                        repository.markBundleSwipedByNotificationId(
                            notificationId = notifId,
                            reason = swipeReason,
                            reasonAtMillis = removedAtMillis
                        )
                    }
                    swipedIds.forEach { id ->
                        postedBundleIds.remove(id)
                        RingingExpiryScheduler.cancel(applicationContext, id)
                    }
                    Log.i(TAG, "User dismissed summary notifId=$notifId (reason=$reason, label=$swipeReason); kept windows open for bundles=$swipedIds.")
                }
            } else {
                // Removed by system or another app (including REASON_LISTENER_CANCEL=10 and
                // REASON_LISTENER_CANCEL_ALL=11, since EufyAlert only cancels other apps' alerts):
                // record reason and time (even with diagnostic logging off) without changing windows or swiped state.
                serviceScope.launch {
                    val affectedIds = bundleMutex.withLock {
                        repository.recordSystemRemovalReasonByNotificationId(
                            notificationId = notifId,
                            reasonCode = reason,
                            reasonAtMillis = removedAtMillis
                        )
                    }
                    Log.i(TAG, "Summary notifId=$notifId removed by system/other app (reason=$reason); recorded on bundles=$affectedIds.")
                }
            }
            return
        }

        // For other apps, log removals ONLY for apps EufyAlert bundles (checked off the main thread).
        if (DiagnosticLogger.isEnabled(applicationContext)) {
            serviceScope.launch {
                val isBundledApp = repository.getEnabledRuleForPackage(sourcePkg) != null
                if (shouldLogRemoval(isOwnPackage = false, isBundledApp = isBundledApp)) {
                    DiagnosticLogger.log(
                        applicationContext,
                        "REMOVAL",
                        "pkg=bundled reason=$reason (${DiagnosticLogger.removalReasonName(reason)})",
                        timestampMillis = removedAtMillis
                    )
                }
            }
        }

        // Ignore removals triggered by our own listener cancelNotification() calls.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            (reason == REASON_LISTENER_CANCEL || reason == REASON_LISTENER_CANCEL_ALL)
        ) {
            return
        }

        captureCoordinator.cancelIfSettling(key) { pending ->
            val dismissedAt = selfDismissedAtMillis[key]
            val isSelfDismissRace = dismissedAt != null &&
                System.currentTimeMillis() - dismissedAt < 2_500L &&
                pending.receivedAtMillis >= dismissedAt - 500L
            !isSelfDismissRace
        }
    }

    private suspend fun captureAndScheduleWindow(
        rule: AppRuleEntity,
        sourceKey: String,
        sourcePkg: String,
        title: String,
        caption: String,
        searchText: String,
        bitmap: Bitmap?,
        contentIntent: android.app.PendingIntent?,
        postedAtMillis: Long,
        rawPostTimeMillis: Long,
        sameAlertWindowMs: Long = AlertUpdateMatcher.DEFAULT_UPDATE_WINDOW_MS,
        pendingToRemove: PendingSlot<CapturePayload>? = null,
        isFromMissedScan: Boolean = false
    ) {
        val savedImageRef = if (bitmap != null) {
            ImageUtils.savePrivateThumbnail(applicationContext, bitmap).orEmpty()
        } else {
            ""
        }

        val prefs = prefsRepository.preferences.first()
        val captureResult = bundleMutex.withLock {
            val result = repository.recordLiveNotification(
                rule = rule,
                sourceKey = sourceKey,
                title = title,
                caption = caption,
                searchText = searchText,
                imageRef = savedImageRef,
                postedAtMillis = postedAtMillis,
                sameAlertWindowMs = sameAlertWindowMs,
                continueWindowSeconds = prefs.continueBundleWindowSeconds,
                lastPostTimeMillis = rawPostTimeMillis,
                isFromMissedScan = isFromMissedScan,
                preferFacesForCover = prefs.preferFacesForCover
            )
            // Link the copied PendingIntent to the exact Room event ID returned (never via
            // sourceKey lookup, which can collide when an app reuses its notification ID).
            EventActionVault.bindToEventId(
                eventId = result.eventId,
                sourceKey = sourceKey,
                contentIntent = contentIntent,
                packageName = sourcePkg
            )
            result
        }
        val updatedBundle = captureResult.bundle

        // Remove ONLY this exact settled capture from pendingByKey before dismissing
        // originals so its own original notification can be cleared without ever removing
        // a newer capture that reused the same notification key.
        if (pendingToRemove != null) {
            captureCoordinator.removeIfSame(sourceKey, pendingToRemove)
        }

        if (captureResult.newBundleReason.isNotBlank()) {
            DiagnosticLogger.log(
                applicationContext,
                "NEW_BUNDLE",
                "bundle=${updatedBundle.bundle.id} ${captureResult.newBundleReason}"
            )
        }

        Log.i(
            TAG,
            "Captured alert eventId=${captureResult.eventId} isUpdate=${captureResult.isUpdate} extended=${captureResult.wasExtended} swiped=${captureResult.isSwiped} unswiped=${captureResult.unswipedByNewAlert} missedScan=$isFromMissedScan key=$sourceKey bundle=${updatedBundle.bundle.id} count=${updatedBundle.events.size} windowEnds=${updatedBundle.bundle.windowEndsAtMillis} extendUntil=${updatedBundle.bundle.extendUntilMillis}"
        )

        // Publish/update the summarized notification IMMEDIATELY once minEventsToBundle (default 2+)
        // alerts have settled in this bundle, and only dismiss original notifications AFTER the
        // summary notification is confirmed posted to the drawer.
        // Only the first post of a bundle or a genuinely new alert reposting a swiped bundle may
        // pop up or sound; all other updates stay silent. During missed-alert scans, swiped
        // bundles are never unswiped or reposted.
        val shouldRepostLoud = captureResult.unswipedByNewAlert
        val alreadyPosted = updatedBundle.bundle.hasPostedNotification
        if (!updatedBundle.bundle.isSwiped || shouldRepostLoud) {
            maybePublishAndDismiss(
                bundleId = updatedBundle.bundle.id,
                forceSilentUpdate = (alreadyPosted && !shouldRepostLoud) || isFromMissedScan,
                forceLoudAlert = shouldRepostLoud
            )
        }

        // Only schedule initial window finalization while the bundle is still COLLECTING.
        if (updatedBundle.bundle.status == BundleStatus.COLLECTING) {
            ensureWindowFinalizerScheduled(
                bundleId = updatedBundle.bundle.id,
                sourcePkg = sourcePkg,
                windowEndsAtMillis = updatedBundle.bundle.windowEndsAtMillis
            )
        } else if (updatedBundle.bundle.status == BundleStatus.READY) {
            RingingExpiryScheduler.scheduleOrUpdate(applicationContext, updatedBundle)
        }

        // Scan the full saved picture off the main thread AFTER posting so the notification
        // is never delayed. Updates the cover silently only if still showing.
        if (savedImageRef.isNotBlank() && prefs.preferFacesForCover) {
            serviceScope.launch(Dispatchers.IO) {
                scanAndUpdateCoverAsync(
                    eventId = captureResult.eventId,
                    imageRef = savedImageRef
                )
            }
        }
    }

    internal suspend fun scanAndUpdateCoverAsync(
        eventId: String,
        imageRef: String
    ): Boolean {
        return try {
            val scanResult = com.example.data.FaceDetectorProvider.engine.scanImageRef(
                applicationContext,
                imageRef
            )
            val prefs = prefsRepository.preferences.first()
            val outcome = bundleMutex.withLock {
                repository.recordFaceScanResult(
                    eventId = eventId,
                    scanResult = scanResult,
                    preferFacesForCover = prefs.preferFacesForCover
                )
            } ?: return false
            if (!outcome.coverChanged || outcome.bundle.bundle.isSwiped || outcome.bundle.bundle.isManualCover) {
                return false
            }
            notificationPublisher.updateBundleCoverSilentlyIfActive(
                item = outcome.bundle,
                ringerIconKey = prefs.ringerIconKey,
                maxOtherRows = prefs.maxShadeExtraRows,
                showOverflowLink = prefs.showNotifOverflowLink,
                compactGridLargeBundles = prefs.compactGridLargeBundles
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            Log.w(TAG, "Async face scan failed for eventId=$eventId; keeping current cover", e)
            false
        }
    }

    private suspend fun rescheduleOpenBundles() {
        runCatching {
            prefsRepository.ensureAutoDeleteDefaultMigrated(
                hasExistingBundles = repository.hasAnyBundles()
            )
            val prefs = prefsRepository.preferences.first()
            val removedIds = repository.pruneOldBundles(
                retentionDays = prefs.autoDeleteDays,
                minUpdatedAtMillis = prefs.autoDeleteProtectedBeforeMillis
            )
            if (removedIds.isNotEmpty()) {
                removedIds.forEach { notificationPublisher.cancelBundleNotification(it) }
                ImageUtils.pruneUnusedThumbnails(applicationContext, repository.getAllReferencedImageRefs())
                EventActionVault.pruneTo(repository.getAllEventIds(), repository.getAllSourceKeys())
                Log.i(TAG, "Auto-deleted ${removedIds.size} expired bundle(s) (retention=${prefs.autoDeleteDays}d).")
            }
        }
        val openBundles = runCatching { repository.getCollectingBundlesSnapshot() }.getOrDefault(emptyList())
        openBundles.forEach { item ->
            // Service restart reposts must always be silent (and swiped bundles never repost).
            if (!item.bundle.isSwiped) {
                maybePublishAndDismiss(item.bundle.id, forceSilentUpdate = true)
            }
            ensureWindowFinalizerScheduled(
                bundleId = item.bundle.id,
                sourcePkg = item.bundle.packageName,
                windowEndsAtMillis = item.bundle.windowEndsAtMillis
            )
        }
        RingingExpiryScheduler.rescheduleAll(applicationContext)
    }

    private fun ensureWindowFinalizerScheduled(
        bundleId: String,
        sourcePkg: String,
        windowEndsAtMillis: Long
    ) {
        if (windowFinalizeJobs[bundleId]?.isActive == true) return

        val job = serviceScope.launch {
            try {
                val delayMs = (windowEndsAtMillis - System.currentTimeMillis()).coerceAtLeast(0L)
                if (delayMs > 0L) {
                    delay(delayMs)
                }

                // Wait for any alert from this app that is currently finishing its thumbnail settle,
                // using the configured thumbnail settle duration plus a small margin.
                val settleSeconds = runCatching {
                    prefsRepository.preferences.first().thumbnailSettleSeconds
                }.getOrDefault(5)
                val maxWaitLoops = pendingSettleMaxWaitLoops(settleSeconds)
                var loops = 0
                while (loops < maxWaitLoops && hasPendingSettleForPackage(sourcePkg)) {
                    delay(PENDING_WAIT_POLL_MS)
                    loops++
                }

                finalizeBundleAndNotify(bundleId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.e(TAG, "Error finalizing bundle=$bundleId", e)
            } finally {
                windowFinalizeJobs.remove(bundleId)
            }
        }
        windowFinalizeJobs[bundleId] = job
    }

    private fun hasPendingSettleForPackage(packageName: String): Boolean {
        return captureCoordinator.anyActiveMatching { slot ->
            slot.payload.sourcePkg.equals(packageName, ignoreCase = true)
        }
    }

    private suspend fun maybePublishAndDismiss(
        bundleId: String,
        forceSilentUpdate: Boolean = false,
        forceLoudAlert: Boolean = false
    ) {
        val current = bundleMutex.withLock {
            repository.getBundleWithEvents(bundleId)
        } ?: return
        if (current.bundle.status == BundleStatus.DISMISSED) return
        if (current.bundle.isSwiped && !forceLoudAlert) {
            Log.i(TAG, "Bundle $bundleId is swiped away; suppressing repost.")
            return
        }
        val rule = repository.getRule(current.bundle.ruleId)
        val prefs = prefsRepository.preferences.first()
        val minNeeded = rule?.minEventsToBundle?.coerceAtLeast(1) ?: 2
        val autoNotifyRule = rule?.autoNotify ?: true

        val shouldPostSummary = autoNotifyRule &&
            prefs.autoNotifyEnabled &&
            current.events.size >= minNeeded

        if (!shouldPostSummary) {
            Log.i(
                TAG,
                "Bundle $bundleId has ${current.events.size} alert(s) (needs $minNeeded, autoNotifyRule=$autoNotifyRule, global=${prefs.autoNotifyEnabled}); keeping original notification(s) visible."
            )
            return
        }

        val isUpdate = if (forceLoudAlert) {
            postedBundleIds.add(bundleId)
            false
        } else {
            !postedBundleIds.add(bundleId) || forceSilentUpdate || current.bundle.hasPostedNotification
        }
        val posted = notificationPublisher.publishBundleNotification(
            item = current,
            silentUpdate = isUpdate,
            maxOtherRows = prefs.maxShadeExtraRows,
            showOverflowLink = prefs.showNotifOverflowLink,
            compactGridLargeBundles = prefs.compactGridLargeBundles,
            ringerIconKey = prefs.ringerIconKey
        )
        if (!posted) {
            if (!isUpdate) postedBundleIds.remove(bundleId)
            Log.w(
                TAG,
                "Bundle $bundleId summary was NOT posted (${notificationPublisher.getBlockReason() ?: "unknown"}); keeping original notification(s) visible."
            )
            return
        }
        if (!current.bundle.hasPostedNotification ||
            BundleReasons.isRemovedBySystem(current.bundle.statusReason)
        ) {
            bundleMutex.withLock {
                repository.markBundlePosted(bundleId)
            }
        }

        if (prefs.autoDismissOriginals) {
            // Brief grace pause so the summary notification is firmly in the shade before clearing originals.
            delay(POST_SETTLE_GRACE_MS)
            val targets = buildDismissTargets(current.events)
            dismissSourceKeys(targets)
        }
    }

    private suspend fun finalizeBundleAndNotify(bundleId: String) {
        val prefs = prefsRepository.preferences.first()
        val finalized = bundleMutex.withLock {
            val current = repository.getBundleWithEvents(bundleId) ?: return@withLock null
            // Skip if user already manually folded or dismissed this bundle.
            if (current.bundle.status != BundleStatus.COLLECTING) return@withLock null
            repository.finalizeBundle(
                bundleId = bundleId,
                continueWindowSeconds = prefs.continueBundleWindowSeconds,
                preferFacesForCover = prefs.preferFacesForCover
            )
        } ?: return

        if (!finalized.bundle.isSwiped) {
            maybePublishAndDismiss(
                bundleId = finalized.bundle.id,
                forceSilentUpdate = finalized.bundle.hasPostedNotification
            )
            RingingExpiryScheduler.scheduleOrUpdate(applicationContext, finalized)
        }
        postedBundleIds.remove(bundleId)
    }

    private fun dismissSourceKeys(targets: Map<String, Long>) {
        if (targets.isEmpty()) return
        val activePostTimes = runCatching {
            activeNotifications?.associate { it.key to it.postTime }
        }.onFailure { err ->
            Log.w(TAG, "Could not inspect active notifications; skipping dismiss for safety.", err)
        }.getOrNull() ?: run {
            Log.i(TAG, "Active notifications unavailable; skipping dismiss for safety.")
            return
        }

        val now = System.currentTimeMillis()
        targets.forEach { (key, capturedPostTime) ->
            val shouldDismiss = shouldDismissActiveNotification(
                activePostTime = activePostTimes[key],
                capturedPostTime = capturedPostTime,
                hasPendingCaptureForKey = captureCoordinator.hasKey(key)
            )
            if (!shouldDismiss) {
                Log.i(
                    TAG,
                    "Skipping dismiss for key=$key (activePostTime=${activePostTimes[key]}, capturedPostTime=$capturedPostTime, pending=${captureCoordinator.hasKey(key)})."
                )
                return@forEach
            }
            selfDismissedAtMillis[key] = now
            runCatching {
                cancelNotification(key)
                DiagnosticLogger.log(applicationContext, "CANCEL", "source=original_alert")
            }.onFailure { err ->
                Log.w(TAG, "Could not dismiss original notification key=$key", err)
            }
        }
    }

    private data class ExtractedSnapshot(
        val title: String,
        val caption: String,
        val searchText: String,
        val bitmap: Bitmap?,
        val hasSnapshotImage: Boolean,
        val contentIntent: android.app.PendingIntent?
    )

    private fun extractNotificationSnapshot(sbn: StatusBarNotification): ExtractedSnapshot {
        val notification = sbn.notification
        val extras = notification.extras
        val contentIntent = notification.contentIntent

        val title = listOfNotNull(
            extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            extras?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString(),
            extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
        )
            .map { com.example.data.CameraPriorityMatcher.stripAnkerEufy(it) }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()

        val caption = listOfNotNull(
            extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
            extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            extras?.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString()
        )
            .map { com.example.data.CameraPriorityMatcher.stripAnkerEufy(it) }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()

        val allTextParts = buildList {
            extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.let(::add)
            extras?.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString()?.let(::add)
            extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.let(::add)
            extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.let(::add)
            extras?.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.let(::add)
            extras?.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString()?.let(::add)
            extras?.getCharSequence(Notification.EXTRA_INFO_TEXT)?.toString()?.let(::add)
            extras?.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.let(::add)
            extras?.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { line ->
                line?.toString()?.let(::add)
            }
            notification.tickerText?.toString()?.let(::add)
        }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(" ")

        // 1. Prefer full BigPicture bitmap (EXTRA_PICTURE / EXTRA_PICTURE_ICON).
        val bigPicture = extractBigPictureBitmap(notification)
        if (bigPicture != null) {
            return ExtractedSnapshot(
                title = title,
                caption = caption,
                searchText = allTextParts,
                bitmap = bigPicture,
                hasSnapshotImage = true,
                contentIntent = contentIntent
            )
        }

        // 2. Check MessagingStyle image attachment URI.
        val messageBitmap = extractMessagingImageBitmap(notification)
        if (messageBitmap != null) {
            return ExtractedSnapshot(
                title = title,
                caption = caption,
                searchText = allTextParts,
                bitmap = messageBitmap,
                hasSnapshotImage = true,
                contentIntent = contentIntent
            )
        }

        // 3. Fall back to large icon; consider it a true snapshot only when it's high-resolution.
        val largeBitmap = extractLargeIconBitmap(notification)
        val looksLikeSnapshot = largeBitmap != null &&
            maxOf(largeBitmap.width, largeBitmap.height) >= MIN_SNAPSHOT_EDGE_PX

        return ExtractedSnapshot(
            title = title,
            caption = caption,
            searchText = allTextParts,
            bitmap = largeBitmap,
            hasSnapshotImage = looksLikeSnapshot,
            contentIntent = contentIntent
        )
    }

    @Suppress("DEPRECATION")
    private fun extractBigPictureBitmap(notification: Notification): Bitmap? {
        val extras = notification.extras ?: return null
        val directBitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelable(Notification.EXTRA_PICTURE, Bitmap::class.java)
        } else {
            extras.getParcelable(Notification.EXTRA_PICTURE) as? Bitmap
        }
        if (directBitmap != null && !directBitmap.isRecycled) return directBitmap

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val pictureIcon = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getParcelable(Notification.EXTRA_PICTURE_ICON, Icon::class.java)
            } else {
                extras.getParcelable(Notification.EXTRA_PICTURE_ICON) as? Icon
            }
            val loaded = iconToBitmap(pictureIcon)
            if (loaded != null) return loaded
        }
        return null
    }

    private fun extractMessagingImageBitmap(notification: Notification): Bitmap? {
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
            ?: return null
        val uri: Uri = style.messages
            .asReversed()
            .firstOrNull { it.dataMimeType?.startsWith("image/") == true && it.dataUri != null }
            ?.dataUri ?: return null

        return runCatching {
            contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            }
        }.getOrNull()
    }

    @Suppress("DEPRECATION")
    private fun extractLargeIconBitmap(notification: Notification): Bitmap? {
        val extras = notification.extras
        val bigLargeIcon = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras?.getParcelable(Notification.EXTRA_LARGE_ICON_BIG, Bitmap::class.java)
        } else {
            extras?.getParcelable(Notification.EXTRA_LARGE_ICON_BIG) as? Bitmap
        }
        if (bigLargeIcon != null && !bigLargeIcon.isRecycled) return bigLargeIcon

        return iconToBitmap(notification.getLargeIcon())
            ?: (extras?.getParcelable(Notification.EXTRA_LARGE_ICON) as? Bitmap)
                ?.takeIf { !it.isRecycled }
    }

    private fun iconToBitmap(icon: Icon?): Bitmap? {
        icon ?: return null
        return runCatching {
            val drawable = icon.loadDrawable(applicationContext) ?: return null
            if (drawable is BitmapDrawable && drawable.bitmap != null && !drawable.bitmap.isRecycled) {
                drawable.bitmap
            } else {
                val w = drawable.intrinsicWidth.coerceAtLeast(1)
                val h = drawable.intrinsicHeight.coerceAtLeast(1)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val canvas = android.graphics.Canvas(bmp)
                drawable.setBounds(0, 0, canvas.width, canvas.height)
                drawable.draw(canvas)
                bmp
            }
        }.getOrNull()
    }
}
