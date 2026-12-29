package com.example.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation

enum class ThumbnailPriority(val label: String, val shortLabel: String, val description: String) {
    PRIORITY_ORDER(
        label = "Device Title Order",
        shortLabel = "Device Order",
        description = "Pick the notification thumbnail matching the highest-ranked device title in your list (cameras, door sensors, alarms, etc.)."
    ),
    LATEST(
        label = "Most Recent Alert",
        shortLabel = "Latest",
        description = "Always display the newest notification captured in the bundling window."
    )
}

enum class BundleStatus {
    COLLECTING,
    READY,
    DISMISSED
}

enum class AppIconKey(val displayName: String) {
    EUFY("Eufy Security"),
    RING("Ring"),
    ARLO("Arlo"),
    GOOGLE_HOME("Google Home"),
    MESSAGES("Messages")
}

@Entity(tableName = "camera_priorities")
data class CameraPriorityEntity(
    @PrimaryKey val id: String,
    val title: String,
    val sortOrder: Int,
    val enabled: Boolean = true
)

@Entity(tableName = "app_rules")
data class AppRuleEntity(
    @PrimaryKey val id: String,
    val appName: String,
    val packageName: String,
    val iconKey: AppIconKey = AppIconKey.EUFY,
    val accentHex: Long = 0xFF14C8F8,
    val enabled: Boolean = true,
    val windowSeconds: Int = 60,
    val minEventsToBundle: Int = 2,
    val thumbnailPriority: ThumbnailPriority = ThumbnailPriority.PRIORITY_ORDER,
    val autoNotify: Boolean = true,
    val showFullCollapsedImage: Boolean = true
)

object BundleReasons {
    const val SWIPED_AWAY = "Swiped away"
    const val CLEARED_ALL = "Cleared with Clear all"
    const val FOLLOW_UP_WINDOW_ENDED = "Follow-up window ended"
    const val DISMISSED_IN_APP = "Dismissed in app"

    const val REMOVED_BY_SYSTEM_PREFIX = "Removed by system or another app"

    fun removedBySystemOrOtherApp(reason: Int): String =
        "$REMOVED_BY_SYSTEM_PREFIX (reason $reason)"

    fun isRemovedBySystem(reason: String): Boolean =
        reason.startsWith(REMOVED_BY_SYSTEM_PREFIX)
}

@Entity(
    tableName = "alert_bundles",
    indices = [Index("ruleId"), Index("status"), Index("updatedAtMillis")]
)
data class AlertBundleEntity(
    @PrimaryKey val id: String,
    val ruleId: String,
    val appName: String,
    val packageName: String,
    val iconKey: AppIconKey = AppIconKey.EUFY,
    val accentHex: Long = 0xFF14C8F8,
    val title: String,
    val movementSummary: String,
    val selectionRationale: String,
    val status: BundleStatus = BundleStatus.READY,
    val windowSeconds: Int = 60,
    val windowEndsAtMillis: Long = 0L,
    val startedAtMillis: Long,
    val updatedAtMillis: Long,
    val bestEventId: String? = null,
    val isManualCover: Boolean = false,
    val isExpanded: Boolean = false,
    val isShadeExpanded: Boolean = false,
    val notificationId: Int = 0,
    val extendUntilMillis: Long = 0L,
    val isSwiped: Boolean = false,
    val statusReason: String = "",
    val statusReasonAtMillis: Long = 0L,
    val hasPostedNotification: Boolean = false
) {
    /**
     * Resolves the display reason and timestamp for the Bundles tab.
     * Persisted swipe/clear/dismiss reasons take priority; otherwise a READY bundle whose
     * follow-up window has elapsed displays "Follow-up window ended" at extendUntilMillis.
     */
    fun resolveStatusReason(nowMillis: Long): Pair<String, Long>? {
        if (statusReason.isNotBlank()) {
            return statusReason to (statusReasonAtMillis.takeIf { it > 0L } ?: updatedAtMillis)
        }
        if (isFollowUpWindowEnded(nowMillis)) {
            return BundleReasons.FOLLOW_UP_WINDOW_ENDED to extendUntilMillis
        }
        return null
    }

    fun isFollowUpWindowEnded(nowMillis: Long): Boolean =
        status == BundleStatus.READY && extendUntilMillis > 0L && nowMillis >= extendUntilMillis
}

