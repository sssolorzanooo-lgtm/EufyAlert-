package com.example.notifications

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.text.format.DateFormat
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.AlertFoldDatabase
import com.example.data.BundleWithEvents
import com.example.data.CameraEventEntity
import com.example.data.CameraPriorityMatcher
import com.example.data.ImageUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Date

private const val TAG = "LocalNotifPublisher"
const val CHANNEL_BUNDLED_ALERTS = "bundled_camera_alerts"
const val EXTRA_BUNDLE_ID = "extra_bundle_id"

private const val MAX_EXPANDED_ROW_SLOTS = 12
private const val DEFAULT_MAX_OTHER_ROWS = 10
private const val COVER_THUMB_MAX_PX = 256
private const val GRID_THUMB_MAX_PX = 96
private const val COMPACT_GRID_LIST_MAX_TOTAL = 6
private const val COMPACT_GRID_LIST_MAX_OTHERS = 5
private const val COMPACT_GRID_MAX_CELLS = 9
private const val COMPACT_GRID_OVERFLOW_VISIBLE_OTHERS = 8
private const val CONTENT_TEXT_MAX_LINE_CHARS = 48
private const val CONTENT_TEXT_SEPARATOR = " · "
private const val LEGACY_GROUP_KEY_PREFIX = "eufyalert_bundle_"

private val contentWhitespaceRegex = Regex("\\s+")

internal fun formatGroupedContentText(
    cameraTitle: String,
    description: String,
    timeText: String,
    maxLineChars: Int = CONTENT_TEXT_MAX_LINE_CHARS
): String {
    val cleanTime = timeText.replace(contentWhitespaceRegex, " ").trim()
    val cleanDesc = description.replace(contentWhitespaceRegex, " ").trim()
    if (cleanDesc.isEmpty()) return cleanTime

    val cleanTitle = cameraTitle.replace(contentWhitespaceRegex, " ").trim()
    val titleOverhead = if (cleanTitle.isNotEmpty()) cleanTitle.length + 1 else 0
    val maxDescChars = maxLineChars - titleOverhead - CONTENT_TEXT_SEPARATOR.length - cleanTime.length
    if (maxDescChars < 4) return cleanTime

    val shortenedDesc = if (cleanDesc.length <= maxDescChars) {
        cleanDesc
    } else {
        val cut = cleanDesc.take(maxDescChars - 1)
            .trimEnd(' ', ',', ';', ':', '-', '–', '—', '·', '.')
        if (cut.isEmpty()) return cleanTime else "$cut…"
    }
    return "$shortenedDesc$CONTENT_TEXT_SEPARATOR$cleanTime"
}

internal enum class ExpandedLayoutMode {
    LIST,
    COMPACT_GRID
}

internal data class ExpandedLayoutPlan(
    val mode: ExpandedLayoutMode,
    val visibleOthers: List<CameraEventEntity>,
    val overflowCount: Int,
    val showGridOverflowCell: Boolean,
    val totalGridRows: Int
)

internal fun computeLayoutPlan(
    totalEventsCount: Int,
    otherEvents: List<CameraEventEntity>,
    compactGridEnabled: Boolean,
    maxOtherRows: Int,
    showOverflowLink: Boolean
): ExpandedLayoutPlan {
    if (!compactGridEnabled) {
        val safeMaxRows = maxOtherRows.coerceIn(2, MAX_EXPANDED_ROW_SLOTS)
        val hasOverflow = showOverflowLink && otherEvents.size > safeMaxRows
        val maxVisibleRows = if (hasOverflow) (safeMaxRows - 1).coerceAtLeast(1) else safeMaxRows
        val visibleOthers = otherEvents.take(maxVisibleRows)
        val overflowCount = if (showOverflowLink) {
            (otherEvents.size - visibleOthers.size).coerceAtLeast(0)
        } else {
            0
        }
        return ExpandedLayoutPlan(
            mode = ExpandedLayoutMode.LIST,
            visibleOthers = visibleOthers,
            overflowCount = overflowCount,
            showGridOverflowCell = false,
            totalGridRows = 0
        )
    }

    if (totalEventsCount <= COMPACT_GRID_LIST_MAX_TOTAL) {
        return ExpandedLayoutPlan(
            mode = ExpandedLayoutMode.LIST,
            visibleOthers = otherEvents.take(COMPACT_GRID_LIST_MAX_OTHERS),
            overflowCount = 0,
            showGridOverflowCell = false,
            totalGridRows = 0
        )
    }

    if (totalEventsCount <= 10) {
        val visibleOthers = otherEvents.take(COMPACT_GRID_MAX_CELLS)
        val rows = if (visibleOthers.isEmpty()) 0 else ((visibleOthers.size + 2) / 3).coerceIn(1, 3)
        return ExpandedLayoutPlan(
            mode = ExpandedLayoutMode.COMPACT_GRID,
            visibleOthers = visibleOthers,
            overflowCount = 0,
            showGridOverflowCell = false,
            totalGridRows = rows
        )
    }

    val visibleOthers = otherEvents.take(COMPACT_GRID_OVERFLOW_VISIBLE_OTHERS)
    val overflowCount = (otherEvents.size - visibleOthers.size).coerceAtLeast(0)
    return ExpandedLayoutPlan(
        mode = ExpandedLayoutMode.COMPACT_GRID,
        visibleOthers = visibleOthers,
        overflowCount = overflowCount,
        showGridOverflowCell = overflowCount > 0,
        totalGridRows = 3
    )
}

