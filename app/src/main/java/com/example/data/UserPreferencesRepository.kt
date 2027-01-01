package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.notifications.EufyNotificationFilter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray

private val Context.alertFoldDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "alertfold_prefs"
)

data class UserPreferences(
    val defaultWindowSeconds: Int = 60,
    val autoNotifyEnabled: Boolean = true,
    val hasRequestedNotificationPermission: Boolean = false,
    val thumbnailSettleSeconds: Int = DEFAULT_THUMBNAIL_SETTLE_SECONDS,
    val autoDismissOriginals: Boolean = true,
    val continueBundleWindowSeconds: Int = 180,
    val autoDeleteDays: Int = DEFAULT_AUTO_DELETE_DAYS,
    val autoDeleteProtectedBeforeMillis: Long = 0L,
    val maxShadeExtraRows: Int = 10,
    val showNotifOverflowLink: Boolean = true,
    val compactGridLargeBundles: Boolean = true,
    val hasCompletedInitialSetup: Boolean = false,
    val bundleTriggerWords: List<String> = EufyNotificationFilter.DEFAULT_TRIGGER_WORDS,
    val diagnosticLoggingEnabled: Boolean = false,
    val ringerIconKey: String = RingerIconOption.DEFAULT.key,
    val hasPromptedBatteryOptimization: Boolean = false,
    val lastUpdateCheckMillis: Long = 0L,
    val preferFacesForCover: Boolean = true,
    val devicesClearedByUser: Boolean = false
) {
    companion object {
        const val DEFAULT_AUTO_DELETE_DAYS = 7
        const val MIN_THUMBNAIL_SETTLE_SECONDS = 2
        const val MAX_THUMBNAIL_SETTLE_SECONDS = 180
        const val DEFAULT_THUMBNAIL_SETTLE_SECONDS = 45
    }
}

class UserPreferencesRepository(private val context: Context) {
    private object Keys {
        val DEFAULT_WINDOW_SECONDS = intPreferencesKey("default_window_seconds")
        val AUTO_NOTIFY_ENABLED = booleanPreferencesKey("auto_notify_enabled")
        val HAS_REQUESTED_NOTIF_PERM = booleanPreferencesKey("has_requested_notif_perm")
        val THUMBNAIL_SETTLE_SECONDS = intPreferencesKey("thumbnail_settle_seconds")
        val AUTO_DISMISS_ORIGINALS = booleanPreferencesKey("auto_dismiss_originals")
        val CONTINUE_BUNDLE_WINDOW_SECONDS = intPreferencesKey("continue_bundle_window_seconds")
        val AUTO_DELETE_DAYS = intPreferencesKey("auto_delete_days")
        val AUTO_DELETE_PROTECTED_BEFORE_MILLIS = androidx.datastore.preferences.core.longPreferencesKey("auto_delete_protected_before_millis")
        val MAX_SHADE_EXTRA_ROWS = intPreferencesKey("max_shade_extra_rows")
        val SHOW_NOTIF_OVERFLOW_LINK = booleanPreferencesKey("show_notif_overflow_link")
        val COMPACT_GRID_LARGE_BUNDLES = booleanPreferencesKey("compact_grid_large_bundles")
        val HAS_COMPLETED_INITIAL_SETUP = booleanPreferencesKey("has_completed_initial_setup")
        val BUNDLE_TRIGGER_WORDS = stringPreferencesKey("bundle_trigger_words")
        val DIAGNOSTIC_LOGGING_ENABLED = booleanPreferencesKey("diagnostic_logging_enabled")
        val RINGER_ICON_KEY = stringPreferencesKey("ringer_icon_key")
        val HAS_PROMPTED_BATTERY_OPT = booleanPreferencesKey("has_prompted_battery_opt")
        val LAST_UPDATE_CHECK_MILLIS = androidx.datastore.preferences.core.longPreferencesKey("last_update_check_millis")
        val PREFER_FACES_FOR_COVER = booleanPreferencesKey("prefer_faces_for_cover")
        val DEVICES_CLEARED_BY_USER = booleanPreferencesKey("devices_cleared_by_user")
    }

