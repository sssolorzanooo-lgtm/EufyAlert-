package com.example.notifications

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

/**
 * Helper for checking and requesting exemption from Android battery optimizations.
 */
object BatteryOptimizationHelper {

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        return runCatching {
            val powerManager = context.getSystemService(PowerManager::class.java) ?: return false
            powerManager.isIgnoringBatteryOptimizations(context.packageName)
        }.getOrDefault(false)
    }

    fun buildRequestIntent(context: Context): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    fun buildSettingsFallbackIntent(): Intent =
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    /**
     * Launches the direct ignore-battery-optimizations prompt for this app's package URI.
     * If the prompt cannot be resolved or fails to open, opens the battery optimization
     * settings list instead.
     *
     * @return true if the direct pop-up intent was started, false if a fallback settings screen was opened.
     */
    fun openBatteryOptimizationPrompt(context: Context): Boolean {
        val requestIntent = buildRequestIntent(context)
        val canResolve = runCatching {
            requestIntent.resolveActivity(context.packageManager) != null
        }.getOrDefault(false)

        if (canResolve) {
            val launched = runCatching {
                context.startActivity(requestIntent)
                true
            }.getOrDefault(false)
            if (launched) return true
        }

        openBatteryOptimizationSettings(context)
        return false
    }

    fun openBatteryOptimizationSettings(context: Context) {
        val settingsIntent = buildSettingsFallbackIntent()
        val opened = runCatching {
            context.startActivity(settingsIntent)
            true
        }.getOrDefault(false)
        if (!opened) {
            val generalSettings = Intent(Settings.ACTION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(generalSettings) }
        }
    }
}