class LocalNotificationPublisher(private val context: Context) {

    private data class RowViewIds(
        val containerId: Int,
        val thumbId: Int,
        val titleId: Int,
        val captionId: Int,
        val timeId: Int
    )

    private data class GridCellViewIds(
        val containerId: Int,
        val thumbId: Int,
        val labelId: Int,
        val timeId: Int
    )

    private val expandedRowIds = listOf(
        RowViewIds(R.id.notif_row_0, R.id.notif_row_0_thumb, R.id.notif_row_0_title, R.id.notif_row_0_caption, R.id.notif_row_0_time),
        RowViewIds(R.id.notif_row_1, R.id.notif_row_1_thumb, R.id.notif_row_1_title, R.id.notif_row_1_caption, R.id.notif_row_1_time),
        RowViewIds(R.id.notif_row_2, R.id.notif_row_2_thumb, R.id.notif_row_2_title, R.id.notif_row_2_caption, R.id.notif_row_2_time),
        RowViewIds(R.id.notif_row_3, R.id.notif_row_3_thumb, R.id.notif_row_3_title, R.id.notif_row_3_caption, R.id.notif_row_3_time),
        RowViewIds(R.id.notif_row_4, R.id.notif_row_4_thumb, R.id.notif_row_4_title, R.id.notif_row_4_caption, R.id.notif_row_4_time),
        RowViewIds(R.id.notif_row_5, R.id.notif_row_5_thumb, R.id.notif_row_5_title, R.id.notif_row_5_caption, R.id.notif_row_5_time),
        RowViewIds(R.id.notif_row_6, R.id.notif_row_6_thumb, R.id.notif_row_6_title, R.id.notif_row_6_caption, R.id.notif_row_6_time),
        RowViewIds(R.id.notif_row_7, R.id.notif_row_7_thumb, R.id.notif_row_7_title, R.id.notif_row_7_caption, R.id.notif_row_7_time),
        RowViewIds(R.id.notif_row_8, R.id.notif_row_8_thumb, R.id.notif_row_8_title, R.id.notif_row_8_caption, R.id.notif_row_8_time),
        RowViewIds(R.id.notif_row_9, R.id.notif_row_9_thumb, R.id.notif_row_9_title, R.id.notif_row_9_caption, R.id.notif_row_9_time),
        RowViewIds(R.id.notif_row_10, R.id.notif_row_10_thumb, R.id.notif_row_10_title, R.id.notif_row_10_caption, R.id.notif_row_10_time),
        RowViewIds(R.id.notif_row_11, R.id.notif_row_11_thumb, R.id.notif_row_11_title, R.id.notif_row_11_caption, R.id.notif_row_11_time)
    )

    private val gridRowIds = listOf(
        R.id.notif_grid_row_0,
        R.id.notif_grid_row_1,
        R.id.notif_grid_row_2
    )

