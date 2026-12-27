package com.example.ui.screens

import com.example.data.BundleWithEvents
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

data class BundleDayGroup(
    val dayKey: String,
    val label: String,
    val isToday: Boolean,
    val bundles: List<BundleWithEvents>,
    val totalAlerts: Int
)

/**
 * Pure day-grouping helpers using Calendar/TimeZone for API 24+ compatibility.
 * Bundles are assigned to a day based on their latest alert timestamp in [timeZone].
 */
object BundleDayGrouping {

    fun latestAlertMillis(item: BundleWithEvents): Long =
        item.events.maxOfOrNull { it.capturedAtMillis } ?: item.bundle.updatedAtMillis

    fun formatDayKey(millis: Long, timeZone: TimeZone = TimeZone.getDefault()): String {
        val cal = Calendar.getInstance(timeZone)
        cal.timeInMillis = millis
        return String.format(
            Locale.US,
            "%04d-%02d-%02d",
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH)
        )
    }

    fun formatDayLabel(
        dayKey: String,
        todayMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
        locale: Locale = Locale.getDefault()
    ): String {
        val todayCal = Calendar.getInstance(timeZone).apply {
            timeInMillis = todayMillis
        }
        val todayKey = formatDayKey(todayCal.timeInMillis, timeZone)
        val todayYear = todayCal.get(Calendar.YEAR)

        val yesterdayCal = Calendar.getInstance(timeZone).apply {
            timeInMillis = todayMillis
            set(Calendar.HOUR_OF_DAY, 12)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.DAY_OF_YEAR, -1)
        }
        val yesterdayKey = formatDayKey(yesterdayCal.timeInMillis, timeZone)

        if (dayKey == todayKey) return "Today"
        if (dayKey == yesterdayKey) return "Yesterday"

        val parsedCal = parseDayKeyMidday(dayKey, timeZone) ?: return dayKey
        val pattern = if (parsedCal.get(Calendar.YEAR) == todayYear) {
            "EEE, MMM d"
        } else {
            "EEE, MMM d, yyyy"
        }
        return SimpleDateFormat(pattern, locale).apply {
            this.timeZone = timeZone
        }.format(parsedCal.time)
    }

    fun groupBundlesByDay(
        bundles: List<BundleWithEvents>,
        nowMillis: Long,
        timeZone: TimeZone = TimeZone.getDefault(),
        locale: Locale = Locale.getDefault()
    ): List<BundleDayGroup> {
        if (bundles.isEmpty()) return emptyList()
        val todayKey = formatDayKey(nowMillis, timeZone)
        return bundles
            .groupBy { item -> formatDayKey(latestAlertMillis(item), timeZone) }
            .entries
            .sortedByDescending { it.key }
            .map { (dayKey, groupBundles) ->
                val sortedBundles = groupBundles.sortedByDescending { latestAlertMillis(it) }
                BundleDayGroup(
                    dayKey = dayKey,
                    label = formatDayLabel(
                        dayKey = dayKey,
                        todayMillis = nowMillis,
                        timeZone = timeZone,
                        locale = locale
                    ),
                    isToday = dayKey == todayKey,
                    bundles = sortedBundles,
                    totalAlerts = sortedBundles.sumOf { it.events.size }
                )
            }
    }

    fun formatDayCountsSummary(bundleCount: Int, alertCount: Int): String {
        val bundleLabel = if (bundleCount == 1) "1 bundle" else "$bundleCount bundles"
        val alertLabel = if (alertCount == 1) "1 alert" else "$alertCount alerts"
        return "$bundleLabel · $alertLabel"
    }

    private fun parseDayKeyMidday(dayKey: String, timeZone: TimeZone): Calendar? {
        val parts = dayKey.split("-")
        if (parts.size != 3) return null
        val year = parts[0].toIntOrNull() ?: return null
        val month = parts[1].toIntOrNull() ?: return null
        val day = parts[2].toIntOrNull() ?: return null
        return Calendar.getInstance(timeZone).apply {
            clear()
            set(year, month - 1, day, 12, 0, 0)
        }
    }
}
