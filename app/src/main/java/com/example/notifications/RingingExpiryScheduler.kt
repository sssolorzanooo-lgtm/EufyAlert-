package com.example.notifications

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.example.data.AlertBundlerRepository
import com.example.data.AlertFoldDatabase
import com.example.data.BundleStatus
import com.example.data.BundleWithEvents
import com.example.data.DiagnosticLogger
import com.example.data.UserPreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val TAG = "RingingExpiryScheduler"

/**
 * Schedules doze-safe AlarmManager wakeups (`setAndAllowWhileIdle`) so ringing doorbell bundles
 * transition their active notification to "Doorbell was Rung" when the follow-up window ends,
 * even when the phone is dozing or the app process has been restarted.
 *
 * Non-ringing bundles never schedule an expiry alarm.
 */
object RingingExpiryScheduler {
    const val ACTION_RINGING_WINDOW_EXPIRED = "com.example.action.RINGING_WINDOW_EXPIRED"
    const val EXTRA_RINGING_BUNDLE_ID = "extra_ringing_bundle_id"

    private const val URI_SCHEME = "eufyalert"
    private const val URI_HOST = "ringing-expiry"

    fun requestCodeForBundle(bundleId: String): Int =
        (bundleId.hashCode() and 0x3FFFFFFF).coerceAtLeast(1)

    fun createAlarmIntent(context: Context, bundleId: String): Intent =
        Intent(context, RingingExpiryReceiver::class.java).apply {
            action = ACTION_RINGING_WINDOW_EXPIRED
            data = Uri.parse("$URI_SCHEME://$URI_HOST/$bundleId")
            putExtra(EXTRA_RINGING_BUNDLE_ID, bundleId)
        }

    private fun buildPendingIntent(
        context: Context,
        bundleId: String,
        flags: Int
    ): PendingIntent? = PendingIntent.getBroadcast(
        context,
        requestCodeForBundle(bundleId),
        createAlarmIntent(context, bundleId),
        flags or PendingIntent.FLAG_IMMUTABLE
    )

    suspend fun scheduleOrUpdate(
        context: Context,
        item: BundleWithEvents,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val appContext = context.applicationContext
        val bundle = item.bundle
        val isRinging = item.resolveCoverDisplay(nowMillis).isRinging
        if (!isRinging || bundle.isSwiped || bundle.status == BundleStatus.DISMISSED) {
            cancel(appContext, bundle.id)
            return
        }
        if (bundle.status != BundleStatus.READY || bundle.extendUntilMillis <= 0L) {
            return
        }
        if (nowMillis >= bundle.extendUntilMillis) {
            cancel(appContext, bundle.id)
            updateActiveIfEnded(appContext, item, nowMillis)
            return
        }
        val alarmManager = appContext.getSystemService(AlarmManager::class.java) ?: return
        val pendingIntent = buildPendingIntent(
            context = appContext,
            bundleId = bundle.id,
            flags = PendingIntent.FLAG_UPDATE_CURRENT
        ) ?: return
        runCatching {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                bundle.extendUntilMillis,
                pendingIntent
            )
            Log.i(TAG, "Scheduled ringing expiry alarm bundle=${bundle.id} at=${bundle.extendUntilMillis}")
        }.onFailure { err ->
            Log.w(TAG, "Failed scheduling ringing expiry alarm bundle=${bundle.id}", err)
        }
    }

    fun cancel(context: Context, bundleId: String) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(AlarmManager::class.java) ?: return
        val existing = buildPendingIntent(
            context = appContext,
            bundleId = bundleId,
            flags = PendingIntent.FLAG_NO_CREATE
        ) ?: return
        runCatching {
            alarmManager.cancel(existing)
            existing.cancel()
        }
    }

    suspend fun rescheduleAll(
        context: Context,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        val appContext = context.applicationContext
        val repository = AlertBundlerRepository(AlertFoldDatabase.getInstance(appContext))
        val readyWithExtend = runCatching {
            repository.getReadyWithExtendWindowBundlesSnapshot()
        }.getOrDefault(emptyList())
        readyWithExtend.forEach { item ->
            scheduleOrUpdate(appContext, item, nowMillis)
        }
    }

    internal suspend fun updateActiveIfEnded(
        context: Context,
        item: BundleWithEvents,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        val appContext = context.applicationContext
        val prefs = UserPreferencesRepository(appContext).preferences.first()
        val publisher = LocalNotificationPublisher(appContext)
        val updated = publisher.updateEndedRingingNotificationIfActive(
            item = item,
            ringerIconKey = prefs.ringerIconKey,
            maxOtherRows = prefs.maxShadeExtraRows,
            showOverflowLink = prefs.showNotifOverflowLink,
            compactGridLargeBundles = prefs.compactGridLargeBundles,
            nowMillis = nowMillis
        )
        if (updated) {
            DiagnosticLogger.log(
                appContext,
                "RINGING_ENDED",
                "bundle=${item.bundle.id} notifId=${LocalNotificationPublisher.safeNotificationId(item.bundle.notificationId)}"
            )
        }
        return updated
    }
}

class RingingExpiryReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != RingingExpiryScheduler.ACTION_RINGING_WINDOW_EXPIRED) return
        val bundleId = intent.getStringExtra(RingingExpiryScheduler.EXTRA_RINGING_BUNDLE_ID)
            ?.takeIf { it.isNotBlank() } ?: return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                handleExpiry(appContext, bundleId, System.currentTimeMillis())
            } catch (err: Exception) {
                Log.w(TAG, "Error handling expiry for bundle=$bundleId", err)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        internal suspend fun handleExpiry(
            context: Context,
            bundleId: String,
            nowMillis: Long = System.currentTimeMillis()
        ): Boolean {
            val appContext = context.applicationContext
            val repository = AlertBundlerRepository(AlertFoldDatabase.getInstance(appContext))
            val item = repository.getBundleWithEvents(bundleId) ?: return false
            val bundle = item.bundle
            if (bundle.isSwiped || bundle.status == BundleStatus.DISMISSED) {
                RingingExpiryScheduler.cancel(appContext, bundleId)
                return false
            }
            if (!item.resolveCoverDisplay(nowMillis).isRinging) {
                RingingExpiryScheduler.cancel(appContext, bundleId)
                return false
            }
            if (bundle.status != BundleStatus.READY || bundle.extendUntilMillis <= 0L) {
                return false
            }
            // If a follow-up alert extended the window before this alarm fired, reschedule instead.
            if (nowMillis < bundle.extendUntilMillis) {
                RingingExpiryScheduler.scheduleOrUpdate(appContext, item, nowMillis)
                return false
            }
            return RingingExpiryScheduler.updateActiveIfEnded(appContext, item, nowMillis)
        }
    }
}

class RingingBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                RingingExpiryScheduler.rescheduleAll(appContext, System.currentTimeMillis())
            } catch (err: Exception) {
                Log.w(TAG, "Error rescheduling ringing expiry alarms after boot", err)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