    private val gridCellIds = listOf(
        GridCellViewIds(R.id.notif_grid_cell_0, R.id.notif_grid_cell_0_thumb, R.id.notif_grid_cell_0_label, R.id.notif_grid_cell_0_time),
        GridCellViewIds(R.id.notif_grid_cell_1, R.id.notif_grid_cell_1_thumb, R.id.notif_grid_cell_1_label, R.id.notif_grid_cell_1_time),
        GridCellViewIds(R.id.notif_grid_cell_2, R.id.notif_grid_cell_2_thumb, R.id.notif_grid_cell_2_label, R.id.notif_grid_cell_2_time),
        GridCellViewIds(R.id.notif_grid_cell_3, R.id.notif_grid_cell_3_thumb, R.id.notif_grid_cell_3_label, R.id.notif_grid_cell_3_time),
        GridCellViewIds(R.id.notif_grid_cell_4, R.id.notif_grid_cell_4_thumb, R.id.notif_grid_cell_4_label, R.id.notif_grid_cell_4_time),
        GridCellViewIds(R.id.notif_grid_cell_5, R.id.notif_grid_cell_5_thumb, R.id.notif_grid_cell_5_label, R.id.notif_grid_cell_5_time),
        GridCellViewIds(R.id.notif_grid_cell_6, R.id.notif_grid_cell_6_thumb, R.id.notif_grid_cell_6_label, R.id.notif_grid_cell_6_time),
        GridCellViewIds(R.id.notif_grid_cell_7, R.id.notif_grid_cell_7_thumb, R.id.notif_grid_cell_7_label, R.id.notif_grid_cell_7_time),
        GridCellViewIds(R.id.notif_grid_cell_8, R.id.notif_grid_cell_8_thumb, R.id.notif_grid_cell_8_label, R.id.notif_grid_cell_8_time)
    )

    init {
        createChannelIfNeeded()
    }