    val preferences: Flow<UserPreferences> = context.alertFoldDataStore.data.map { prefs ->
        val rawTriggers = prefs[Keys.BUNDLE_TRIGGER_WORDS]
        val triggerWords = if (rawTriggers == null) {
            EufyNotificationFilter.DEFAULT_TRIGGER_WORDS
        } else {
            decodeTriggerWords(rawTriggers)
        }
        UserPreferences(
            defaultWindowSeconds = prefs[Keys.DEFAULT_WINDOW_SECONDS] ?: 60,
            autoNotifyEnabled = prefs[Keys.AUTO_NOTIFY_ENABLED] ?: true,
            hasRequestedNotificationPermission = prefs[Keys.HAS_REQUESTED_NOTIF_PERM] ?: false,
            thumbnailSettleSeconds = (prefs[Keys.THUMBNAIL_SETTLE_SECONDS]
                ?: UserPreferences.DEFAULT_THUMBNAIL_SETTLE_SECONDS)
                .coerceIn(
                    UserPreferences.MIN_THUMBNAIL_SETTLE_SECONDS,
                    UserPreferences.MAX_THUMBNAIL_SETTLE_SECONDS
                ),
            autoDismissOriginals = prefs[Keys.AUTO_DISMISS_ORIGINALS] ?: true,
            continueBundleWindowSeconds = (prefs[Keys.CONTINUE_BUNDLE_WINDOW_SECONDS] ?: 180)
                .coerceIn(60, 600),
            autoDeleteDays = (prefs[Keys.AUTO_DELETE_DAYS] ?: UserPreferences.DEFAULT_AUTO_DELETE_DAYS).coerceAtLeast(0),
            autoDeleteProtectedBeforeMillis = (prefs[Keys.AUTO_DELETE_PROTECTED_BEFORE_MILLIS] ?: 0L).coerceAtLeast(0L),
            maxShadeExtraRows = (prefs[Keys.MAX_SHADE_EXTRA_ROWS] ?: 10).coerceIn(2, 12),
            showNotifOverflowLink = prefs[Keys.SHOW_NOTIF_OVERFLOW_LINK] ?: true,
            compactGridLargeBundles = prefs[Keys.COMPACT_GRID_LARGE_BUNDLES] ?: true,
            hasCompletedInitialSetup = prefs[Keys.HAS_COMPLETED_INITIAL_SETUP] ?: false,
            bundleTriggerWords = triggerWords,
            diagnosticLoggingEnabled = prefs[Keys.DIAGNOSTIC_LOGGING_ENABLED] ?: false,
            ringerIconKey = RingerIconOption.fromKey(prefs[Keys.RINGER_ICON_KEY]).key,
            hasPromptedBatteryOptimization = prefs[Keys.HAS_PROMPTED_BATTERY_OPT] ?: false,
            lastUpdateCheckMillis = prefs[Keys.LAST_UPDATE_CHECK_MILLIS] ?: 0L,
            preferFacesForCover = prefs[Keys.PREFER_FACES_FOR_COVER] ?: true,
            devicesClearedByUser = prefs[Keys.DEVICES_CLEARED_BY_USER] ?: false
        )
    }

    suspend fun setDefaultWindowSeconds(seconds: Int) {
        context.alertFoldDataStore.edit { it[Keys.DEFAULT_WINDOW_SECONDS] = seconds }
    }

    suspend fun setAutoNotifyEnabled(enabled: Boolean) {
        context.alertFoldDataStore.edit { it[Keys.AUTO_NOTIFY_ENABLED] = enabled }
    }

    suspend fun setHasRequestedNotificationPermission(requested: Boolean) {
        context.alertFoldDataStore.edit { it[Keys.HAS_REQUESTED_NOTIF_PERM] = requested }
    }

