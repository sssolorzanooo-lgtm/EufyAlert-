package com.example.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.AlertBundlerRepository
import com.example.data.AlertFoldDatabase
import com.example.data.UserPreferencesRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

const val ACTION_TOGGLE_SHADE_EXPANDED = "com.example.action.TOGGLE_SHADE_EXPANDED"
const val EXTRA_TARGET_EXPANDED = "extra_target_expanded"

/**
 * Internal non-exported receiver handling Collapse/Expand pill taps inside
 * EufyAlert's custom notification timeline card.
 */
class EufyAlertNotifActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_TOGGLE_SHADE_EXPANDED) return
        val bundleId = intent.getStringExtra(EXTRA_BUNDLE_ID)?.takeIf { it.isNotBlank() } ?: return
        val hasExplicitTarget = intent.hasExtra(EXTRA_TARGET_EXPANDED)
        val targetExpanded = intent.getBooleanExtra(EXTRA_TARGET_EXPANDED, false)
        val pendingResult = goAsync()
        val appContext = context.applicationContext

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = AlertBundlerRepository(AlertFoldDatabase.getInstance(appContext))
                val updated = if (hasExplicitTarget) {
                    repo.setShadeExpanded(bundleId, targetExpanded)
                } else {
                    repo.toggleShadeExpanded(bundleId)
                } ?: return@launch
                if (updated.bundle.isSwiped) return@launch
                val prefs = UserPreferencesRepository(appContext).preferences.first()
                val posted = LocalNotificationPublisher(appContext).publishBundleNotification(
                    item = updated,
                    silentUpdate = true,
                    maxOtherRows = prefs.maxShadeExtraRows,
                    showOverflowLink = prefs.showNotifOverflowLink,
                    compactGridLargeBundles = prefs.compactGridLargeBundles,
                    ringerIconKey = prefs.ringerIconKey
                )
                if (posted) {
                    repo.markBundlePosted(bundleId)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