    private fun createChannelIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java)
            val existing = manager.getNotificationChannel(CHANNEL_BUNDLED_ALERTS)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_BUNDLED_ALERTS,
                    context.getString(R.string.channel_bundled_alerts_name),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = context.getString(R.string.channel_bundled_alerts_desc)
                    enableVibration(true)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    fun hasNotificationPermission(): Boolean = getBlockReason() == null

    private fun isChannelEnabled(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java)
            val channel = manager.getNotificationChannel(CHANNEL_BUNDLED_ALERTS) ?: return true
            return channel.importance != NotificationManager.IMPORTANCE_NONE
        }
        return true
    }

    fun getBlockReason(): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return "POST_NOTIFICATIONS runtime permission not granted"
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            return "App notifications are disabled in Android settings"
        }
        if (!isChannelEnabled()) {
            return "Notification channel \"$CHANNEL_BUNDLED_ALERTS\" is disabled"
        }
        return null
    }

    /**
     * Posts a single non-grouped charcoal gray notification card so Pixel 9 Pro NEVER strips
     * the winning thumbnail down to text-only words.
     * - Both the collapsed resting view and the expanded header display the large 146x94dp
     *   winning priority thumbnail, title, and received timestamp.
     * - The expanded view lists up to [maxOtherRows] (2..12) OTHER events underneath (no
     *   duplicate winner row), each with its own thumbnail, title, caption, time, and direct
     *   copied Eufy clip action. Row thumbnails scale adaptively to stay under Android's ~1 MB
     *   Binder parcel limit.
     * - Android's native expand/collapse arrow switches cleanly between the two views.
     */
    suspend fun publishBundleNotification(
        item: BundleWithEvents,
        silentUpdate: Boolean = false,
        maxOtherRows: Int = DEFAULT_MAX_OTHER_ROWS,
        showOverflowLink: Boolean = true,
        compactGridLargeBundles: Boolean = false,
        ringerIconKey: String = com.example.data.RingerIconOption.DEFAULT.key,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        createChannelIfNeeded()

        val blockReason = getBlockReason()
        if (blockReason != null) {
            Log.w(TAG, "Skipping system notification: $blockReason")
            com.example.data.DiagnosticLogger.log(
                context,
                "POST_SKIP",
                "bundle=${item.bundle.id} notifId=${(item.bundle.notificationId and 0x7FFFFFFF).coerceAtLeast(1000)} blocked=true"
            )
            return false
        }

        val bundle = item.bundle
        val events = item.sortedEvents
        val coverDisplay = item.resolveCoverDisplay(nowMillis)
        val best = coverDisplay.coverEvent
        val safeNotifId = safeNotificationId(bundle.notificationId)
        val isRinging = coverDisplay.isRinging
        val isEndedRinging = isRinging && bundle.isFollowUpWindowEnded(nowMillis)

        // Clean up any child notifications left over from earlier group-based builds.
        cancelLegacyGroupChildren("$LEGACY_GROUP_KEY_PREFIX${bundle.id}", keepId = safeNotifId)

        val viewTimelineIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_BUNDLE_ID, bundle.id)
        }
        val fallbackBundlePendingIntent = PendingIntent.getActivity(
            context,
            safeNotifId,
            viewTimelineIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val endedRingingPendingIntent: PendingIntent? = if (isEndedRinging) {
            val primaryRinging = coverDisplay.ringingEvent
            val closestSameDoorbell = primaryRinging?.let {
                CameraPriorityMatcher.findClosestSameDoorbellNonRingingEvent(events, it)
            }
            PendingIntent.getActivity(
                context,
                safeNotifId xor 0x52494E47,
                RingingLaunchActivity.createIntent(
                    context = context,
                    closestSameDoorbellEventId = closestSameDoorbell?.id,
                    ringingEventId = primaryRinging?.id,
                    fallbackPackageName = bundle.packageName
                ),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        } else {
            null
        }

        // Open window: header tap fires winning event's copied Eufy action directly (zero trampoline).
        // Ended ringing window: always routes through RingingLaunchActivity (closest same-doorbell ->
        // ringing live view -> eufy app), never opening any EufyAlert screen.
        val winnerPendingIntent = endedRingingPendingIntent
            ?: best?.let { EventActionVault.getPendingIntent(it.id, it.sourceKey) }
            ?: fallbackBundlePendingIntent

        val summaryTitle = coverDisplay.title
        val baseSubtitle = CameraPriorityMatcher.stripAnkerEufy(best?.caption.orEmpty())
        val collapsedSubtitle = CameraPriorityMatcher.formatCoverSubtitle(
            event = best,
            borrowedFromDevice = coverDisplay.borrowedFromDevice
        )
        val winnerSubtitle = collapsedSubtitle

        val timeFmt = DateFormat.getTimeFormat(context)
        val receivedAtMillis = events.maxOfOrNull { it.capturedAtMillis } ?: bundle.updatedAtMillis
        val receivedTimeText = timeFmt.format(Date(receivedAtMillis))

        val coverThumb: Bitmap? = coverDisplay.imageRef.takeIf { it.isNotBlank() }?.let { ref ->
            withContext(Dispatchers.IO) {
                ImageUtils.decodeScaledBitmap(context, ref, COVER_THUMB_MAX_PX)
                    ?.let(::toBinderSafeBitmap)
            }
        }

        // Only place OTHER events underneath since the winning event is already featured
        // prominently as the large 146x94dp header thumbnail, ordered newest-first.
        val otherEvents: List<CameraEventEntity> = item.waveSortedOtherEvents()
        val plan = computeLayoutPlan(
            totalEventsCount = events.size,
            otherEvents = otherEvents,
            compactGridEnabled = compactGridLargeBundles,
            maxOtherRows = maxOtherRows,
            showOverflowLink = showOverflowLink
        )
        val visibleOthers = plan.visibleOthers

        // Adapt thumbnail decode size to stay comfortably within Android's ~1 MB Binder limit.
        val rowThumbMaxPx = when {
            plan.mode == ExpandedLayoutMode.COMPACT_GRID -> GRID_THUMB_MAX_PX
            visibleOthers.size <= 4 -> 112
            visibleOthers.size <= 8 -> 88
            else -> 72
        }

        val rowThumbs = withContext(Dispatchers.IO) {
            visibleOthers.associate { ev ->
                ev.id to if (ev.imageRef.isNotBlank()) {
                    val decoded = ImageUtils.decodeScaledBitmap(context, ev.imageRef, rowThumbMaxPx)
                    if (plan.mode == ExpandedLayoutMode.COMPACT_GRID) {
                        decoded?.let(::toBinderSafeBitmap)
                    } else {
                        decoded
                    }
                } else null
            }
        }

        val showFullCollapsedImage = withContext(Dispatchers.IO) {
            runCatching {
                AlertFoldDatabase.getInstance(context).appRuleDao().getRuleById(bundle.ruleId)
            }.getOrNull()?.showFullCollapsedImage ?: true
        }
        val collapsedLayoutId = if (showFullCollapsedImage) {
            R.layout.notif_bundle_collapsed_full
        } else {
            R.layout.notif_bundle_collapsed
        }
        val ringerIconRes = com.example.data.RingerIconOption.fromKey(ringerIconKey).drawableRes
        val collapsedViews = RemoteViews(context.packageName, collapsedLayoutId).apply {
            bindHeader(
                title = summaryTitle,
                subtitle = collapsedSubtitle,
                timeText = receivedTimeText,
                coverThumb = coverThumb,
                pendingIntent = winnerPendingIntent,
                isRinging = isRinging,
                ringerIconRes = ringerIconRes
            )
        }

        val expandedViews = if (plan.mode == ExpandedLayoutMode.COMPACT_GRID) {
            RemoteViews(context.packageName, R.layout.notif_bundle_expanded_grid).apply {
                bindHeader(
                    title = summaryTitle,
                    subtitle = winnerSubtitle,
                    timeText = receivedTimeText,
                    coverThumb = coverThumb,
                    pendingIntent = winnerPendingIntent,
                    isRinging = isRinging,
                    ringerIconRes = ringerIconRes
                )

                gridRowIds.forEachIndexed { rowIdx, rowId ->
                    setViewVisibility(rowId, if (rowIdx < plan.totalGridRows) View.VISIBLE else View.GONE)
                }

                gridCellIds.forEachIndexed { idx, cellIds ->
                    val isOverflowCell = idx == COMPACT_GRID_OVERFLOW_VISIBLE_OTHERS && plan.showGridOverflowCell
                    if (isOverflowCell) {
                        setViewVisibility(cellIds.containerId, View.VISIBLE)
                        setInt(cellIds.containerId, "setBackgroundResource", R.drawable.bg_notif_row)
                        setViewVisibility(R.id.notif_grid_cell_8_content, View.GONE)
                        setViewVisibility(R.id.notif_grid_cell_8_more, View.VISIBLE)
                        setTextViewText(R.id.notif_grid_cell_8_more, "+${plan.overflowCount} more")
                        setOnClickPendingIntent(cellIds.containerId, fallbackBundlePendingIntent)
                    } else {
                        val ev = visibleOthers.getOrNull(idx)
                        if (ev == null) {
                            setViewVisibility(cellIds.containerId, View.INVISIBLE)
                        } else {
                            setViewVisibility(cellIds.containerId, View.VISIBLE)
                            setInt(cellIds.containerId, "setBackgroundResource", R.drawable.bg_notif_row)
                            if (idx == COMPACT_GRID_OVERFLOW_VISIBLE_OTHERS) {
                                setViewVisibility(R.id.notif_grid_cell_8_content, View.VISIBLE)
                                setViewVisibility(R.id.notif_grid_cell_8_more, View.GONE)
                            }
                            val thumb = rowThumbs[ev.id]
                            if (thumb != null) {
                                setImageViewBitmap(cellIds.thumbId, thumb)
                            } else {
                                setImageViewResource(cellIds.thumbId, R.drawable.ic_stat_eufyalert)
                            }
                            setTextViewText(cellIds.labelId, formatCompactGridLabel(ev))
                            setTextViewText(cellIds.timeId, timeFmt.format(Date(ev.capturedAtMillis)))

                            val cellIntent = if (endedRingingPendingIntent != null && CameraPriorityMatcher.isRingingEvent(ev)) {
                                endedRingingPendingIntent
                            } else {
                                EventActionVault.getPendingIntent(ev.id, ev.sourceKey)
                                    ?: fallbackBundlePendingIntent
                            }
                            setOnClickPendingIntent(cellIds.containerId, cellIntent)
                        }
                    }
                }
            }
        } else {
            RemoteViews(context.packageName, R.layout.notif_bundle_expanded).apply {
                bindHeader(
                    title = summaryTitle,
                    subtitle = winnerSubtitle,
                    timeText = receivedTimeText,
                    coverThumb = coverThumb,
                    pendingIntent = winnerPendingIntent,
                    isRinging = isRinging,
                    ringerIconRes = ringerIconRes
                )

                expandedRowIds.forEachIndexed { idx, rowIds ->
                    val ev = visibleOthers.getOrNull(idx)
                    if (ev == null) {
                        setViewVisibility(rowIds.containerId, View.GONE)
                    } else {
                        setViewVisibility(rowIds.containerId, View.VISIBLE)
                        setInt(rowIds.containerId, "setBackgroundResource", R.drawable.bg_notif_row)
                        val thumb = rowThumbs[ev.id]
                        if (thumb != null) {
                            setImageViewBitmap(rowIds.thumbId, thumb)
                        } else {
                            setImageViewResource(rowIds.thumbId, R.drawable.ic_stat_eufyalert)
                        }
                        val rowTitle = CameraPriorityMatcher.formatEventLabel(ev)
                        setTextViewText(rowIds.titleId, rowTitle)
                        setTextViewText(
                            rowIds.captionId,
                            CameraPriorityMatcher.stripAnkerEufy(ev.caption)
                                .ifBlank { "Tap to open event" }
                        )
                        setTextViewText(rowIds.timeId, timeFmt.format(Date(ev.capturedAtMillis)))

                        val rowIntent = if (endedRingingPendingIntent != null && CameraPriorityMatcher.isRingingEvent(ev)) {
                            endedRingingPendingIntent
                        } else {
                            EventActionVault.getPendingIntent(ev.id, ev.sourceKey)
                                ?: fallbackBundlePendingIntent
                        }
                        setOnClickPendingIntent(rowIds.containerId, rowIntent)
                    }
                }

                if (plan.overflowCount > 0) {
                    setViewVisibility(R.id.notif_overflow_row, View.VISIBLE)
                    val plural = if (plan.overflowCount == 1) "event" else "events"
                    setTextViewText(
                        R.id.notif_overflow_row,
                        "+${plan.overflowCount} more $plural · View full timeline in EufyAlert"
                    )
                    setOnClickPendingIntent(R.id.notif_overflow_row, fallbackBundlePendingIntent)
                } else {
                    setViewVisibility(R.id.notif_overflow_row, View.GONE)
                }
            }
        }

        val contentText = formatGroupedContentText(
            cameraTitle = summaryTitle,
            description = baseSubtitle,
            timeText = receivedTimeText
        )

        val customBuilder = NotificationCompat.Builder(context, CHANNEL_BUNDLED_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_eufyalert)
            .setColor(ContextCompat.getColor(context, R.color.notification_accent))
            .setContentTitle(summaryTitle)
            .setContentText(contentText)
            .setWhen(receivedAtMillis)
            .setShowWhen(true)
            .setPriority(
                if (silentUpdate) NotificationCompat.PRIORITY_DEFAULT else NotificationCompat.PRIORITY_HIGH
            )
            .setOnlyAlertOnce(silentUpdate)
            .setSilent(silentUpdate)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(false)
            .setContentIntent(winnerPendingIntent)
            .apply {
                if (coverThumb != null) {
                    setLargeIcon(coverThumb)
                    setStyle(
                        NotificationCompat.BigPictureStyle()
                            .bigPicture(coverThumb)
                            .bigLargeIcon(null as Bitmap?)
                            .setBigContentTitle(summaryTitle)
                            .setSummaryText(winnerSubtitle)
                    )
                }
            }
            .setCustomContentView(collapsedViews)
            .setCustomBigContentView(expandedViews)

        val fallbackStyle: NotificationCompat.Style = if (coverThumb != null) {
            NotificationCompat.BigPictureStyle()
                .bigPicture(coverThumb)
                .bigLargeIcon(null as Bitmap?)
                .setBigContentTitle(summaryTitle)
                .setSummaryText(winnerSubtitle)
        } else {
            NotificationCompat.InboxStyle()
                .setBigContentTitle(summaryTitle)
                .setSummaryText(winnerSubtitle)
                .also { inbox ->
                    events.forEach { ev ->
                        val lineTitle = CameraPriorityMatcher.formatEventLabel(ev)
                        val lineCaption = CameraPriorityMatcher.stripAnkerEufy(ev.caption)
                        inbox.addLine(if (lineCaption.isNotEmpty()) "$lineTitle: $lineCaption" else lineTitle)
                    }
                }
        }

        val fallbackBuilder = NotificationCompat.Builder(context, CHANNEL_BUNDLED_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_eufyalert)
            .setColor(ContextCompat.getColor(context, R.color.notification_accent))
            .setContentTitle(summaryTitle)
            .setContentText(contentText)
            .setWhen(receivedAtMillis)
            .setShowWhen(true)
            .setPriority(
                if (silentUpdate) NotificationCompat.PRIORITY_DEFAULT else NotificationCompat.PRIORITY_HIGH
            )
            .setOnlyAlertOnce(silentUpdate)
            .setSilent(silentUpdate)
            .setCategory(NotificationCompat.CATEGORY_EVENT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(false)
            .setContentIntent(winnerPendingIntent)
            .setStyle(fallbackStyle)
            .apply {
                if (!isEndedRinging) {
                    addAction(
                        0,
                        context.getString(R.string.notif_action_view_timeline),
                        fallbackBundlePendingIntent
                    )
                }
            }

        val manager = NotificationManagerCompat.from(context)
        return try {
            manager.notify(safeNotifId, customBuilder.build())
            Log.i(
                TAG,
                "Posted single custom notification id=$safeNotifId mode=${plan.mode} totalEvents=${events.size} visibleOthers=${visibleOthers.size} overflow=${plan.overflowCount} silent=$silentUpdate"
            )
            com.example.data.DiagnosticLogger.log(
                context,
                "POST",
                "bundle=${bundle.id} notifId=$safeNotifId events=${events.size} silent=$silentUpdate mode=${plan.mode} fallback=false"
            )
            true
        } catch (e: Exception) {
            Log.w(TAG, "Custom notification failed; retrying BigPictureStyle fallback", e)
            try {
                manager.notify(safeNotifId, fallbackBuilder.build())
                com.example.data.DiagnosticLogger.log(
                    context,
                    "POST",
                    "bundle=${bundle.id} notifId=$safeNotifId events=${events.size} silent=$silentUpdate mode=fallback fallback=true"
                )
                true
            } catch (fallbackErr: Exception) {
                Log.e(TAG, "Failed posting notification id=$safeNotifId", fallbackErr)
                com.example.data.DiagnosticLogger.log(
                    context,
                    "POST_FAIL",
                    "bundle=${bundle.id} notifId=$safeNotifId silent=$silentUpdate"
                )
                false
            }
        }
    }

    private fun cancelLegacyGroupChildren(groupKey: String, keepId: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val systemManager = context.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            systemManager.activeNotifications.forEach { sbn ->
                if (sbn.notification.group == groupKey && sbn.id != keepId) {
                    systemManager.cancel(sbn.tag, sbn.id)
                    com.example.data.DiagnosticLogger.log(
                        context,
                        "CANCEL",
                        "notifId=${sbn.id} source=legacy_group"
                    )
                }
            }
        }
    }

    fun cancelBundleNotification(notificationId: Int) {
        if (notificationId == 0) return
        val safeNotifId = safeNotificationId(notificationId)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val systemManager = context.getSystemService(NotificationManager::class.java)
                val groupKey = systemManager?.activeNotifications
                    ?.firstOrNull { it.id == safeNotifId }
                    ?.notification?.group
                if (groupKey != null && groupKey.startsWith(LEGACY_GROUP_KEY_PREFIX)) {
                    systemManager.activeNotifications.forEach { sbn ->
                        if (sbn.notification.group == groupKey) {
                            systemManager.cancel(sbn.tag, sbn.id)
                            com.example.data.DiagnosticLogger.log(
                                context,
                                "CANCEL",
                                "notifId=${sbn.id} source=bundle_legacy_group"
                            )
                        }
                    }
                    return@runCatching
                }
            }
            NotificationManagerCompat.from(context).cancel(safeNotifId)
            com.example.data.DiagnosticLogger.log(
                context,
                "CANCEL",
                "notifId=$safeNotifId source=bundle"
            )
        }
    }

    /**
     * Returns notification IDs for EufyAlert bundle notifications currently showing in the shade
     * according to [NotificationManager.getActiveNotifications].
     * Returns an empty set if unavailable so callers never recreate missing notifications.
     */
    fun getActiveBundleNotificationIds(): Set<Int> {
        val systemManager = context.getSystemService(NotificationManager::class.java) ?: return emptySet()
        return runCatching {
            systemManager.activeNotifications
                .filter { it.packageName == context.packageName && it.tag == null }
                .map { it.id }
                .toSet()
        }.getOrElse { emptySet() }
    }

    /**
     * Silently updates only EufyAlert ringing notifications that are currently showing in the shade.
     * Never recreates notifications that were swiped, cleared, removed by another app, or lost in
     * a restart.
     */
    suspend fun updateActiveRingingNotificationsForIcon(
        bundles: List<BundleWithEvents>,
        ringerIconKey: String,
        maxOtherRows: Int = DEFAULT_MAX_OTHER_ROWS,
        showOverflowLink: Boolean = true,
        compactGridLargeBundles: Boolean = false,
        nowMillis: Long = System.currentTimeMillis()
    ): List<String> {
        val activeIds = getActiveBundleNotificationIds()
        if (activeIds.isEmpty()) return emptyList()

        val updatedBundleIds = mutableListOf<String>()
        bundles
            .filter { item ->
                item.bundle.notificationId != 0 &&
                    item.bundle.status != com.example.data.BundleStatus.DISMISSED &&
                    !item.bundle.isSwiped &&
                    safeNotificationId(item.bundle.notificationId) in activeIds &&
                    item.resolveCoverDisplay(nowMillis).isRinging
            }
            .forEach { item ->
                val notifId = safeNotificationId(item.bundle.notificationId)
                // Re-check right before posting in case the notification was removed concurrently.
                if (notifId !in getActiveBundleNotificationIds()) return@forEach
                val posted = publishBundleNotification(
                    item = item,
                    silentUpdate = true,
                    maxOtherRows = maxOtherRows,
                    showOverflowLink = showOverflowLink,
                    compactGridLargeBundles = compactGridLargeBundles,
                    ringerIconKey = ringerIconKey,
                    nowMillis = nowMillis
                )
                if (posted) {
                    updatedBundleIds.add(item.bundle.id)
                }
            }
        return updatedBundleIds
    }

    /**
     * Silently updates a single ringing bundle notification to "Doorbell was Rung" ONLY if that
     * notification is still active in the shade. Never recreates swiped or removed notifications.
     */
    suspend fun updateEndedRingingNotificationIfActive(
        item: BundleWithEvents,
        ringerIconKey: String,
        maxOtherRows: Int = DEFAULT_MAX_OTHER_ROWS,
        showOverflowLink: Boolean = true,
        compactGridLargeBundles: Boolean = false,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        val bundle = item.bundle
        if (bundle.notificationId == 0 ||
            bundle.status == com.example.data.BundleStatus.DISMISSED ||
            bundle.isSwiped ||
            !bundle.isFollowUpWindowEnded(nowMillis) ||
            !item.resolveCoverDisplay(nowMillis).isRinging
        ) {
            return false
        }
        val notifId = safeNotificationId(bundle.notificationId)
        if (notifId !in getActiveBundleNotificationIds()) return false
        return publishBundleNotification(
            item = item,
            silentUpdate = true,
            maxOtherRows = maxOtherRows,
            showOverflowLink = showOverflowLink,
            compactGridLargeBundles = compactGridLargeBundles,
            ringerIconKey = ringerIconKey,
            nowMillis = nowMillis
        )
    }

    /**
     * Silently updates a bundle notification's cover image ONLY if that notification is currently
     * showing in the shade. Never reposts swiped, dismissed, or removed notifications.
     */
    suspend fun updateBundleCoverSilentlyIfActive(
        item: BundleWithEvents,
        ringerIconKey: String = com.example.data.RingerIconOption.DEFAULT.key,
        maxOtherRows: Int = DEFAULT_MAX_OTHER_ROWS,
        showOverflowLink: Boolean = true,
        compactGridLargeBundles: Boolean = false,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        val bundle = item.bundle
        if (bundle.notificationId == 0 ||
            bundle.status == com.example.data.BundleStatus.DISMISSED ||
            bundle.isSwiped
        ) {
            return false
        }
        val notifId = safeNotificationId(bundle.notificationId)
        if (notifId !in getActiveBundleNotificationIds()) return false
        return publishBundleNotification(
            item = item,
            silentUpdate = true,
            maxOtherRows = maxOtherRows,
            showOverflowLink = showOverflowLink,
            compactGridLargeBundles = compactGridLargeBundles,
            ringerIconKey = ringerIconKey,
            nowMillis = nowMillis
        )
    }

    fun tryOpenSourceApp(packageName: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun RemoteViews.bindHeader(
        title: String,
        subtitle: String,
        timeText: String,
        coverThumb: Bitmap?,
        pendingIntent: PendingIntent,
        isRinging: Boolean = false,
        ringerIconRes: Int = R.drawable.ic_ringing_finger
    ) {
        setViewVisibility(R.id.notif_ringing_icon, if (isRinging) View.VISIBLE else View.GONE)
        if (isRinging) {
            setImageViewResource(R.id.notif_ringing_icon, ringerIconRes)
        }
        setTextViewText(R.id.notif_title, title)
        if (subtitle.isNotEmpty()) {
            setViewVisibility(R.id.notif_subtitle, View.VISIBLE)
            setTextViewText(R.id.notif_subtitle, subtitle)
        } else {
            setViewVisibility(R.id.notif_subtitle, View.GONE)
        }
        setTextViewText(R.id.notif_time, timeText)
        if (coverThumb != null) {
            setImageViewBitmap(R.id.notif_cover_thumb, coverThumb)
        } else {
            setImageViewResource(R.id.notif_cover_thumb, R.drawable.ic_stat_eufyalert)
        }
        setOnClickPendingIntent(R.id.notif_header, pendingIntent)
    }

    private fun formatCompactGridLabel(ev: CameraEventEntity): String =
        CameraPriorityMatcher.formatEventLabel(ev)

    private fun toBinderSafeBitmap(bitmap: Bitmap): Bitmap {
        if (bitmap.config == Bitmap.Config.RGB_565 || bitmap.hasAlpha()) {
            return bitmap
        }
        return bitmap.copy(Bitmap.Config.RGB_565, false)?.also {
            if (it !== bitmap) bitmap.recycle()
        } ?: bitmap
    }

    companion object {
        fun safeNotificationId(rawNotificationId: Int): Int =
            (rawNotificationId and 0x7FFFFFFF).coerceAtLeast(1000)
    }
}
