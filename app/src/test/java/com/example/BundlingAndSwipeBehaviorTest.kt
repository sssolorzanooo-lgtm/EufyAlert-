package com.example

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AlertBundleEntity
import com.example.data.AlertBundlerRepository
import com.example.data.AlertFoldDatabase
import com.example.data.BundleReasons
import com.example.data.BundleStatus
import com.example.data.BundleWithEvents
import com.example.data.CameraEventEntity
import com.example.notifications.LocalNotificationPublisher
import com.example.ui.screens.BundlesScreen
import com.example.ui.theme.EufyAlertTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BundlingAndSwipeBehaviorTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Application
    private lateinit var database: AlertFoldDatabase
    private lateinit var repository: AlertBundlerRepository

    @Before
    fun setUp() {
        Locale.setDefault(Locale.US)
        context = ApplicationProvider.getApplicationContext()
        Shadows.shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        context.getSystemService(NotificationManager::class.java).cancelAll()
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
    fun `expired COLLECTING bundle within follow-up window finalizes first and accepts new alert without splitting`() = runBlocking {
        repository.ensureSeeded()
        val rule = repository.getRule("rule_eufy")!!
        val base = System.currentTimeMillis() - 120_000L // 2 minutes ago (window=60s passed, follow-up=180s still open)

        val first = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|ev1",
            title = "Front Yard",
            caption = "Motion detected",
            searchText = "Front Yard Motion detected",
            imageRef = "file:///thumbs/ev1.jpg",
            postedAtMillis = base,
            continueWindowSeconds = 180
        )
        assertEquals(BundleStatus.COLLECTING, first.bundle.bundle.status)
        assertEquals(base + 60_000L, first.bundle.bundle.windowEndsAtMillis)

        // Still COLLECTING in DB even though windowEndsAtMillis (base + 60s) is in the past.
        val second = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|ev2",
            title = "Doorbell",
            caption = "Person detected",
            searchText = "Doorbell Person detected",
            imageRef = "file:///thumbs/ev2.jpg",
            postedAtMillis = base + 90_000L, // after 60s window, inside 180s follow-up
            continueWindowSeconds = 180
        )

        assertEquals("Should finalize and reuse existing bundle", first.bundle.bundle.id, second.bundle.bundle.id)
        assertTrue(second.wasExtended)
        assertEquals(BundleStatus.READY, second.bundle.bundle.status)
        assertEquals(2, second.bundle.events.size)
        assertEquals(base + 90_000L + 180_000L, second.bundle.bundle.extendUntilMillis)
    }

    @Test
    fun `expired COLLECTING bundle past follow-up window starts a new bundle`() = runBlocking {
        repository.ensureSeeded()
        val rule = repository.getRule("rule_eufy")!!
        val base = System.currentTimeMillis() - 300_000L // 5 minutes ago

        val first = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|old1",
            title = "Patio",
            caption = "Motion detected",
            searchText = "Patio Motion detected",
            imageRef = "file:///thumbs/old1.jpg",
            postedAtMillis = base,
            continueWindowSeconds = 180
        )
        val later = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|new1",
            title = "Driveway",
            caption = "Vehicle detected",
            searchText = "Driveway Vehicle detected",
            imageRef = "file:///thumbs/new1.jpg",
            postedAtMillis = base + 200_000L, // beyond 180s follow-up window
            continueWindowSeconds = 180
        )
        assertNotEquals(first.bundle.bundle.id, later.bundle.bundle.id)
        assertEquals(1, later.bundle.events.size)
    }

    @Test
    fun `membership is judged by postedAtMillis rather than settle completion wall clock`() = runBlocking {
        repository.ensureSeeded()
        val rule = repository.getRule("rule_eufy")!!
        // Use a timestamp 10 minutes in the past so wall-clock nowMillis is WAY past every window.
        val t0 = System.currentTimeMillis() - 600_000L

        val ev1 = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|p1",
            title = "Walkway",
            caption = "Motion",
            searchText = "Walkway Motion",
            imageRef = "",
            postedAtMillis = t0,
            continueWindowSeconds = 180
        )
        // Posted at t0 + 55s (inside 60s window) even though wall-clock nowMillis is t0 + 600s!
        val ev2 = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|p2",
            title = "Doorbell",
            caption = "Person",
            searchText = "Doorbell Person",
            imageRef = "file:///thumbs/p2.jpg",
            postedAtMillis = t0 + 55_000L,
            continueWindowSeconds = 180
        )

        assertEquals(ev1.bundle.bundle.id, ev2.bundle.bundle.id)
        assertEquals(BundleStatus.COLLECTING, ev2.bundle.bundle.status)
        assertEquals(2, ev2.bundle.events.size)
        assertEquals(t0 + 60_000L, ev2.bundle.bundle.windowEndsAtMillis)
    }

    @Test
    fun `swipe and clear all keep bundle windows open and persist reason and timestamp`() = runBlocking {
        repository.ensureSeeded()
        val rule = repository.getRule("rule_eufy")!!
        val base = System.currentTimeMillis() - 10_000L

        val first = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|s1",
            title = "Front Yard",
            caption = "Motion",
            searchText = "Front Yard Motion",
            imageRef = "",
            postedAtMillis = base,
            continueWindowSeconds = 180
        )
        val bundleBefore = first.bundle.bundle
        val swipeTime = base + 5_000L
        repository.markBundleSwipedByNotificationId(
            notificationId = bundleBefore.notificationId,
            reason = BundleReasons.SWIPED_AWAY,
            reasonAtMillis = swipeTime
        )

        val afterSwipe = repository.getBundleWithEvents(bundleBefore.id)!!.bundle
        assertTrue(afterSwipe.isSwiped)
        assertEquals(BundleStatus.COLLECTING, afterSwipe.status)
        assertEquals(bundleBefore.windowEndsAtMillis, afterSwipe.windowEndsAtMillis)
        assertEquals(BundleReasons.SWIPED_AWAY, afterSwipe.statusReason)
        assertEquals(swipeTime, afterSwipe.statusReasonAtMillis)

        // Thumbnail update must NOT clear isSwiped or statusReason.
        val thumbUpdate = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|s1",
            title = "Front Yard",
            caption = "Motion",
            searchText = "Front Yard Motion",
            imageRef = "file:///thumbs/s1_late.jpg",
            postedAtMillis = base + 2_000L,
            continueWindowSeconds = 180
        )
        assertTrue(thumbUpdate.isUpdate)
        assertTrue(thumbUpdate.isSwiped)
        assertFalse(thumbUpdate.unswipedByNewAlert)
        assertEquals(BundleReasons.SWIPED_AWAY, thumbUpdate.bundle.bundle.statusReason)

        // Reranking and finalization must preserve isSwiped and statusReason.
        val reranked = repository.applyPriorityToBundle(bundleBefore.id, preserveCollectingStatus = true)!!
        assertTrue(reranked.bundle.isSwiped)
        assertEquals(BundleReasons.SWIPED_AWAY, reranked.bundle.statusReason)

        val finalized = repository.finalizeBundle(bundleBefore.id, continueWindowSeconds = 180)!!
        assertEquals(BundleStatus.READY, finalized.bundle.status)
        assertTrue(finalized.bundle.isSwiped)
        assertEquals(BundleReasons.SWIPED_AWAY, finalized.bundle.statusReason)

        // Clear all updates reason to CLEARED_ALL while keeping follow-up window open.
        val clearTime = base + 12_000L
        repository.markBundleSwipedByNotificationId(
            notificationId = bundleBefore.notificationId,
            reason = BundleReasons.CLEARED_ALL,
            reasonAtMillis = clearTime
        )
        val afterClearAll = repository.getBundleWithEvents(bundleBefore.id)!!.bundle
        assertTrue(afterClearAll.isSwiped)
        assertEquals(finalized.bundle.extendUntilMillis, afterClearAll.extendUntilMillis)
        assertEquals(BundleReasons.CLEARED_ALL, afterClearAll.statusReason)
        assertEquals(clearTime, afterClearAll.statusReasonAtMillis)

        // A genuinely new alert within the follow-up window joins, clears isSwiped, and triggers loud repost.
        val newAlert = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|s2",
            title = "Doorbell",
            caption = "Person",
            searchText = "Doorbell Person",
            imageRef = "file:///thumbs/s2.jpg",
            postedAtMillis = base + 30_000L,
            continueWindowSeconds = 180
        )
        assertEquals(bundleBefore.id, newAlert.bundle.bundle.id)
        assertFalse(newAlert.isUpdate)
        assertTrue(newAlert.unswipedByNewAlert)
        assertFalse(newAlert.bundle.bundle.isSwiped)
        assertEquals("", newAlert.bundle.bundle.statusReason)
        assertEquals(2, newAlert.bundle.events.size)

        // A subsequent follow-up alert on a non-swiped bundle stays silent (unswipedByNewAlert == false).
        val quietFollowUp = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|s3",
            title = "Patio",
            caption = "Motion",
            searchText = "Patio Motion",
            imageRef = "",
            postedAtMillis = base + 50_000L,
            continueWindowSeconds = 180
        )
        assertEquals(bundleBefore.id, quietFollowUp.bundle.bundle.id)
        assertTrue(quietFollowUp.wasExtended)
        assertFalse(quietFollowUp.unswipedByNewAlert)
    }

    @Test
    fun `swiped bundle still starts a new bundle after window ends and dismissed bundle never reopens`() = runBlocking {
        repository.ensureSeeded()
        val rule = repository.getRule("rule_eufy")!!
        val base = System.currentTimeMillis() - 300_000L

        val first = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|w1",
            title = "Walkway",
            caption = "Motion",
            searchText = "Walkway Motion",
            imageRef = "",
            postedAtMillis = base,
            continueWindowSeconds = 180
        )
        val finalized = repository.finalizeBundle(first.bundle.bundle.id, continueWindowSeconds = 180)!!
        repository.markBundleSwipedByNotificationId(
            notificationId = finalized.bundle.notificationId,
            reason = BundleReasons.SWIPED_AWAY,
            reasonAtMillis = base + 5_000L
        )
        // Alert arrives after follow-up window ended -> new bundle.
        val afterWindow = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|w2",
            title = "Doorbell",
            caption = "Person",
            searchText = "Doorbell Person",
            imageRef = "",
            postedAtMillis = base + 190_000L,
            continueWindowSeconds = 180
        )
        assertNotEquals(first.bundle.bundle.id, afterWindow.bundle.bundle.id)

        // Dismiss in-app closes the bundle completely; immediate new alert starts a brand-new bundle.
        repository.dismissBundle(afterWindow.bundle.bundle.id)
        val dismissed = repository.getBundleWithEvents(afterWindow.bundle.bundle.id)!!.bundle
        assertEquals(BundleStatus.DISMISSED, dismissed.status)
        assertEquals(0L, dismissed.windowEndsAtMillis)
        assertEquals(0L, dismissed.extendUntilMillis)
        assertEquals(BundleReasons.DISMISSED_IN_APP, dismissed.statusReason)

        val afterDismiss = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|w3",
            title = "Doorbell",
            caption = "Person",
            searchText = "Doorbell Person",
            imageRef = "",
            postedAtMillis = base + 195_000L,
            continueWindowSeconds = 180
        )
        assertNotEquals(afterWindow.bundle.bundle.id, afterDismiss.bundle.bundle.id)
    }

    @Test
    fun `publisher sets loud alert flags when silentUpdate is false and silent flags when true`() = runBlocking {
        val publisher = LocalNotificationPublisher(context)
        val now = 1_760_000_000_000L
        val item = BundleWithEvents(
            bundle = AlertBundleEntity(
                id = "b_loud",
                ruleId = "rule_eufy",
                appName = "Eufy Security",
                packageName = "com.oceanwing.battery.cam",
                title = "Doorbell",
                movementSummary = "",
                selectionRationale = "",
                status = BundleStatus.READY,
                startedAtMillis = now,
                updatedAtMillis = now,
                bestEventId = "ev_1",
                notificationId = 9101
            ),
            events = listOf(
                CameraEventEntity("ev_1", "b_loud", "Doorbell", "Person", "", now, priorityRank = 1),
                CameraEventEntity("ev_2", "b_loud", "Patio", "Motion", "", now + 1_000L, priorityRank = 2)
            )
        )
        val nm = context.getSystemService(NotificationManager::class.java)

        assertTrue(publisher.publishBundleNotification(item, silentUpdate = false))
        val loudNotif = Shadows.shadowOf(nm).allNotifications.last()
        assertEquals(0, loudNotif.flags and Notification.FLAG_ONLY_ALERT_ONCE)

        assertTrue(publisher.publishBundleNotification(item, silentUpdate = true))
        val silentNotif = Shadows.shadowOf(nm).allNotifications.last()
        assertTrue((silentNotif.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0)
    }

    @Test
    fun `MIGRATION_10_11 persists swiped state across database reopen`() = runBlocking {
        val dbFile = File(context.cacheDir, "migration_10_11_test.db").apply { delete() }
        val rawDb = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            rawDb.execSQL(
                "CREATE TABLE IF NOT EXISTS `camera_priorities` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, `enabled` INTEGER NOT NULL, PRIMARY KEY(`id`))"
            )
            rawDb.execSQL(
                "CREATE TABLE IF NOT EXISTS `app_rules` (`id` TEXT NOT NULL, `appName` TEXT NOT NULL, `packageName` TEXT NOT NULL, `iconKey` TEXT NOT NULL, `accentHex` INTEGER NOT NULL, `enabled` INTEGER NOT NULL, `windowSeconds` INTEGER NOT NULL, `minEventsToBundle` INTEGER NOT NULL, `thumbnailPriority` TEXT NOT NULL, `autoNotify` INTEGER NOT NULL, `showFullCollapsedImage` INTEGER NOT NULL, PRIMARY KEY(`id`))"
            )
            rawDb.execSQL(
                "CREATE TABLE IF NOT EXISTS `alert_bundles` (`id` TEXT NOT NULL, `ruleId` TEXT NOT NULL, `appName` TEXT NOT NULL, `packageName` TEXT NOT NULL, `iconKey` TEXT NOT NULL, `accentHex` INTEGER NOT NULL, `title` TEXT NOT NULL, `movementSummary` TEXT NOT NULL, `selectionRationale` TEXT NOT NULL, `status` TEXT NOT NULL, `windowSeconds` INTEGER NOT NULL, `windowEndsAtMillis` INTEGER NOT NULL, `startedAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, `bestEventId` TEXT, `isManualCover` INTEGER NOT NULL, `isExpanded` INTEGER NOT NULL, `isShadeExpanded` INTEGER NOT NULL, `notificationId` INTEGER NOT NULL, `extendUntilMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))"
            )
            rawDb.execSQL("CREATE INDEX IF NOT EXISTS `index_alert_bundles_ruleId` ON `alert_bundles` (`ruleId`)")
            rawDb.execSQL("CREATE INDEX IF NOT EXISTS `index_alert_bundles_status` ON `alert_bundles` (`status`)")
            rawDb.execSQL("CREATE INDEX IF NOT EXISTS `index_alert_bundles_updatedAtMillis` ON `alert_bundles` (`updatedAtMillis`)")
            rawDb.execSQL(
                "CREATE TABLE IF NOT EXISTS `camera_events` (`id` TEXT NOT NULL, `bundleId` TEXT NOT NULL, `cameraZone` TEXT NOT NULL, `caption` TEXT NOT NULL, `imageRef` TEXT NOT NULL, `capturedAtMillis` INTEGER NOT NULL, `priorityRank` INTEGER NOT NULL, `matchLabel` TEXT NOT NULL, `sourceKey` TEXT NOT NULL, `searchText` TEXT NOT NULL, `waveNumber` INTEGER NOT NULL, `lastPostTimeMillis` INTEGER NOT NULL, PRIMARY KEY(`id`), FOREIGN KEY(`bundleId`) REFERENCES `alert_bundles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)"
            )
            rawDb.execSQL("CREATE INDEX IF NOT EXISTS `index_camera_events_bundleId` ON `camera_events` (`bundleId`)")
            rawDb.execSQL("CREATE INDEX IF NOT EXISTS `index_camera_events_capturedAtMillis` ON `camera_events` (`capturedAtMillis`)")
            rawDb.execSQL(
                "INSERT INTO `alert_bundles` VALUES ('b_v10', 'rule_eufy', 'Eufy Security', 'com.oceanwing.battery.cam', 'EUFY', 4279552248, 'Doorbell', 'Summary', 'Rationale', 'READY', 60, 0, 1000, 2000, NULL, 0, 0, 0, 7777, 181000)"
            )
            rawDb.version = 10
        } finally {
            rawDb.close()
        }

        val db1 = Room.databaseBuilder(context, AlertFoldDatabase::class.java, dbFile.absolutePath)
            .addMigrations(
                AlertFoldDatabase.MIGRATION_10_11,
                AlertFoldDatabase.MIGRATION_11_12,
                AlertFoldDatabase.MIGRATION_12_13
            )
            .allowMainThreadQueries()
            .build()
        try {
            val loaded = db1.alertBundleDao().getBundleWithEvents("b_v10")!!.bundle
            assertFalse(loaded.isSwiped)
            assertEquals("", loaded.statusReason)
            assertEquals(0L, loaded.statusReasonAtMillis)
            assertEquals(BundleReasons.FOLLOW_UP_WINDOW_ENDED to 181_000L, loaded.resolveStatusReason(200_000L))
            assertNull(loaded.resolveStatusReason(100_000L))

            db1.alertBundleDao().markSwipedByNotificationId(7777, BundleReasons.SWIPED_AWAY, 50_000L)
        } finally {
            db1.close()
        }

        // Reopen database (simulates app/service restart) and verify swipe state persisted.
        val db2 = Room.databaseBuilder(context, AlertFoldDatabase::class.java, dbFile.absolutePath)
            .addMigrations(
                AlertFoldDatabase.MIGRATION_10_11,
                AlertFoldDatabase.MIGRATION_11_12,
                AlertFoldDatabase.MIGRATION_12_13
            )
            .allowMainThreadQueries()
            .build()
        try {
            val reloaded = db2.alertBundleDao().getBundleWithEvents("b_v10")!!.bundle
            assertNotNull(reloaded)
            assertTrue(reloaded.isSwiped)
            assertEquals(BundleReasons.SWIPED_AWAY, reloaded.statusReason)
            assertEquals(50_000L, reloaded.statusReasonAtMillis)
        } finally {
            db2.close()
            dbFile.delete()
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1400dp-xxhdpi")
    fun `BundlesScreen shows reason and time for swiped clear-all and follow-up window ended`() {
        val now = 1_760_000_500_000L
        val swipedBundle = BundleWithEvents(
            bundle = AlertBundleEntity(
                id = "b_swiped",
                ruleId = "rule_eufy",
                appName = "Eufy Security",
                packageName = "com.oceanwing.battery.cam",
                title = "Doorbell",
                movementSummary = "",
                selectionRationale = "",
                status = BundleStatus.READY,
                startedAtMillis = now - 60_000L,
                updatedAtMillis = now - 10_000L,
                bestEventId = "ev_s",
                isSwiped = true,
                statusReason = BundleReasons.SWIPED_AWAY,
                statusReasonAtMillis = now - 5_000L,
                extendUntilMillis = now + 60_000L
            ),
            events = listOf(CameraEventEntity("ev_s", "b_swiped", "Doorbell", "Person", "", now - 10_000L))
        )
        val clearedBundle = BundleWithEvents(
            bundle = AlertBundleEntity(
                id = "b_cleared",
                ruleId = "rule_eufy",
                appName = "Eufy Security",
                packageName = "com.oceanwing.battery.cam",
                title = "Patio",
                movementSummary = "",
                selectionRationale = "",
                status = BundleStatus.READY,
                startedAtMillis = now - 120_000L,
                updatedAtMillis = now - 20_000L,
                bestEventId = "ev_c",
                isExpanded = true,
                isSwiped = true,
                statusReason = BundleReasons.CLEARED_ALL,
                statusReasonAtMillis = now - 15_000L,
                extendUntilMillis = now + 60_000L
            ),
            events = listOf(CameraEventEntity("ev_c", "b_cleared", "Patio", "Motion", "", now - 20_000L))
        )
        val endedBundle = BundleWithEvents(
            bundle = AlertBundleEntity(
                id = "b_ended",
                ruleId = "rule_eufy",
                appName = "Eufy Security",
                packageName = "com.oceanwing.battery.cam",
                title = "Walkway",
                movementSummary = "",
                selectionRationale = "",
                status = BundleStatus.READY,
                startedAtMillis = now - 300_000L,
                updatedAtMillis = now - 200_000L,
                bestEventId = "ev_e",
                extendUntilMillis = now - 10_000L
            ),
            events = listOf(CameraEventEntity("ev_e", "b_ended", "Walkway", "Motion", "", now - 200_000L))
        )

        composeTestRule.setContent {
            EufyAlertTheme {
                BundlesScreen(
                    bundles = listOf(swipedBundle, clearedBundle, endedBundle),
                    activeRulesCount = 1,
                    totalAlertsFolded = 3,
                    notificationsSaved = 0,
                    hasNotificationPermission = true,
                    hasNotificationAccess = true,
                    cameraOrderPreview = "Doorbell",
                    nowMillis = now,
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
        composeTestRule.onNodeWithTag("bundle_collapsed_reason_b_swiped", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("Swiped away · ", substring = true)
        composeTestRule.onNodeWithTag("bundle_expanded_reason_b_cleared", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("Cleared with Clear all · ", substring = true)
        composeTestRule.onNodeWithTag("bundle_collapsed_reason_b_ended", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("Follow-up window ended · ", substring = true)
    }
}