@Entity(
    tableName = "camera_events",
    foreignKeys = [
        ForeignKey(
            entity = AlertBundleEntity::class,
            parentColumns = ["id"],
            childColumns = ["bundleId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("bundleId"), Index("capturedAtMillis")]
)
data class CameraEventEntity(
    @PrimaryKey val id: String,
    val bundleId: String,
    val cameraZone: String, // Notification title, e.g. "Walkway", "Doorbell", "Patio"
    val caption: String,
    val imageRef: String,
    val capturedAtMillis: Long,
    val priorityRank: Int = 0, // 1-based match position in user's device title list; 0 = unmatched
    val matchLabel: String = "",
    val sourceKey: String = "", // System StatusBarNotification key for update deduplication
    val searchText: String = "", // Full combined notification text (title, body, big text, subtext, lines)
    val waveNumber: Int = 0, // Monotonic burst/wave counter so follow-up bursts never collapse into earlier ones
    val lastPostTimeMillis: Long = 0L, // Latest Android StatusBarNotification.postTime captured for this event (0 = unknown)
    val faceScanStatus: String = FaceScanStatus.UNSCANNED.name,
    val faceFound: Boolean = false,
    val faceScore: Float = 0f,
    val faceCount: Int = 0
)

data class BundleWithEvents(
    @Embedded val bundle: AlertBundleEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "bundleId"
    )
    val events: List<CameraEventEntity>
) {
    val sortedEvents: List<CameraEventEntity>
        get() = events.sortedBy { it.capturedAtMillis }

    val isSimulated: Boolean
        get() = events.isNotEmpty() && events.all { it.sourceKey.isBlank() }

    val bestEvent: CameraEventEntity?
        get() = sortedEvents.firstOrNull { it.id == bundle.bestEventId }
            ?: sortedEvents.filter { it.priorityRank > 0 && it.imageRef.isNotBlank() }.minByOrNull { it.priorityRank }
            ?: sortedEvents.lastOrNull { it.imageRef.isNotBlank() }
            ?: sortedEvents.filter { it.priorityRank > 0 }.minByOrNull { it.priorityRank }
            ?: sortedEvents.lastOrNull()

    /**
     * Resolves the cover thumbnail, ringing state, and headline title for display without writing
     * anything into any event's imageRef. Uses [CameraPriorityMatcher.resolveBundleDisplay] as the
     * single source of truth shared with notifications, saved bundle titles, and the in-app list.
     */
    fun resolveCoverDisplay(nowMillis: Long = System.currentTimeMillis()): CoverDisplay =
        CameraPriorityMatcher.resolveBundleDisplay(
            events = sortedEvents,
            coverEvent = bestEvent,
            fallbackTitle = bundle.title,
            followUpWindowEnded = bundle.isFollowUpWindowEnded(nowMillis)
        )

    val spanSeconds: Int
        get() {
            if (sortedEvents.size < 2) return 0
            val diff = sortedEvents.last().capturedAtMillis - sortedEvents.first().capturedAtMillis
            return (diff / 1000L).toInt().coerceAtLeast(1)
        }

    val routePath: String
        get() {
            val zones = sortedEvents.map { it.cameraZone }.distinct()
            return zones.joinToString(" → ")
        }

    /**
     * Groups alerts into burst waves (separating explicit follow-up waves first by waveNumber,
     * and also splitting whenever consecutive alerts within the same wave are separated by more
     * than the bundle's base window, minimum 60s). Orders waves newest-first and sorts events
     * inside each wave strictly newest-first (the cover remains the #1 priority pick).
     */
    fun eventWaves(waveGapMillis: Long = defaultWaveGapMillis()): List<EventWave> {
        if (events.isEmpty()) return emptyList()
        val gap = waveGapMillis.coerceAtLeast(60_000L)
        val groupedByWave = events.groupBy { it.waveNumber }
        val resultWaves = mutableListOf<Triple<Int, Long, EventWave>>()

        for ((waveNum, waveGroupEvents) in groupedByWave) {
            val chronological = waveGroupEvents.sortedBy { it.capturedAtMillis }
            val subWaves = mutableListOf<MutableList<CameraEventEntity>>()
            for (ev in chronological) {
                val currentWave = subWaves.lastOrNull()
                if (currentWave == null || ev.capturedAtMillis - currentWave.last().capturedAtMillis > gap) {
                    subWaves.add(mutableListOf(ev))
                } else {
                    currentWave.add(ev)
                }
            }
            for (waveEvents in subWaves) {
                val latestAt = waveEvents.maxOf { it.capturedAtMillis }
                val sortedInWave = waveEvents.sortedByDescending { it.capturedAtMillis }
                resultWaves.add(
                    Triple(
                        waveNum,
                        latestAt,
                        EventWave(
                            startedAtMillis = waveEvents.minOf { it.capturedAtMillis },
                            latestAtMillis = latestAt,
                            events = sortedInWave
                        )
                    )
                )
            }
        }
        return resultWaves
            .sortedWith(compareByDescending<Triple<Int, Long, EventWave>> { it.first }.thenByDescending { it.second })
            .map { it.third }
    }

    fun waveSortedEvents(waveGapMillis: Long = defaultWaveGapMillis()): List<CameraEventEntity> =
        events.sortedByDescending { it.capturedAtMillis }

    fun waveSortedOtherEvents(waveGapMillis: Long = defaultWaveGapMillis()): List<CameraEventEntity> {
        val winnerId = bestEvent?.id
        return events
            .filterNot { it.id == winnerId }
            .sortedByDescending { it.capturedAtMillis }
    }

    private fun defaultWaveGapMillis(): Long =
        bundle.windowSeconds.coerceAtLeast(60) * 1000L
}

data class EventWave(
    val startedAtMillis: Long,
    val latestAtMillis: Long,
    val events: List<CameraEventEntity>
)

data class CoverDisplay(
    val coverEvent: CameraEventEntity?,
    val ringingEvent: CameraEventEntity?,
    val isRinging: Boolean,
    val title: String,
    val imageRef: String,
    val borrowedFromDevice: String? = null
) {
    val isBorrowed: Boolean
        get() = borrowedFromDevice != null
}

data class PrioritySelectionResult(
    val bestEventId: String,
    val movementSummary: String,
    val selectionRationale: String,
    val updatedEvents: List<CameraEventEntity>,
    val eventReasons: Map<String, String> = emptyMap()
)

object CameraPriorityMatcher {
    val defaultCameraTitles: List<String> = listOf(
        "Dining Room",
        "Walkway",
        "Doorbell",
        "Front Yard",
        "Patio",
        "Backyard",
        "Extra Camera"
    )

    fun defaultEntities(): List<CameraPriorityEntity> = defaultCameraTitles.mapIndexed { index, title ->
        CameraPriorityEntity(
            id = "cam_${title.lowercase().replace(" ", "_")}",
            title = title,
            sortOrder = index,
            enabled = true
        )
    }

    private val whitespaceRegex = Regex("\\s+")
    private val ankerEufyRegex = Regex(
        "(?:\\s*[-–—·•|:,]\\s*)?\\b(?:anker\\s+eufy|eufy\\s+security|human\\s+alert)\\b(?:\\s*[-–—·•|:,]\\s*)?",
        RegexOption.IGNORE_CASE
    )
    private val emptyParensRegex = Regex("\\(\\s*\\)")
    private val edgeSeparatorsRegex = Regex("^[\\s\\-–—·•|:,]+|[\\s\\-–—·•|:,]+$")
    private val rankTokenRegex = Regex("#\\d+\\s*(?:[·•:-]\\s*)?")

    private fun normalizeText(value: String): String =
        value.trim().lowercase(java.util.Locale.ROOT).replace(whitespaceRegex, " ")

    private fun compileWholePhraseRegex(phrase: String): Regex {
        val pattern = normalizeText(phrase)
            .split(whitespaceRegex)
            .joinToString("\\s+") { Regex.escape(it) }
        return Regex("(?<!\\p{L}|\\p{N})$pattern(?!\\p{L}|\\p{N})", RegexOption.IGNORE_CASE)
    }

    fun stripAnkerEufy(value: String): String {
        if (value.isBlank()) return ""
        return ankerEufyRegex.replace(value, " ")
            .replace(emptyParensRegex, " ")
            .replace(whitespaceRegex, " ")
            .replace(edgeSeparatorsRegex, "")
            .trim()
    }

    fun stripRankPrefix(value: String): String {
        if (value.isBlank()) return ""
        return rankTokenRegex.replace(value, "")
            .replace(whitespaceRegex, " ")
            .trim()
    }

    fun isRinging(title: String, caption: String, searchText: String): Boolean {
        val combined = normalizeText("$title $caption $searchText")
        return combined.contains("ringing")
    }

    fun isRingingEvent(event: CameraEventEntity): Boolean =
        isRinging(event.cameraZone, event.caption, event.searchText)

    fun cleanDisplayTitle(raw: String): String {
        val stripped = stripRankPrefix(stripAnkerEufy(raw))
        if (stripped.isNotEmpty()) return stripped
        return stripRankPrefix(raw.trim())
    }

    private fun extractMatchedTitle(matchLabel: String): String? {
        if (matchLabel.isBlank()) return null
        val raw = when {
            matchLabel.contains(" · ") -> matchLabel.substringAfter(" · ").trim()
            matchLabel.startsWith("Ringing #1 ", ignoreCase = true) ->
                matchLabel.substringAfter("Ringing #1 ").trim()
            matchLabel.startsWith("Ringing ", ignoreCase = true) ->
                matchLabel.substringAfter("Ringing ").trim()
            else -> matchLabel
        }
        val cleaned = cleanDisplayTitle(raw)
        return cleaned.takeIf { it.isNotEmpty() && !it.equals("Unranked", ignoreCase = true) }
    }

    /**
     * Formats the concise label for a winning or listed event using only the matched
     * device name, or the original notification title if no device name matched.
     * Ringing alerts keep the "Ringing " prefix before the device name.
     */
    fun formatEventLabel(event: CameraEventEntity, matchedTitle: String? = null): String {
        val cleanMatched = matchedTitle?.let(::cleanDisplayTitle)?.takeIf { it.isNotEmpty() }
            ?: extractMatchedTitle(event.matchLabel)
        val baseLabel = if (cleanMatched != null && !cleanMatched.equals("Alert", ignoreCase = true)) {
            cleanMatched
        } else {
            val fromZone = cleanDisplayTitle(event.cameraZone)
            fromZone.ifEmpty { cleanMatched.orEmpty() }
        }
        if (isRingingEvent(event)) {
            return when {
                baseLabel.isEmpty() -> "Ringing"
                baseLabel.startsWith("Ringing ", ignoreCase = true) -> baseLabel
                else -> "Ringing $baseLabel"
            }
        }
        return baseLabel
    }

    fun formatHeadlineForBest(event: CameraEventEntity?): String {
        if (event == null) return ""
        return formatEventLabel(event)
    }

    const val DOORBELL_WAS_RUNG_TITLE = "Doorbell was Rung"

    private val leadingRingingRegex = Regex("^ringing\\s+", RegexOption.IGNORE_CASE)

    /**
     * Canonical normalized device name for matching a ringing doorbell alert with non-ringing
     * alerts from the exact same doorbell. Strips "Anker"/"Eufy", rank prefixes, and leading
     * "Ringing " so "Ringing Doorbell" matches "Doorbell" without ever matching another camera.
     */
    fun deviceMatchKey(event: CameraEventEntity): String {
        val fromMatch = extractMatchedTitle(event.matchLabel)
            ?.takeIf { !it.equals("Alert", ignoreCase = true) && !it.equals("Ringing", ignoreCase = true) }
        val rawBase = fromMatch ?: cleanDisplayTitle(event.cameraZone)
        val withoutRinging = leadingRingingRegex.replace(rawBase.trim(), "").trim()
        val normalized = normalizeText(withoutRinging)
        return normalized.takeIf { it.isNotEmpty() && it != "ringing" && it != "unranked" && it != "alert" }.orEmpty()
    }

    /**
     * Finds the non-ringing alert from the exact same doorbell that is closest in time to
     * [ringingEvent]. Never returns an event from a different camera or another ringing event.
     * Ties prefer the newer event.
     */
    fun findClosestSameDoorbellNonRingingEvent(
        events: List<CameraEventEntity>,
        ringingEvent: CameraEventEntity
    ): CameraEventEntity? {
        val targetKey = deviceMatchKey(ringingEvent)
        if (targetKey.isEmpty()) return null
        return events
            .filter { ev ->
                ev.id != ringingEvent.id &&
                    !isRingingEvent(ev) &&
                    deviceMatchKey(ev) == targetKey
            }
            .minWithOrNull(
                compareBy<CameraEventEntity> { kotlin.math.abs(it.capturedAtMillis - ringingEvent.capturedAtMillis) }
                    .thenByDescending { it.capturedAtMillis }
            )
    }

    /**
     * Picks the primary ringing event when any event in [events] is ringing.
     * Prefers an explicit Doorbell match, then an event that already has a thumbnail,
     * then highest device priority rank, then most recent timestamp.
     */
    fun findPrimaryRingingEvent(events: List<CameraEventEntity>): CameraEventEntity? {
        val ringingCandidates = events.filter(::isRingingEvent)
        if (ringingCandidates.isEmpty()) return null
        return ringingCandidates
            .sortedWith(
                compareByDescending<CameraEventEntity> { ev ->
                    val text = normalizeText("${ev.cameraZone} ${ev.caption} ${ev.searchText} ${ev.matchLabel}")
                    text.contains("doorbell")
                }
                    .thenByDescending { it.imageRef.isNotBlank() }
                    .thenBy { if (it.priorityRank > 0) it.priorityRank else Int.MAX_VALUE }
                    .thenByDescending { it.capturedAtMillis }
            )
            .first()
    }

    /**
     * Single source of truth for a bundle's ringing state, displayed title, cover thumbnail,
     * and optional borrowed-picture attribution across saved bundle titles, notifications
     * (collapsed, full collapsed, expanded, grid), and the in-app bundle list.
     *
     * Rules:
     * 1. If ANY event in [events] is ringing, [CoverDisplay.isRinging] is true and
     *    [CoverDisplay.title] uses the primary ringing device's label (preferring doorbell),
     *    or [DOORBELL_WAS_RUNG_TITLE] once [followUpWindowEnded] is true,
     *    even if a different event (or manual cover pick) supplies the picture.
     * 2. Thumbnail uses [coverEvent]'s own picture when present; otherwise, when ringing,
     *    borrows from the highest-ranked other device in device priority order with a picture,
     *    falling back to the latest available picture, then blank (placeholder).
     */
    fun resolveBundleDisplay(
        events: List<CameraEventEntity>,
        coverEvent: CameraEventEntity?,
        fallbackTitle: String = "",
        followUpWindowEnded: Boolean = false
    ): CoverDisplay {
        val primaryRinging = findPrimaryRingingEvent(events)
        val isRinging = if (events.isNotEmpty()) {
            primaryRinging != null
        } else {
            fallbackTitle.contains("ringing", ignoreCase = true)
        }
        val title = when {
            primaryRinging != null && followUpWindowEnded -> DOORBELL_WAS_RUNG_TITLE
            primaryRinging != null -> formatEventLabel(primaryRinging)
            else -> formatHeadlineForBest(coverEvent)
        }.ifBlank { cleanDisplayTitle(fallbackTitle) }

        if (coverEvent == null) {
            return CoverDisplay(
                coverEvent = null,
                ringingEvent = primaryRinging,
                isRinging = isRinging,
                title = title,
                imageRef = ""
            )
        }
        if (coverEvent.imageRef.isNotBlank()) {
            return CoverDisplay(
                coverEvent = coverEvent,
                ringingEvent = primaryRinging,
                isRinging = isRinging,
                title = title,
                imageRef = coverEvent.imageRef
            )
        }
        if (!isRinging) {
            return CoverDisplay(
                coverEvent = coverEvent,
                ringingEvent = null,
                isRinging = false,
                title = title,
                imageRef = ""
            )
        }
        val otherWithImage = events
            .sortedBy { it.capturedAtMillis }
            .filter { it.id != coverEvent.id && it.imageRef.isNotBlank() }
        val donor = otherWithImage
            .filter { it.priorityRank > 0 }
            .sortedWith(compareBy<CameraEventEntity> { it.priorityRank }.thenByDescending { it.capturedAtMillis })
            .firstOrNull()
            ?: otherWithImage.lastOrNull()
        if (donor == null) {
            return CoverDisplay(
                coverEvent = coverEvent,
                ringingEvent = primaryRinging,
                isRinging = true,
                title = title,
                imageRef = ""
            )
        }
        val donorLabel = (extractMatchedTitle(donor.matchLabel)
            ?: cleanDisplayTitle(donor.cameraZone))
            .takeIf { it.isNotBlank() }
        return CoverDisplay(
            coverEvent = coverEvent,
            ringingEvent = primaryRinging,
            isRinging = true,
            title = title,
            imageRef = donor.imageRef,
            borrowedFromDevice = donorLabel
        )
    }

    fun resolveBundleTitle(
        events: List<CameraEventEntity>,
        coverEvent: CameraEventEntity?,
        fallbackTitle: String = ""
    ): String = resolveBundleDisplay(events, coverEvent, fallbackTitle).title

    fun formatCoverSubtitle(event: CameraEventEntity?, borrowedFromDevice: String? = null): String {
        val base = stripAnkerEufy(event?.caption.orEmpty())
        val borrowedNote = borrowedFromDevice?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { "Picture from $it" }
        return when {
            base.isNotEmpty() && borrowedNote != null -> "$base\n$borrowedNote"
            borrowedNote != null -> borrowedNote
            else -> base
        }
    }

    /**
     * Matches enabled device priority titles case-insensitively across the entire notification
     * (title, body text, expanded big text, subtext, summary text, and text lines).
     * Exact title matches take precedence, then highest-priority match anywhere inside the text.
     */
    fun findMatch(
        notificationTitle: String,
        fullNotificationText: String,
        orderedPriorities: List<CameraPriorityEntity>
    ): Pair<Int, CameraPriorityEntity>? {
        val normTitle = normalizeText(notificationTitle)
        val normFull = normalizeText("$notificationTitle $fullNotificationText")
        if (normTitle.isEmpty() && normFull.isEmpty()) return null

        val enabledSorted = orderedPriorities
            .filter { it.enabled }
            .sortedBy { it.sortOrder }

        // Pass 1: exact case-insensitive title match
        if (normTitle.isNotEmpty()) {
            enabledSorted.forEachIndexed { index, priority ->
                val key = normalizeText(priority.title)
                if (key.isNotEmpty() && normTitle == key) {
                    return (index + 1) to priority
                }
            }
        }

        // Pass 2: case-insensitive whole-word/phrase match anywhere inside the entire notification
        // (title, body sentence, big text, subtext, summary, multi-line extras), checked in priority order.
        enabledSorted.forEachIndexed { index, priority ->
            val key = normalizeText(priority.title)
            if (key.isNotEmpty() && compileWholePhraseRegex(key).containsMatchIn(normFull)) {
                return (index + 1) to priority
            }
        }
        return null
    }

    private data class FacePickResult(
        val winner: CameraEventEntity,
        val reasons: Map<String, String>,
        val summaryNote: String
    )

    private fun isSameCamera(a: CameraEventEntity, b: CameraEventEntity): Boolean {
        val keyA = deviceMatchKey(a)
        val keyB = deviceMatchKey(b)
        return if (keyA.isNotEmpty() && keyB.isNotEmpty()) {
            keyA == keyB
        } else {
            a.cameraZone.trim().equals(b.cameraZone.trim(), ignoreCase = true)
        }
    }

    private fun selectBestFaceEvent(candidates: List<CameraEventEntity>): FacePickResult? {
        if (candidates.isEmpty()) return null
        val ordered = candidates.sortedBy { it.capturedAtMillis }
        var winner = ordered.first()
        var winnerScore = if (winner.faceFound) winner.faceScore else 0f

        for (i in 1 until ordered.size) {
            val ev = ordered[i]
            val score = if (ev.faceFound) ev.faceScore else 0f
            // Replace cover strictly only when a newer picture scores higher.
            if (score > winnerScore) {
                winner = ev
                winnerScore = score
            }
        }

        val anyFaceFound = ordered.any { it.faceFound }
        val anyFailed = ordered.any { it.faceScanStatus == FaceScanStatus.FAILED.name }
        val anyUnscanned = ordered.any { it.faceScanStatus == FaceScanStatus.UNSCANNED.name }
        val reasons = LinkedHashMap<String, String>()

        if (!anyFaceFound) {
            val winnerReason = when {
                ordered.size == 1 && anyFailed -> "Only picture (face scan failed)."
                ordered.size == 1 && anyUnscanned -> "Only picture (not scanned yet)."
                ordered.size == 1 -> "Only picture from this camera."
                anyUnscanned -> "First picture kept (face scan pending)."
                anyFailed -> "First picture kept (no faces found; some scans failed)."
                else -> "First picture kept (no faces found)."
            }
            ordered.forEach { ev ->
                reasons[ev.id] = when {
                    ev.id == winner.id -> winnerReason
                    ev.faceScanStatus == FaceScanStatus.FAILED.name -> "Face scan failed — kept earlier cover."
                    ev.faceScanStatus == FaceScanStatus.UNSCANNED.name -> "Face scan pending — kept earlier cover."
                    else -> "No face found — kept first picture."
                }
            }
            return FacePickResult(
                winner = winner,
                reasons = reasons,
                summaryNote = if (ordered.size > 1) " (no faces found, kept first)" else ""
            )
        }

        val runnerUpScore = ordered
            .filter { it.id != winner.id && it.faceFound }
            .maxOfOrNull { it.faceScore } ?: 0f
        val tiedCount = ordered.count { it.id != winner.id && it.faceFound && it.faceScore == winnerScore }
        val winnerFmt = FaceScorer.formatScore(winnerScore)
        val runnerUpFmt = FaceScorer.formatScore(runnerUpScore)

        ordered.forEach { ev ->
            reasons[ev.id] = when {
                ev.id == winner.id && tiedCount > 0 ->
                    "Tie at $winnerFmt — kept earlier picture."
                ev.id == winner.id && runnerUpScore > 0f ->
                    "Highest face score ($winnerFmt vs $runnerUpFmt)."
                ev.id == winner.id ->
                    "Only picture with a face (score $winnerFmt)."
                ev.faceScanStatus == FaceScanStatus.FAILED.name ->
                    "Face scan failed — cover has score $winnerFmt."
                !ev.faceFound ->
                    "No face found — cover has score $winnerFmt."
                ev.faceScore == winnerScore ->
                    "Tied at ${FaceScorer.formatScore(ev.faceScore)} — earlier picture kept."
                else ->
                    "Lower face score (${FaceScorer.formatScore(ev.faceScore)} vs $winnerFmt)."
            }
        }
        return FacePickResult(
            winner = winner,
            reasons = reasons,
            summaryNote = " (face score $winnerFmt)"
        )
    }

    fun selectCover(
        events: List<CameraEventEntity>,
        orderedPriorities: List<CameraPriorityEntity>,
        mode: ThumbnailPriority,
        preferFacesForCover: Boolean = false
    ): PrioritySelectionResult {
        val sorted = events.sortedBy { it.capturedAtMillis }
        val matchedTitlesByEventId = mutableMapOf<String, String>()
        val rankedEvents = sorted.map { ev ->
            val fullText = buildString {
                if (ev.caption.isNotBlank()) append(ev.caption).append(' ')
                if (ev.searchText.isNotBlank()) append(ev.searchText)
            }
            val match = findMatch(ev.cameraZone, fullText, orderedPriorities)
            if (match != null) {
                val (rank, priority) = match
                matchedTitlesByEventId[ev.id] = priority.title
                ev.copy(
                    priorityRank = rank,
                    matchLabel = priority.title
                )
            } else {
                ev.copy(
                    priorityRank = 0,
                    matchLabel = "Unranked"
                )
            }
        }

        fun displayName(ev: CameraEventEntity): String =
            matchedTitlesByEventId[ev.id] ?: ev.cameraZone

        val route = rankedEvents.map(::displayName).distinct().joinToString(" → ")
        val spanSec = if (rankedEvents.size >= 2) {
            ((rankedEvents.last().capturedAtMillis - rankedEvents.first().capturedAtMillis) / 1000L)
                .toInt()
                .coerceAtLeast(1)
        } else 0
        val spanNote = if (spanSec > 0) " within ${spanSec}s" else ""
        val summary = "${rankedEvents.size} notifications from $route$spanNote."

        val hasThumbnail: (CameraEventEntity) -> Boolean = { it.imageRef.isNotBlank() }
        val anyEventHasThumbnail = rankedEvents.any(hasThumbnail)

        fun buildNonFaceReasons(
            allEvents: List<CameraEventEntity>,
            winnerId: String,
            winnerReason: String
        ): Map<String, String> = allEvents.associate { ev ->
            ev.id to when {
                ev.id == winnerId -> winnerReason
                !hasThumbnail(ev) -> "No picture."
                else -> "Face preference off — not selected."
            }
        }

        fun buildFaceReasonsWithOtherCameras(
            allEvents: List<CameraEventEntity>,
            anchor: CameraEventEntity,
            facePick: FacePickResult
        ): Map<String, String> = allEvents.associate { ev ->
            ev.id to (facePick.reasons[ev.id] ?: when {
                !hasThumbnail(ev) -> "No picture."
                !isSameCamera(ev, anchor) -> "Different camera (not compared)."
                else -> "Not selected."
            })
        }

        // Automatic override: if any notification contains the word "Ringing", promote it to #1
        // (preferring an explicit Doorbell match, then one that already has a thumbnail), even when
        // it has no thumbnail. Borrowed cover images are resolved for display only.
        val ringingWinner = findPrimaryRingingEvent(rankedEvents)
        if (ringingWinner != null) {
            val matchedForWinner = matchedTitlesByEventId[ringingWinner.id]
            val ringLabel = matchedForWinner?.takeIf { it.isNotBlank() }
                ?: cleanDisplayTitle(ringingWinner.cameraZone)
            val headline = when {
                ringLabel.isEmpty() -> "Ringing"
                ringLabel.startsWith("Ringing ", ignoreCase = true) -> ringLabel
                else -> "Ringing $ringLabel"
            }
            val promotedEvents = rankedEvents.map { ev ->
                if (ev.id == ringingWinner.id) {
                    ev.copy(
                        priorityRank = 1,
                        matchLabel = headline
                    )
                } else {
                    ev
                }
            }
            val ringingCameraCandidates = if (preferFacesForCover && hasThumbnail(ringingWinner)) {
                promotedEvents.filter { isRingingEvent(it) && hasThumbnail(it) && isSameCamera(it, ringingWinner) }
            } else {
                emptyList()
            }
            val facePick = if (ringingCameraCandidates.isNotEmpty()) {
                selectBestFaceEvent(ringingCameraCandidates)
            } else null
            val chosenRinging = facePick?.winner ?: ringingWinner
            val finalPromoted = promotedEvents.map { ev ->
                if (ev.id == chosenRinging.id) {
                    ev.copy(priorityRank = 1, matchLabel = headline)
                } else if (ev.id == ringingWinner.id && ev.id != chosenRinging.id) {
                    val originalMatch = matchedTitlesByEventId[ev.id]
                    ev.copy(
                        priorityRank = rankedEvents.firstOrNull { it.id == ev.id }?.priorityRank ?: ev.priorityRank,
                        matchLabel = originalMatch ?: "Unranked"
                    )
                } else {
                    ev
                }
            }
            val others = rankedEvents
                .filterNot { it.id == chosenRinging.id }
                .map(::displayName)
                .distinct()
            val overNote = if (others.isNotEmpty()) {
                " over ${others.joinToString(", ")}"
            } else ""
            val eventReasons = if (facePick != null) {
                buildFaceReasonsWithOtherCameras(finalPromoted, ringingWinner, facePick)
            } else {
                buildNonFaceReasons(
                    finalPromoted,
                    chosenRinging.id,
                    "Ringing alert · $headline prioritized."
                )
            }
            return PrioritySelectionResult(
                bestEventId = chosenRinging.id,
                movementSummary = summary,
                selectionRationale = "Ringing alert · $headline chosen$overNote${facePick?.summaryNote.orEmpty()}.",
                updatedEvents = finalPromoted,
                eventReasons = eventReasons
            )
        }

        if (mode == ThumbnailPriority.LATEST) {
            val latest = rankedEvents.lastOrNull(hasThumbnail) ?: rankedEvents.last()
            val skippedNote = if (latest.id != rankedEvents.last().id) {
                " (${displayName(rankedEvents.last())} had no thumbnail)"
            } else ""
            if (preferFacesForCover && hasThumbnail(latest)) {
                val cameraPictures = rankedEvents.filter { hasThumbnail(it) && isSameCamera(it, latest) }
                val facePick = selectBestFaceEvent(cameraPictures)
                if (facePick != null) {
                    return PrioritySelectionResult(
                        bestEventId = facePick.winner.id,
                        movementSummary = summary,
                        selectionRationale = "Most recent rule · ${displayName(facePick.winner)} chosen${facePick.summaryNote}$skippedNote.",
                        updatedEvents = rankedEvents,
                        eventReasons = buildFaceReasonsWithOtherCameras(rankedEvents, latest, facePick)
                    )
                }
            }
            return PrioritySelectionResult(
                bestEventId = latest.id,
                movementSummary = summary,
                selectionRationale = "Most recent rule · Showing latest notification (${displayName(latest)})$skippedNote.",
                updatedEvents = rankedEvents,
                eventReasons = buildNonFaceReasons(
                    rankedEvents,
                    latest.id,
                    "Face preference off — most recent notification."
                )
            )
        }

        // First follow device priority order among notifications that actually retrieved a thumbnail.
        val rankedByOrder = rankedEvents
            .filter { it.priorityRank > 0 }
            .sortedWith(compareBy<CameraEventEntity> { it.priorityRank }.thenByDescending { it.capturedAtMillis })

        val cameraAnchor = rankedByOrder.firstOrNull(hasThumbnail)
            ?: if (!anyEventHasThumbnail) rankedByOrder.firstOrNull() else null

        return if (cameraAnchor != null) {
            val facePick = if (preferFacesForCover && hasThumbnail(cameraAnchor)) {
                val cameraPictures = rankedEvents.filter { hasThumbnail(it) && isSameCamera(it, cameraAnchor) }
                selectBestFaceEvent(cameraPictures)
            } else null
            val winner = facePick?.winner ?: cameraAnchor
            val winnerLabel = displayName(winner)
            val skippedNoThumb = rankedByOrder
                .filter { it.priorityRank < cameraAnchor.priorityRank && !hasThumbnail(it) }
                .map(::displayName)
                .distinct()
            val others = rankedEvents
                .map(::displayName)
                .distinct()
                .filterNot { it.equals(winnerLabel, ignoreCase = true) }
            val overNote = if (others.isNotEmpty()) {
                " over ${others.joinToString(", ")}"
            } else ""
            val fallbackNote = if (skippedNoThumb.isNotEmpty()) {
                " (${skippedNoThumb.joinToString(", ")} had no thumbnail)"
            } else ""
            val eventReasons = if (facePick != null) {
                buildFaceReasonsWithOtherCameras(rankedEvents, cameraAnchor, facePick)
            } else {
                buildNonFaceReasons(
                    rankedEvents,
                    winner.id,
                    "Face preference off — highest priority camera (latest picture)."
                )
            }
            PrioritySelectionResult(
                bestEventId = winner.id,
                movementSummary = summary,
                selectionRationale = "$winnerLabel chosen$overNote${facePick?.summaryNote.orEmpty()}$fallbackNote.",
                updatedEvents = rankedEvents,
                eventReasons = eventReasons
            )
        } else {
            val fallback = rankedEvents.lastOrNull(hasThumbnail) ?: rankedEvents.last()
            val facePick = if (preferFacesForCover && hasThumbnail(fallback)) {
                val cameraPictures = rankedEvents.filter { hasThumbnail(it) && isSameCamera(it, fallback) }
                selectBestFaceEvent(cameraPictures)
            } else null
            val winner = facePick?.winner ?: fallback
            val skippedMatched = rankedByOrder
                .filterNot(hasThumbnail)
                .map(::displayName)
                .distinct()
            val rationale = if (skippedMatched.isNotEmpty()) {
                "${skippedMatched.joinToString(", ")} had no thumbnail · Showing ${displayName(winner)}${facePick?.summaryNote.orEmpty()}."
            } else {
                "No device title matched your list · Showing ${winner.cameraZone}${facePick?.summaryNote.orEmpty()}."
            }
            val eventReasons = if (facePick != null) {
                buildFaceReasonsWithOtherCameras(rankedEvents, fallback, facePick)
            } else {
                buildNonFaceReasons(
                    rankedEvents,
                    winner.id,
                    "Face preference off — most recent picture."
                )
            }
            PrioritySelectionResult(
                bestEventId = winner.id,
                movementSummary = summary,
                selectionRationale = rationale,
                updatedEvents = rankedEvents,
                eventReasons = eventReasons
            )
        }
    }
}
