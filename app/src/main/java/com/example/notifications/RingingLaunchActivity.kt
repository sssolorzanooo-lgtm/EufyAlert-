package com.example.notifications

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle

/**
 * Translucent, no-history launch Activity used exclusively for ringing doorbell notifications
 * after the follow-up window has ended.
 *
 * Resolves the target dynamically at tap time (closest non-ringing alert from the same doorbell ->
 * ringing live view link -> eufy app) and immediately finishes so no EufyAlert screen is ever shown.
 */
class RingingLaunchActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val closestEventId = intent.getStringExtra(EXTRA_CLOSEST_SAME_DOORBELL_EVENT_ID)
        val ringingEventId = intent.getStringExtra(EXTRA_RINGING_EVENT_ID)
        val fallbackPackage = intent.getStringExtra(EXTRA_FALLBACK_PACKAGE).orEmpty()
        EventActionVault.launchEndedRingingDoorbellAction(
            context = this,
            closestSameDoorbellEventId = closestEventId,
            ringingEventId = ringingEventId,
            fallbackPackageName = fallbackPackage
        )
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    companion object {
        const val EXTRA_CLOSEST_SAME_DOORBELL_EVENT_ID = "extra_closest_same_doorbell_event_id"
        const val EXTRA_RINGING_EVENT_ID = "extra_ringing_event_id"
        const val EXTRA_FALLBACK_PACKAGE = "extra_fallback_package"

        fun createIntent(
            context: Context,
            closestSameDoorbellEventId: String?,
            ringingEventId: String?,
            fallbackPackageName: String
        ): Intent = Intent(context, RingingLaunchActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_NO_ANIMATION or
                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
            putExtra(EXTRA_CLOSEST_SAME_DOORBELL_EVENT_ID, closestSameDoorbellEventId.orEmpty())
            putExtra(EXTRA_RINGING_EVENT_ID, ringingEventId.orEmpty())
            putExtra(EXTRA_FALLBACK_PACKAGE, fallbackPackageName)
        }
    }
}
