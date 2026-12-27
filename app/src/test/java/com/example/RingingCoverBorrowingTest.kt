package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AlertBundleEntity
import com.example.data.AlertBundlerRepository
import com.example.data.AlertFoldDatabase
import com.example.data.BundleStatus
import com.example.data.BundleWithEvents
import com.example.data.CameraEventEntity
import com.example.ui.screens.BundlesScreen
import com.example.ui.theme.EufyAlertTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RingingCoverBorrowingTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var database: AlertFoldDatabase
    private lateinit var repository: AlertBundlerRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AlertFoldDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = AlertBundlerRepository(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `repository keeps ringing event imageRef empty when borrowing and replaces when own picture arrives`() = runBlocking {
        repository.ensureSeeded()
        val rule = repository.getRule("rule_eufy")!!
        val now = System.currentTimeMillis() - 1_000L

        val frontYard = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|fy",
            title = "Front Yard",
            caption = "Motion detected",
            searchText = "Front Yard Motion detected",
            imageRef = "file:///thumbs/yard.jpg",
            postedAtMillis = now
        )
        val ringingInitial = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|ring",
            title = "Doorbell",
            caption = "Someone is ringing",
            searchText = "Doorbell Someone is ringing",
            imageRef = "",
            postedAtMillis = now + 500L
        )

        val borrowedBundle = repository.getBundleWithEvents(frontYard.bundle.bundle.id)!!
        assertEquals(ringingInitial.eventId, borrowedBundle.bundle.bestEventId)
        assertEquals("Ringing Doorbell", borrowedBundle.bundle.title)
        assertEquals("", borrowedBundle.events.first { it.id == ringingInitial.eventId }.imageRef)

        val borrowedDisplay = borrowedBundle.resolveCoverDisplay()
        assertEquals("file:///thumbs/yard.jpg", borrowedDisplay.imageRef)
        assertEquals("Front Yard", borrowedDisplay.borrowedFromDevice)

        // Same-alert update arrives with ringing event's own picture
        repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|ring",
            title = "Doorbell",
            caption = "Someone is ringing",
            searchText = "Doorbell Someone is ringing",
            imageRef = "file:///thumbs/ring_own.jpg",
            postedAtMillis = now + 800L
        )
        val updatedBundle = repository.getBundleWithEvents(frontYard.bundle.bundle.id)!!
        assertEquals(ringingInitial.eventId, updatedBundle.bundle.bestEventId)
        assertEquals("file:///thumbs/ring_own.jpg", updatedBundle.events.first { it.id == ringingInitial.eventId }.imageRef)
        val ownDisplay = updatedBundle.resolveCoverDisplay()
        assertEquals("file:///thumbs/ring_own.jpg", ownDisplay.imageRef)
        assertEquals(null, ownDisplay.borrowedFromDevice)
    }

    @Test
    fun `manual cover pick wins even when a ringing alert arrives later`() = runBlocking {
        repository.ensureSeeded()
        val rule = repository.getRule("rule_eufy")!!
        val now = System.currentTimeMillis() - 2_000L

        val first = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|patio",
            title = "Patio",
            caption = "Motion detected",
            searchText = "Patio Motion detected",
            imageRef = "file:///thumbs/patio.jpg",
            postedAtMillis = now
        )
        repository.setManualCover(first.bundle.bundle.id, first.eventId)

        repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|ring2",
            title = "Doorbell",
            caption = "Someone is ringing",
            searchText = "Doorbell Someone is ringing",
            imageRef = "",
            postedAtMillis = now + 1_000L
        )

        val loaded = repository.getBundleWithEvents(first.bundle.bundle.id)!!
        assertTrue(loaded.bundle.isManualCover)
        assertEquals(first.eventId, loaded.bundle.bestEventId)
        assertEquals("Patio", loaded.bundle.title)
        assertEquals("file:///thumbs/patio.jpg", loaded.resolveCoverDisplay().imageRef)
        assertEquals(null, loaded.resolveCoverDisplay().borrowedFromDevice)
    }

    @Test
    fun `in-app bundle card shows borrowed subtitle and ringing icon in collapsed and expanded states`() {
        val now = 1_760_000_000_000L
        val ringingEvent = CameraEventEntity(
            id = "ev_ring",
            bundleId = "b_ui",
            cameraZone = "Doorbell",
            caption = "Someone is ringing",
            imageRef = "",
            capturedAtMillis = now + 1_000L,
            priorityRank = 1,
            matchLabel = "Ringing Doorbell"
        )
        val yardEvent = CameraEventEntity(
            id = "ev_yard",
            bundleId = "b_ui",
            cameraZone = "Front Yard",
            caption = "Motion detected",
            imageRef = "file:///thumbs/yard.jpg",
            capturedAtMillis = now,
            priorityRank = 3,
            matchLabel = "Front Yard"
        )

        val collapsedItem = BundleWithEvents(
            bundle = AlertBundleEntity(
                id = "b_ui",
                ruleId = "rule_eufy",
                appName = "Eufy Security",
                packageName = "com.oceanwing.battery.cam",
                title = "Ringing Doorbell",
                movementSummary = "",
                selectionRationale = "",
                status = BundleStatus.READY,
                startedAtMillis = now,
                updatedAtMillis = now + 1_000L,
                bestEventId = "ev_ring",
                isExpanded = false,
                notificationId = 9901
            ),
            events = listOf(yardEvent, ringingEvent)
        )

        composeTestRule.setContent {
            EufyAlertTheme {
                BundlesScreen(
                    bundles = listOf(collapsedItem),
                    activeRulesCount = 1,
                    totalAlertsFolded = 2,
                    notificationsSaved = 1,
                    hasNotificationPermission = true,
                    hasNotificationAccess = true,
                    cameraOrderPreview = "Walkway → Doorbell",
                    nowMillis = now + 5_000L,
                    activeSimulation = null,
                    onPermissionResult = {},
                    onOpenNotificationAccess = {},
                    onOpenAppNotificationSettings = {},
                    onToggleExpand = { _, _ -> },
                    onDismissBundle = { _, _ -> },
                    onOpenApp = { _, _ -> },
                    onReapplyPriority = {},
                    onInspectEvent = { _, _ -> },
                    onOpenEvent = { _, _, _ -> },
                    onGoToRules = {},
                    onClearAllBundles = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("bundle_collapsed_ringing_icon_b_ui", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Ringing Doorbell", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("bundle_collapsed_subtitle_b_ui", useUnmergedTree = true)
            .assertTextContains("Picture from Front Yard", substring = true)

        assertFalse(ringingEvent.imageRef.isNotBlank())
    }

    @Test
    fun `expanded in-app bundle card shows borrowed note then removes it when own picture arrives`() {
        val now = 1_760_000_000_000L
        val yardEvent = CameraEventEntity(
            id = "ev_yard",
            bundleId = "b_exp",
            cameraZone = "Front Yard",
            caption = "Motion detected",
            imageRef = "file:///thumbs/yard.jpg",
            capturedAtMillis = now,
            priorityRank = 3,
            matchLabel = "Front Yard"
        )
        val ringingNoThumb = CameraEventEntity(
            id = "ev_ring",
            bundleId = "b_exp",
            cameraZone = "Doorbell",
            caption = "Someone is ringing",
            imageRef = "",
            capturedAtMillis = now + 1_000L,
            priorityRank = 1,
            matchLabel = "Ringing Doorbell"
        )
        val baseBundle = AlertBundleEntity(
            id = "b_exp",
            ruleId = "rule_eufy",
            appName = "Eufy Security",
            packageName = "com.oceanwing.battery.cam",
            title = "Ringing Doorbell",
            movementSummary = "",
            selectionRationale = "",
            status = BundleStatus.READY,
            startedAtMillis = now,
            updatedAtMillis = now + 1_000L,
            bestEventId = "ev_ring",
            isExpanded = true,
            notificationId = 9902
        )

        val currentBundleState = androidx.compose.runtime.mutableStateOf(
            BundleWithEvents(bundle = baseBundle, events = listOf(yardEvent, ringingNoThumb))
        )

        composeTestRule.setContent {
            EufyAlertTheme {
                BundlesScreen(
                    bundles = listOf(currentBundleState.value),
                    activeRulesCount = 1,
                    totalAlertsFolded = 2,
                    notificationsSaved = 1,
                    hasNotificationPermission = true,
                    hasNotificationAccess = true,
                    cameraOrderPreview = "Walkway → Doorbell",
                    nowMillis = now + 5_000L,
                    activeSimulation = null,
                    onPermissionResult = {},
                    onOpenNotificationAccess = {},
                    onOpenAppNotificationSettings = {},
                    onToggleExpand = { _, _ -> },
                    onDismissBundle = { _, _ -> },
                    onOpenApp = { _, _ -> },
                    onReapplyPriority = {},
                    onInspectEvent = { _, _ -> },
                    onOpenEvent = { _, _, _ -> },
                    onGoToRules = {},
                    onClearAllBundles = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("bundle_expanded_ringing_icon_b_exp", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("bundle_expanded_subtitle_b_exp", useUnmergedTree = true)
            .assertTextContains("Picture from Front Yard", substring = true)

        // Own picture arrives -> note is removed
        composeTestRule.runOnUiThread {
            currentBundleState.value = BundleWithEvents(
                bundle = baseBundle,
                events = listOf(yardEvent, ringingNoThumb.copy(imageRef = "file:///thumbs/own.jpg"))
            )
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("bundle_expanded_subtitle_b_exp", useUnmergedTree = true)
            .assertTextContains("Someone is ringing", substring = true)
        composeTestRule.onNodeWithText("Picture from Front Yard", substring = true, useUnmergedTree = true)
            .assertDoesNotExist()
    }
}
