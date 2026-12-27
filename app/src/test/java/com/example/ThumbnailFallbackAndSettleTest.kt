package com.example

import com.example.data.AlertUpdateMatcher
import com.example.data.CameraEventEntity
import com.example.data.CameraPriorityMatcher
import com.example.data.ThumbnailPriority
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThumbnailFallbackAndSettleTest {

    private val priorities = CameraPriorityMatcher.defaultEntities()
    // Default order: 1 Walkway, 2 Doorbell, 3 Front Yard, 4 Dining Room, 5 Patio, 6 Backyard, 7 Extra Camera

    private fun event(
        id: String,
        zone: String,
        caption: String = "Motion detected",
        imageRef: String = "",
        capturedAtMillis: Long = 1_000L
    ) = CameraEventEntity(
        id = id,
        bundleId = "b1",
        cameraZone = zone,
        caption = caption,
        imageRef = imageRef,
        capturedAtMillis = capturedAtMillis
    )

    @Test
    fun `priority order skips devices without thumbnails and picks next device in order with thumbnail`() {
        val result = CameraPriorityMatcher.selectCover(
            events = listOf(
                event("walk", "Walkway", imageRef = "", capturedAtMillis = 1_000L),
                event("door", "Doorbell", imageRef = "", capturedAtMillis = 2_000L),
                event("yard", "Front Yard", imageRef = "file:///thumbs/yard.jpg", capturedAtMillis = 3_000L),
                event("patio", "Patio", imageRef = "file:///thumbs/patio.jpg", capturedAtMillis = 4_000L)
            ),
            orderedPriorities = priorities,
            mode = ThumbnailPriority.PRIORITY_ORDER
        )

        assertEquals("yard", result.bestEventId)
        assertTrue(result.selectionRationale.contains("Front Yard"))
        assertTrue(result.selectionRationale.contains("Walkway"))
        assertTrue(result.selectionRationale.contains("Doorbell"))
        assertTrue(result.selectionRationale.contains("no thumbnail", ignoreCase = true))
    }

    @Test
    fun `priority order keeps rank 1 device when it has a thumbnail`() {
        val result = CameraPriorityMatcher.selectCover(
            events = listOf(
                event("walk", "Walkway", imageRef = "file:///thumbs/walk.jpg", capturedAtMillis = 1_000L),
                event("door", "Doorbell", imageRef = "file:///thumbs/door.jpg", capturedAtMillis = 2_000L)
            ),
            orderedPriorities = priorities,
            mode = ThumbnailPriority.PRIORITY_ORDER
        )

        assertEquals("walk", result.bestEventId)
    }

    @Test
    fun `priority order falls back to unmatched alert with thumbnail when matched devices have none`() {
        val result = CameraPriorityMatcher.selectCover(
            events = listOf(
                event("walk", "Walkway", imageRef = "", capturedAtMillis = 1_000L),
                event("other", "Side Alley", imageRef = "file:///thumbs/alley.jpg", capturedAtMillis = 2_000L)
            ),
            orderedPriorities = priorities,
            mode = ThumbnailPriority.PRIORITY_ORDER
        )

        assertEquals("other", result.bestEventId)
        assertTrue(result.selectionRationale.contains("Walkway"))
        assertTrue(result.selectionRationale.contains("no thumbnail", ignoreCase = true))
    }

    @Test
    fun `priority order keeps highest ranked device when no event has a thumbnail`() {
        val result = CameraPriorityMatcher.selectCover(
            events = listOf(
                event("patio", "Patio", imageRef = "", capturedAtMillis = 2_000L),
                event("door", "Doorbell", imageRef = "", capturedAtMillis = 1_000L)
            ),
            orderedPriorities = priorities,
            mode = ThumbnailPriority.PRIORITY_ORDER
        )

        assertEquals("door", result.bestEventId)
    }

    @Test
    fun `ringing alert without thumbnail stays headline and cover and borrows from next device in order`() {
        val noThumbRing = CameraPriorityMatcher.selectCover(
            events = listOf(
                event("ring", "Doorbell", caption = "Someone is ringing", imageRef = "", capturedAtMillis = 2_000L),
                event("yard", "Front Yard", imageRef = "file:///thumbs/yard.jpg", capturedAtMillis = 1_000L),
                event("patio", "Patio", imageRef = "file:///thumbs/patio.jpg", capturedAtMillis = 3_000L)
            ),
            orderedPriorities = priorities,
            mode = ThumbnailPriority.PRIORITY_ORDER
        )
        assertEquals("ring", noThumbRing.bestEventId)
        val ringingEvent = noThumbRing.updatedEvents.first { it.id == "ring" }
        assertEquals("", ringingEvent.imageRef)
        assertEquals("Ringing Doorbell", CameraPriorityMatcher.formatHeadlineForBest(ringingEvent))

        val bundle = com.example.data.BundleWithEvents(
            bundle = com.example.data.AlertBundleEntity(
                id = "b1",
                ruleId = "rule_eufy",
                appName = "Eufy Security",
                packageName = "com.oceanwing.battery.cam",
                title = "Ringing Doorbell",
                movementSummary = noThumbRing.movementSummary,
                selectionRationale = noThumbRing.selectionRationale,
                status = com.example.data.BundleStatus.READY,
                startedAtMillis = 1_000L,
                updatedAtMillis = 3_000L,
                bestEventId = noThumbRing.bestEventId
            ),
            events = noThumbRing.updatedEvents
        )
        val display = bundle.resolveCoverDisplay()
        assertEquals("ring", display.coverEvent?.id)
        assertEquals("file:///thumbs/yard.jpg", display.imageRef)
        assertEquals("Front Yard", display.borrowedFromDevice)
        val subtitle = CameraPriorityMatcher.formatCoverSubtitle(display.coverEvent, display.borrowedFromDevice)
        assertTrue(subtitle.contains("Someone is ringing"))
        assertTrue(subtitle.contains("Picture from Front Yard"))

        // When ringing alert already has a thumbnail, use its own picture with no borrowed note.
        val thumbRing = CameraPriorityMatcher.selectCover(
            events = listOf(
                event("walk", "Walkway", imageRef = "file:///thumbs/walk.jpg", capturedAtMillis = 1_000L),
                event("ring", "Doorbell", caption = "Someone is ringing", imageRef = "file:///thumbs/ring.jpg", capturedAtMillis = 2_000L)
            ),
            orderedPriorities = priorities,
            mode = ThumbnailPriority.PRIORITY_ORDER
        )
        assertEquals("ring", thumbRing.bestEventId)
        val ownBundle = bundle.copy(
            bundle = bundle.bundle.copy(bestEventId = thumbRing.bestEventId),
            events = thumbRing.updatedEvents
        )
        val ownDisplay = ownBundle.resolveCoverDisplay()
        assertEquals("file:///thumbs/ring.jpg", ownDisplay.imageRef)
        assertEquals(null, ownDisplay.borrowedFromDevice)
        val ownSubtitle = CameraPriorityMatcher.formatCoverSubtitle(ownDisplay.coverEvent, ownDisplay.borrowedFromDevice)
        assertEquals("Someone is ringing", ownSubtitle)
    }

    @Test
    fun `ringing alert without thumbnail falls back to latest available picture when no listed device has one`() {
        val result = CameraPriorityMatcher.selectCover(
            events = listOf(
                event("walk", "Walkway", imageRef = "", capturedAtMillis = 1_000L),
                event("alley", "Side Alley", imageRef = "file:///thumbs/alley.jpg", capturedAtMillis = 2_000L),
                event("ring", "Doorbell", caption = "Someone is ringing", imageRef = "", capturedAtMillis = 3_000L),
                event("gate", "Back Gate", imageRef = "file:///thumbs/gate.jpg", capturedAtMillis = 4_000L)
            ),
            orderedPriorities = priorities,
            mode = ThumbnailPriority.PRIORITY_ORDER
        )
        assertEquals("ring", result.bestEventId)
        val bundle = com.example.data.BundleWithEvents(
            bundle = com.example.data.AlertBundleEntity(
                id = "b2",
                ruleId = "rule_eufy",
                appName = "Eufy Security",
                packageName = "com.oceanwing.battery.cam",
                title = "Ringing Doorbell",
                movementSummary = result.movementSummary,
                selectionRationale = result.selectionRationale,
                status = com.example.data.BundleStatus.READY,
                startedAtMillis = 1_000L,
                updatedAtMillis = 4_000L,
                bestEventId = result.bestEventId
            ),
            events = result.updatedEvents
        )
        val display = bundle.resolveCoverDisplay()
        assertEquals("file:///thumbs/gate.jpg", display.imageRef)
        assertEquals("Back Gate", display.borrowedFromDevice)
        assertEquals("", result.updatedEvents.first { it.id == "ring" }.imageRef)
    }

    @Test
    fun `ringing alert without thumbnail shows placeholder when no event has a picture`() {
        val result = CameraPriorityMatcher.selectCover(
            events = listOf(
                event("walk", "Walkway", imageRef = "", capturedAtMillis = 1_000L),
                event("ring", "Doorbell", caption = "Someone is ringing", imageRef = "", capturedAtMillis = 2_000L)
            ),
            orderedPriorities = priorities,
            mode = ThumbnailPriority.PRIORITY_ORDER
        )
        assertEquals("ring", result.bestEventId)
        val bundle = com.example.data.BundleWithEvents(
            bundle = com.example.data.AlertBundleEntity(
                id = "b3",
                ruleId = "rule_eufy",
                appName = "Eufy Security",
                packageName = "com.oceanwing.battery.cam",
                title = "Ringing Doorbell",
                movementSummary = result.movementSummary,
                selectionRationale = result.selectionRationale,
                status = com.example.data.BundleStatus.READY,
                startedAtMillis = 1_000L,
                updatedAtMillis = 2_000L,
                bestEventId = result.bestEventId
            ),
            events = result.updatedEvents
        )
        val display = bundle.resolveCoverDisplay()
        assertEquals("", display.imageRef)
        assertEquals(null, display.borrowedFromDevice)
        assertEquals("Someone is ringing", CameraPriorityMatcher.formatCoverSubtitle(display.coverEvent, display.borrowedFromDevice))
    }

    @Test
    fun `ringing alert with no thumbnail stays cover even when latest mode is selected`() {
        val result = CameraPriorityMatcher.selectCover(
            events = listOf(
                event("ring", "Doorbell", caption = "Someone is ringing", imageRef = "", capturedAtMillis = 1_000L),
                event("patio", "Patio", imageRef = "file:///thumbs/patio.jpg", capturedAtMillis = 2_000L)
            ),
            orderedPriorities = priorities,
            mode = ThumbnailPriority.LATEST
        )
        assertEquals("ring", result.bestEventId)
        assertEquals("", result.updatedEvents.first { it.id == "ring" }.imageRef)
    }

    @Test
    fun `latest mode skips latest event without thumbnail and picks newest event with thumbnail`() {
        val result = CameraPriorityMatcher.selectCover(
            events = listOf(
                event("walk", "Walkway", imageRef = "file:///thumbs/walk.jpg", capturedAtMillis = 1_000L),
                event("patio", "Patio", imageRef = "file:///thumbs/patio.jpg", capturedAtMillis = 2_000L),
                event("door", "Doorbell", imageRef = "", capturedAtMillis = 3_000L)
            ),
            orderedPriorities = priorities,
            mode = ThumbnailPriority.LATEST
        )

        assertEquals("patio", result.bestEventId)
        assertTrue(result.selectionRationale.contains("no thumbnail", ignoreCase = true))
    }

    @Test
    fun `updateWindowForSettle supports 5 10 12 and 14 second presets`() {
        assertEquals(10_000L, AlertUpdateMatcher.updateWindowForSettle(5))
        assertEquals(15_000L, AlertUpdateMatcher.updateWindowForSettle(10))
        assertEquals(17_000L, AlertUpdateMatcher.updateWindowForSettle(12))
        assertEquals(19_000L, AlertUpdateMatcher.updateWindowForSettle(14))
    }
}