    suspend fun setThumbnailSettleSeconds(seconds: Int) {
        val clamped = seconds.coerceIn(
            UserPreferences.MIN_THUMBNAIL_SETTLE_SECONDS,
            UserPreferences.MAX_THUMBNAIL_SETTLE_SECONDS
        )
        context.alertFoldDataStore.edit { it[Keys.THUMBNAIL_SETTLE_SECONDS] = clamped }
    }

    suspend fun setAutoDismissOriginals(enabled: Boolean) {
        context.alertFoldDataStore.edit { it[Keys.AUTO_DISMISS_ORIGINALS] = enabled }
    }

    suspend fun setContinueBundleWindowSeconds(seconds: Int) {
        val snapped = ((seconds.coerceIn(60, 600) + 15) / 30) * 30
        context.alertFoldDataStore.edit {
            it[Keys.CONTINUE_BUNDLE_WINDOW_SECONDS] = snapped.coerceIn(60, 600)
        }
    }

    suspend fun setAutoDeleteDays(days: Int) {
        context.alertFoldDataStore.edit {
            it[Keys.AUTO_DELETE_DAYS] = days.coerceAtLeast(0)
            // User made an explicit retention choice, so lift any default-migration protection.
            it[Keys.AUTO_DELETE_PROTECTED_BEFORE_MILLIS] = 0L
        }
    }

    /**
     * When upgrading from a build where auto_delete_days was unset, persist the new 7-day
     * default and record a protection floor if existing bundles are present so they are never
     * deleted simply because the default changed.
     */
    suspend fun ensureAutoDeleteDefaultMigrated(
        hasExistingBundles: Boolean,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        context.alertFoldDataStore.edit { prefs ->
            if (!prefs.contains(Keys.AUTO_DELETE_DAYS)) {
                prefs[Keys.AUTO_DELETE_DAYS] = UserPreferences.DEFAULT_AUTO_DELETE_DAYS
                if (hasExistingBundles) {
                    prefs[Keys.AUTO_DELETE_PROTECTED_BEFORE_MILLIS] = nowMillis
                }
            }
        }
    }

    suspend fun setMaxShadeExtraRows(rows: Int) {
        context.alertFoldDataStore.edit {
            it[Keys.MAX_SHADE_EXTRA_ROWS] = rows.coerceIn(2, 12)
        }
    }

    suspend fun setShowNotifOverflowLink(enabled: Boolean) {
        context.alertFoldDataStore.edit {
            it[Keys.SHOW_NOTIF_OVERFLOW_LINK] = enabled
        }
    }

    suspend fun setCompactGridLargeBundles(enabled: Boolean) {
        context.alertFoldDataStore.edit {
            it[Keys.COMPACT_GRID_LARGE_BUNDLES] = enabled
        }
    }

    suspend fun setHasCompletedInitialSetup(completed: Boolean) {
        context.alertFoldDataStore.edit {
            it[Keys.HAS_COMPLETED_INITIAL_SETUP] = completed
        }
    }

    suspend fun setBundleTriggerWords(words: List<String>) {
        val normalized = EufyNotificationFilter.normalizeTriggerWords(words)
        context.alertFoldDataStore.edit {
            it[Keys.BUNDLE_TRIGGER_WORDS] = encodeTriggerWords(normalized)
        }
    }

    suspend fun setDiagnosticLoggingEnabled(enabled: Boolean) {
        DiagnosticLogger.setEnabled(context, enabled)
        context.alertFoldDataStore.edit {
            it[Keys.DIAGNOSTIC_LOGGING_ENABLED] = enabled
        }
    }

    suspend fun setRingerIconKey(key: String) {
        val normalized = RingerIconOption.fromKey(key).key
        context.alertFoldDataStore.edit {
            it[Keys.RINGER_ICON_KEY] = normalized
        }
    }

    suspend fun setHasPromptedBatteryOptimization(prompted: Boolean) {
        context.alertFoldDataStore.edit {
            it[Keys.HAS_PROMPTED_BATTERY_OPT] = prompted
        }
    }

