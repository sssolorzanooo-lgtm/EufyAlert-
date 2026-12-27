package com.example.notifications

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "EventActionVault"

enum class EventLaunchResult {
    OPENED_EVENT,
    FALLBACK_APP_LAUNCHED,
    UNAVAILABLE
}

/**
 * In-memory vault holding copied notification PendingIntents so EufyAlert can replay the
 * exact original camera event action from both the notification drawer and the in-app timeline,
 * even after the original source notification has been dismissed.
 *
 * Note: PendingIntent tokens cannot be persisted to SQLite/Room by Android design.
 */
object EventActionVault {

    private data class StoredAction(
        val contentIntent: PendingIntent,
        val packageName: String,
        val storedAtMillis: Long = System.currentTimeMillis()
    )

    private val actionsByEventId = ConcurrentHashMap<String, StoredAction>()
    private val actionsBySourceKey = ConcurrentHashMap<String, StoredAction>()

    fun putForSourceKey(sourceKey: String, contentIntent: PendingIntent?, packageName: String) {
        if (sourceKey.isBlank() || contentIntent == null) return
        actionsBySourceKey[sourceKey] = StoredAction(
            contentIntent = contentIntent,
            packageName = packageName
        )
    }

    fun bindToEventId(
        eventId: String,
        sourceKey: String,
        contentIntent: PendingIntent?,
        packageName: String
    ) {
        if (eventId.isBlank() || contentIntent == null) return
        val resolved = StoredAction(contentIntent = contentIntent, packageName = packageName)
        actionsByEventId[eventId] = resolved
        if (sourceKey.isNotBlank()) {
            actionsBySourceKey[sourceKey] = resolved
        }
    }

    fun getPendingIntent(eventId: String, sourceKey: String = ""): PendingIntent? {
        return actionsByEventId[eventId]?.contentIntent
    }

    fun hasAction(eventId: String, sourceKey: String = ""): Boolean {
        return actionsByEventId[eventId]?.contentIntent != null
    }

    private fun trySendPendingIntent(context: Context, eventId: String): Boolean {
        if (eventId.isBlank()) return false
        val pendingIntent = actionsByEventId[eventId]?.contentIntent ?: return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val options = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                    .toBundle()
                pendingIntent.send(context, 0, null, null, null, null, options)
            } else {
                pendingIntent.send()
            }
            true
        }.onFailure { err ->
            Log.w(TAG, "Copied PendingIntent expired/failed for eventId=$eventId", err)
            actionsByEventId.remove(eventId)
        }.getOrDefault(false)
    }

    private fun tryLaunchSourceApp(context: Context, packageName: String): Boolean {
        if (packageName.isBlank()) return false
        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        launchIntent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(launchIntent)
            true
        }.getOrDefault(false)
    }

    fun launchEventAction(
        context: Context,
        eventId: String,
        sourceKey: String,
        fallbackPackageName: String
    ): EventLaunchResult {
        if (trySendPendingIntent(context, eventId)) {
            return EventLaunchResult.OPENED_EVENT
        }

        // Graceful fallback: open source app directly if installed.
        if (tryLaunchSourceApp(context, fallbackPackageName)) {
            return EventLaunchResult.FALLBACK_APP_LAUNCHED
        }
        return EventLaunchResult.UNAVAILABLE
    }

    /**
     * Launches the target for a ringing doorbell bundle after its follow-up window has ended.
     * Strictly never opens an EufyAlert screen:
     * 1. Tries [closestSameDoorbellEventId]'s copied link.
     * 2. If missing or expired/failed, tries [ringingEventId]'s live view link.
     * 3. If neither works, launches [fallbackPackageName] (the eufy app).
     */
    fun launchEndedRingingDoorbellAction(
        context: Context,
        closestSameDoorbellEventId: String?,
        ringingEventId: String?,
        fallbackPackageName: String
    ): EndedRingingLaunchResult {
        if (!closestSameDoorbellEventId.isNullOrBlank() &&
            trySendPendingIntent(context, closestSameDoorbellEventId)
        ) {
            return EndedRingingLaunchResult.OPENED_CLOSEST_SAME_DOORBELL
        }
        if (!ringingEventId.isNullOrBlank() &&
            trySendPendingIntent(context, ringingEventId)
        ) {
            return EndedRingingLaunchResult.OPENED_RINGING_LIVE_VIEW
        }
        if (tryLaunchSourceApp(context, fallbackPackageName)) {
            return EndedRingingLaunchResult.OPENED_SOURCE_APP
        }
        return EndedRingingLaunchResult.UNAVAILABLE
    }

    fun pruneTo(activeEventIds: Set<String>, activeSourceKeys: Set<String>) {
        actionsByEventId.keys.retainAll(activeEventIds)
        actionsBySourceKey.keys.retainAll(activeSourceKeys)
    }
}

enum class EndedRingingLaunchResult {
    OPENED_CLOSEST_SAME_DOORBELL,
    OPENED_RINGING_LIVE_VIEW,
    OPENED_SOURCE_APP,
    UNAVAILABLE
}