    suspend fun setLastUpdateCheckMillis(millis: Long) {
        context.alertFoldDataStore.edit {
            it[Keys.LAST_UPDATE_CHECK_MILLIS] = millis
        }
    }

    suspend fun setPreferFacesForCover(enabled: Boolean) {
        context.alertFoldDataStore.edit {
            it[Keys.PREFER_FACES_FOR_COVER] = enabled
        }
    }

    suspend fun setDevicesClearedByUser(cleared: Boolean) {
        context.alertFoldDataStore.edit {
            it[Keys.DEVICES_CLEARED_BY_USER] = cleared
        }
    }

    suspend fun restorePreferences(prefs: UserPreferences) {
        context.alertFoldDataStore.edit { store ->
            store[Keys.DEFAULT_WINDOW_SECONDS] = prefs.defaultWindowSeconds.coerceAtLeast(1)
            store[Keys.AUTO_NOTIFY_ENABLED] = prefs.autoNotifyEnabled
            store[Keys.HAS_REQUESTED_NOTIF_PERM] = prefs.hasRequestedNotificationPermission
            store[Keys.THUMBNAIL_SETTLE_SECONDS] = prefs.thumbnailSettleSeconds.coerceIn(
                UserPreferences.MIN_THUMBNAIL_SETTLE_SECONDS,
                UserPreferences.MAX_THUMBNAIL_SETTLE_SECONDS
            )
            store[Keys.AUTO_DISMISS_ORIGINALS] = prefs.autoDismissOriginals
            val snappedContinue = ((prefs.continueBundleWindowSeconds.coerceIn(60, 600) + 15) / 30) * 30
            store[Keys.CONTINUE_BUNDLE_WINDOW_SECONDS] = snappedContinue.coerceIn(60, 600)
            store[Keys.AUTO_DELETE_DAYS] = prefs.autoDeleteDays.coerceAtLeast(0)
            store[Keys.AUTO_DELETE_PROTECTED_BEFORE_MILLIS] = 0L
            store[Keys.MAX_SHADE_EXTRA_ROWS] = prefs.maxShadeExtraRows.coerceIn(2, 12)
            store[Keys.SHOW_NOTIF_OVERFLOW_LINK] = prefs.showNotifOverflowLink
            store[Keys.COMPACT_GRID_LARGE_BUNDLES] = prefs.compactGridLargeBundles
            store[Keys.HAS_COMPLETED_INITIAL_SETUP] = prefs.hasCompletedInitialSetup
            store[Keys.BUNDLE_TRIGGER_WORDS] = encodeTriggerWords(
                EufyNotificationFilter.normalizeTriggerWords(prefs.bundleTriggerWords)
            )
            store[Keys.DIAGNOSTIC_LOGGING_ENABLED] = prefs.diagnosticLoggingEnabled
            store[Keys.RINGER_ICON_KEY] = RingerIconOption.fromKey(prefs.ringerIconKey).key
            store[Keys.PREFER_FACES_FOR_COVER] = prefs.preferFacesForCover
            store[Keys.DEVICES_CLEARED_BY_USER] = prefs.devicesClearedByUser
        }
        DiagnosticLogger.setEnabled(context, prefs.diagnosticLoggingEnabled)
    }

    internal suspend fun clearAllForTest() {
        context.alertFoldDataStore.edit { it.clear() }
    }

    companion object {
        fun encodeTriggerWords(words: List<String>): String {
            val array = JSONArray()
            EufyNotificationFilter.normalizeTriggerWords(words).forEach { array.put(it) }
            return array.toString()
        }

        fun decodeTriggerWords(raw: String): List<String> = runCatching {
            val array = JSONArray(raw)
            val list = buildList {
                for (i in 0 until array.length()) {
                    val value = array.optString(i)
                    if (value.isNotBlank()) add(value)
                }
            }
            EufyNotificationFilter.normalizeTriggerWords(list)
        }.getOrElse {
            EufyNotificationFilter.DEFAULT_TRIGGER_WORDS
        }
    }
}
