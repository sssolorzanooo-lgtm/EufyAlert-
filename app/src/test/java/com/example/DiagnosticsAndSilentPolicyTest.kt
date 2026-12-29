package com.example

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.database.sqlite.SQLiteDatabase
import android.service.notification.NotificationListenerService
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AlertBundleEntity
import com.example.data.AlertBundlerRepository
import com.example.data.AlertFoldDatabase
import com.example.data.BundleReasons
import com.example.data.BundleStatus
import com.example.data.BundleWithEvents
import com.example.data.CameraEventEntity
import com.example.data.DiagnosticLogger
import com.example.data.UserPreferences
import com.example.data.UserPreferencesRepository
import com.example.notifications.LocalNotificationPublisher
import com.example.notifications.formatOwnRemovalLogMessage
import com.example.notifications.isOwnPackageSelfCancel
import com.example.notifications.isSystemOrOtherAppOwnRemoval
import com.example.notifications.shouldLogRemoval
import com.example.ui.screens.BundlesScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.EufyAlertTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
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
class DiagnosticsAndSilentPolicyTest {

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
        DiagnosticLogger.setEnabled(context, false)
        DiagnosticLogger.clear(context)
        database = Room.inMemoryDatabaseBuilder(context, AlertFoldDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = AlertBundlerRepository(database)
    }

    @After
    fun tearDown() {
        DiagnosticLogger.setEnabled(context, false)
        DiagnosticLogger.clear(context)
        database.close()
    }

    @Test
    fun `diagnostic logger is off by default, ignores writes when off, persists and caps at 500 entries`() {
        assertFalse(DiagnosticLogger.isEnabled(context))
        assertFalse(DiagnosticLogger.log(context, "POST", "should_not_record"))
        assertTrue(DiagnosticLogger.readEntries(context).isEmpty())

        DiagnosticLogger.setEnabled(context, true)
        assertTrue(DiagnosticLogger.isEnabled(context))

        for (i in 1..520) {
            assertTrue(DiagnosticLogger.log(context, "TEST", "entry=$i", timestampMillis = 1_000L + i))
        }

        val entries = DiagnosticLogger.readEntries(context)
        assertEquals(DiagnosticLogger.MAX_ENTRIES, entries.size)
        assertFalse(entries.first().contains("entry=1"))
        assertTrue(entries.first().contains("entry=21"))
        assertTrue(entries.last().contains("entry=520"))

        // Clear removes all entries without turning off the toggle
        DiagnosticLogger.clear(context)
        assertTrue(DiagnosticLogger.readEntries(context).isEmpty())
        assertTrue(DiagnosticLogger.isEnabled(context))

        // Turning off stops recording again
        DiagnosticLogger.setEnabled(context, false)
        assertFalse(DiagnosticLogger.log(context, "POST", "after_off"))
        assertTrue(DiagnosticLogger.readEntries(context).isEmpty())
    }

    @Test
    fun `diagnostic logging preference defaults to false and syncs with DiagnosticLogger`() = runBlocking {
        val prefsRepo = UserPreferencesRepository(context)
        assertFalse(prefsRepo.preferences.first().diagnosticLoggingEnabled)

        prefsRepo.setDiagnosticLoggingEnabled(true)
        assertTrue(prefsRepo.preferences.first().diagnosticLoggingEnabled)
        assertTrue(DiagnosticLogger.isEnabled(context))

        prefsRepo.setDiagnosticLoggingEnabled(false)
        assertFalse(prefsRepo.preferences.first().diagnosticLoggingEnabled)
        assertFalse(DiagnosticLogger.isEnabled(context))
    }

    @Test
    fun `newBundleReason explains splits without logging alert text or images`() = runBlocking {
        repository.ensureSeeded()
        val rule = repository.getRule("rule_eufy")!!
        val base = System.currentTimeMillis() - 600_000L

        val first = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|diag1",
            title = "SECRET_TITLE_DOORBELL",
            caption = "SECRET_CAPTION_PERSON",
            searchText = "SECRET_TITLE_DOORBELL SECRET_CAPTION_PERSON",
            imageRef = "file:///secret_thumb_1.jpg",
            postedAtMillis = base,
            continueWindowSeconds = 180
        )
        assertTrue(first.newBundleReason.startsWith("no_previous_bundle"))
        assertFalse(first.newBundleReason.contains("SECRET_"))
        assertFalse(first.newBundleReason.contains("secret_thumb"))

        // Expired collecting bundle past follow-up window -> starts new bundle with explanation
        val second = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|diag2",
            title = "SECRET_TITLE_PATIO",
            caption = "SECRET_CAPTION_DOG",
            searchText = "SECRET_TITLE_PATIO SECRET_CAPTION_DOG",
            imageRef = "file:///secret_thumb_2.jpg",
            postedAtMillis = base + 300_000L,
            continueWindowSeconds = 180
        )
        assertNotEquals(first.bundle.bundle.id, second.bundle.bundle.id)
        assertTrue(second.newBundleReason.startsWith("expired_collecting_past_followup"))
        assertFalse(second.newBundleReason.contains("SECRET_"))
        assertFalse(second.newBundleReason.contains("secret_thumb"))

        // Finalized bundle past follow-up window -> followup_window_ended
        repository.finalizeBundle(second.bundle.bundle.id, continueWindowSeconds = 180)
        val third = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|diag3",
            title = "SECRET_TITLE_GARAGE",
            caption = "SECRET_CAPTION_CAR",
            searchText = "SECRET_TITLE_GARAGE SECRET_CAPTION_CAR",
            imageRef = "file:///secret_thumb_3.jpg",
            postedAtMillis = base + 550_000L,
            continueWindowSeconds = 180
        )
        assertTrue(third.newBundleReason.startsWith("followup_window_ended"))
        assertFalse(third.newBundleReason.contains("SECRET_"))

        // Dismissed bundle -> previous_dismissed
        repository.dismissBundle(third.bundle.bundle.id)
        val fourth = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|diag4",
            title = "SECRET_TITLE_BACK",
            caption = "SECRET_CAPTION_MOTION",
            searchText = "SECRET_TITLE_BACK SECRET_CAPTION_MOTION",
            imageRef = "file:///secret_thumb_4.jpg",
            postedAtMillis = base + 560_000L,
            continueWindowSeconds = 180
        )
        assertTrue(fourth.newBundleReason.startsWith("previous_dismissed"))
        assertFalse(fourth.newBundleReason.contains("SECRET_"))
    }

    @Test
    fun `publisher logs post and cancel only when diagnostic logging is enabled and omits alert text`() = runBlocking {
        val publisher = LocalNotificationPublisher(context)
        val now = 1_760_000_000_000L
        val item = BundleWithEvents(
            bundle = AlertBundleEntity(
                id = "b_log",
                ruleId = "rule_eufy",
                appName = "Eufy Security",
                packageName = "com.oceanwing.battery.cam",
                title = "PRIVATE_CAMERA_NAME",
                movementSummary = "PRIVATE_SUMMARY",
                selectionRationale = "PRIVATE_RATIONALE",
                status = BundleStatus.READY,
                startedAtMillis = now,
                updatedAtMillis = now,
                bestEventId = "ev_log",
                notificationId = 9303
            ),
            events = listOf(
                CameraEventEntity(
                    id = "ev_log",
                    bundleId = "b_log",
                    cameraZone = "PRIVATE_ZONE",
                    caption = "PRIVATE_ALERT_TEXT",
                    imageRef = "file:///private_photo.jpg",
                    capturedAtMillis = now
                )
            )
        )

        // With logging OFF: nothing written
        assertTrue(publisher.publishBundleNotification(item, silentUpdate = false))
        publisher.cancelBundleNotification(9303)
        assertTrue(DiagnosticLogger.readEntries(context).isEmpty())

        // With logging ON: POST and CANCEL recorded without any alert text or image path
        DiagnosticLogger.setEnabled(context, true)
        assertTrue(publisher.publishBundleNotification(item, silentUpdate = true))
        val notif = Shadows.shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.last()
        assertTrue((notif.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0)
        publisher.cancelBundleNotification(9303)

        val logText = DiagnosticLogger.readLogText(context)
        assertTrue(logText.contains("[POST]"))
        assertTrue(logText.contains("silent=true"))
        assertTrue(logText.contains("[CANCEL]"))
        assertFalse(logText.contains("PRIVATE_"))
        assertFalse(logText.contains("private_photo"))
    }

    @Test
    fun `system removal reason records without changing windows or swiped state even with logging off`() = runBlocking {
        repository.ensureSeeded()
        val rule = repository.getRule("rule_eufy")!!
        val base = System.currentTimeMillis() - 10_000L

        assertFalse(DiagnosticLogger.isEnabled(context))
        val first = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|sys1",
            title = "Front Door",
            caption = "Motion",
            searchText = "Front Door Motion",
            imageRef = "",
            postedAtMillis = base,
            continueWindowSeconds = 180
        )
        val finalized = repository.finalizeBundle(first.bundle.bundle.id, continueWindowSeconds = 180)!!
        val removalReasonCode = NotificationListenerService.REASON_TIMEOUT
        val removalAt = base + 8_000L

        val affected = repository.recordSystemRemovalReasonByNotificationId(
            notificationId = finalized.bundle.notificationId,
            reasonCode = removalReasonCode,
            reasonAtMillis = removalAt
        )
        assertEquals(listOf(finalized.bundle.id), affected)

        val updated = repository.getBundleWithEvents(finalized.bundle.id)!!.bundle
        assertEquals(BundleReasons.removedBySystemOrOtherApp(removalReasonCode), updated.statusReason)
        assertEquals(removalAt, updated.statusReasonAtMillis)
        assertEquals(BundleStatus.READY, updated.status)
        assertFalse(updated.isSwiped)
        assertEquals(finalized.bundle.windowEndsAtMillis, updated.windowEndsAtMillis)
        assertEquals(finalized.bundle.extendUntilMillis, updated.extendUntilMillis)
        assertTrue(DiagnosticLogger.readEntries(context).isEmpty())
    }

    @Test
    fun `diagnostic logger writes strictly off the caller main thread`() {
        DiagnosticLogger.setEnabled(context, true)
        val callerThreadName = Thread.currentThread().name

        assertTrue(DiagnosticLogger.log(context, "POST", "bundle=bg notifId=1001 events=2 silent=false"))
        val entries = DiagnosticLogger.readEntries(context)
        assertEquals(1, entries.size)
        val writeThread = DiagnosticLogger.lastWriteThreadName
        assertNotNull(writeThread)
        assertNotEquals("Log must write off the main/caller thread", callerThreadName, writeThread)
        assertEquals("eufyalert-diag-log", writeThread)
    }

    @Test
    fun `removal logging includes only own notifications and enabled bundled apps`() = runBlocking {
        repository.ensureSeeded()
        val eufyRule = repository.getRule("rule_eufy")!!
        val isEufyBundled = repository.getEnabledRuleForPackage(eufyRule.packageName) != null
        val isOtherBundled = repository.getEnabledRuleForPackage("com.random.unrelated.chat") != null

        assertTrue(shouldLogRemoval(isOwnPackage = true, isBundledApp = false))
        assertTrue(shouldLogRemoval(isOwnPackage = false, isBundledApp = isEufyBundled))
        assertFalse(shouldLogRemoval(isOwnPackage = false, isBundledApp = isOtherBundled))

        // Disabled rule must not be treated as a bundled app for removal logging.
        repository.upsertRule(eufyRule.copy(enabled = false))
        val isDisabledBundled = repository.getEnabledRuleForPackage(eufyRule.packageName) != null
        assertFalse(shouldLogRemoval(isOwnPackage = false, isBundledApp = isDisabledBundled))
    }

    @Test
    fun `reasons 10 and 11 on own notifications are treated and logged as removed by system or another app`() = runBlocking {
        repository.ensureSeeded()
        val rule = repository.getRule("rule_eufy")!!
        val base = System.currentTimeMillis() - 15_000L

        assertTrue(isOwnPackageSelfCancel(NotificationListenerService.REASON_APP_CANCEL))
        assertTrue(isOwnPackageSelfCancel(NotificationListenerService.REASON_APP_CANCEL_ALL))
        assertFalse(isOwnPackageSelfCancel(NotificationListenerService.REASON_LISTENER_CANCEL))
        assertFalse(isOwnPackageSelfCancel(NotificationListenerService.REASON_LISTENER_CANCEL_ALL))
        assertTrue(isSystemOrOtherAppOwnRemoval(NotificationListenerService.REASON_LISTENER_CANCEL))
        assertTrue(isSystemOrOtherAppOwnRemoval(NotificationListenerService.REASON_LISTENER_CANCEL_ALL))
        assertFalse(isSystemOrOtherAppOwnRemoval(NotificationListenerService.REASON_APP_CANCEL))
        assertFalse(isSystemOrOtherAppOwnRemoval(NotificationListenerService.REASON_CANCEL))
        assertFalse(isSystemOrOtherAppOwnRemoval(-1))

        val log10 = formatOwnRemovalLogMessage(notifId = 5555, reason = NotificationListenerService.REASON_LISTENER_CANCEL)
        val log11 = formatOwnRemovalLogMessage(notifId = 5555, reason = NotificationListenerService.REASON_LISTENER_CANCEL_ALL)
        assertTrue(log10.contains("Removed by system or another app (reason 10)"))
        assertTrue(log11.contains("Removed by system or another app (reason 11)"))

        val first = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|r10",
            title = "Front Door",
            caption = "Motion",
            searchText = "Front Door Motion",
            imageRef = "",
            postedAtMillis = base,
            continueWindowSeconds = 180
        )
        val finalized = repository.finalizeBundle(first.bundle.bundle.id, continueWindowSeconds = 180)!!

        repository.recordSystemRemovalReasonByNotificationId(
            notificationId = finalized.bundle.notificationId,
            reasonCode = NotificationListenerService.REASON_LISTENER_CANCEL,
            reasonAtMillis = base + 5_000L
        )
        val after10 = repository.getBundleWithEvents(finalized.bundle.id)!!.bundle
        assertEquals("Removed by system or another app (reason 10)", after10.statusReason)
        assertEquals(base + 5_000L, after10.statusReasonAtMillis)
        assertFalse(after10.isSwiped)
        assertEquals(finalized.bundle.extendUntilMillis, after10.extendUntilMillis)

        repository.recordSystemRemovalReasonByNotificationId(
            notificationId = finalized.bundle.notificationId,
            reasonCode = NotificationListenerService.REASON_LISTENER_CANCEL_ALL,
            reasonAtMillis = base + 7_000L
        )
        val after11 = repository.getBundleWithEvents(finalized.bundle.id)!!.bundle
        assertEquals("Removed by system or another app (reason 11)", after11.statusReason)
        assertEquals(base + 7_000L, after11.statusReasonAtMillis)
        assertFalse(after11.isSwiped)
    }

    @Test
    fun `posting a bundle again clears system removal label while preserving swipe reason`() = runBlocking {
        repository.ensureSeeded()
        val rule = repository.getRule("rule_eufy")!!
        val base = System.currentTimeMillis() - 10_000L

        val first = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|clearlabel",
            title = "Patio",
            caption = "Motion",
            searchText = "Patio Motion",
            imageRef = "",
            postedAtMillis = base,
            continueWindowSeconds = 180
        )
        val bundleId = first.bundle.bundle.id
        val notifId = first.bundle.bundle.notificationId

        repository.markBundlePosted(bundleId)
        repository.recordSystemRemovalReasonByNotificationId(
            notificationId = notifId,
            reasonCode = NotificationListenerService.REASON_LISTENER_CANCEL,
            reasonAtMillis = base + 3_000L
        )
        assertEquals(
            "Removed by system or another app (reason 10)",
            repository.getBundleWithEvents(bundleId)!!.bundle.statusReason
        )

        // Reposting clears the system removal label and timestamp.
        repository.markBundlePosted(bundleId)
        val afterRepost = repository.getBundleWithEvents(bundleId)!!.bundle
        assertTrue(afterRepost.hasPostedNotification)
        assertEquals("", afterRepost.statusReason)
        assertEquals(0L, afterRepost.statusReasonAtMillis)

        // Swipe reason must remain intact if markBundlePosted is called on a swiped bundle.
        repository.markBundleSwipedByNotificationId(notifId, BundleReasons.SWIPED_AWAY, base + 4_000L)
        repository.markBundlePosted(bundleId)
        val afterSwipe = repository.getBundleWithEvents(bundleId)!!.bundle
        assertEquals(BundleReasons.SWIPED_AWAY, afterSwipe.statusReason)
        assertEquals(base + 4_000L, afterSwipe.statusReasonAtMillis)
    }

    @Test
    fun `MIGRATION_11_12 preserves existing bundles and defaults hasPostedNotification to false`() = runBlocking {
        val dbFile = File(context.cacheDir, "migration_11_12_test.db").apply { delete() }
        File(dbFile.path + "-wal").delete()
        File(dbFile.path + "-shm").delete()

        val rawDb = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            rawDb.execSQL(
                "CREATE TABLE IF NOT EXISTS `camera_priorities` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, `enabled` INTEGER NOT NULL, PRIMARY KEY(`id`))"
            )
            rawDb.execSQL(
                "CREATE TABLE IF NOT EXISTS `app_rules` (`id` TEXT NOT NULL, `appName` TEXT NOT NULL, `packageName` TEXT NOT NULL, `iconKey` TEXT NOT NULL, `accentHex` INTEGER NOT NULL, `enabled` INTEGER NOT NULL, `windowSeconds` INTEGER NOT NULL, `minEventsToBundle` INTEGER NOT NULL, `thumbnailPriority` TEXT NOT NULL, `autoNotify` INTEGER NOT NULL, `showFullCollapsedImage` INTEGER NOT NULL, PRIMARY KEY(`id`))"
            )
            rawDb.execSQL(
                "CREATE TABLE IF NOT EXISTS `alert_bundles` (`id` TEXT NOT NULL, `ruleId` TEXT NOT NULL, `appName` TEXT NOT NULL, `packageName` TEXT NOT NULL, `iconKey` TEXT NOT NULL, `accentHex` INTEGER NOT NULL, `title` TEXT NOT NULL, `movementSummary` TEXT NOT NULL, `selectionRationale` TEXT NOT NULL, `status` TEXT NOT NULL, `windowSeconds` INTEGER NOT NULL, `windowEndsAtMillis` INTEGER NOT NULL, `startedAtMillis` INTEGER NOT NULL, `updatedAtMillis` INTEGER NOT NULL, `bestEventId` TEXT, `isManualCover` INTEGER NOT NULL, `isExpanded` INTEGER NOT NULL, `isShadeExpanded` INTEGER NOT NULL, `notificationId` INTEGER NOT NULL, `extendUntilMillis` INTEGER NOT NULL, `isSwiped` INTEGER NOT NULL, `statusReason` TEXT NOT NULL, `statusReasonAtMillis` INTEGER NOT NULL, PRIMARY KEY(`id`))"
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
                "INSERT INTO `alert_bundles` VALUES ('b_v11', 'rule_eufy', 'Eufy Security', 'com.oceanwing.battery.cam', 'EUFY', 4279552248, 'Doorbell', 'Summary', 'Rationale', 'READY', 60, 0, 1000, 2000, NULL, 0, 0, 0, 8888, 181000, 1, 'Swiped away', 50000)"
            )
            rawDb.version = 11
        } finally {
            rawDb.close()
        }

        val migrated = Room.databaseBuilder(context, AlertFoldDatabase::class.java, dbFile.absolutePath)
            .addMigrations(
                AlertFoldDatabase.MIGRATION_11_12,
                AlertFoldDatabase.MIGRATION_12_13
            )
            .allowMainThreadQueries()
            .build()
        try {
            val loaded = migrated.alertBundleDao().getBundleWithEvents("b_v11")!!.bundle
            assertNotNull(loaded)
            assertTrue(loaded.isSwiped)
            assertEquals("Swiped away", loaded.statusReason)
            assertFalse(loaded.hasPostedNotification)

            migrated.alertBundleDao().markPosted("b_v11")
            assertTrue(migrated.alertBundleDao().getBundleWithEvents("b_v11")!!.bundle.hasPostedNotification)
        } finally {
            migrated.close()
            dbFile.delete()
            File(dbFile.path + "-wal").delete()
            File(dbFile.path + "-shm").delete()
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h3200dp-xxhdpi")
    fun `SettingsScreen shows exact Saved Thumbnails description and Diagnostics card with toggle and buttons`() {
        var toggledTo: Boolean? = null
        var cleared = false

        DiagnosticLogger.setEnabled(context, true)
        DiagnosticLogger.log(context, "POST", "bundle=b1 notifId=1001 events=2 silent=false")

        composeTestRule.setContent {
            EufyAlertTheme {
                SettingsScreen(
                    hasNotificationPermission = true,
                    hasNotificationAccess = true,
                    preferences = UserPreferences(diagnosticLoggingEnabled = false),
                    dismissedCount = 0,
                    onPermissionResult = {},
                    onOpenNotificationAccess = {},
                    onToggleAutoNotify = {},
                    onToggleAutoDismissOriginals = {},
                    onSelectSettleDelay = {},
                    onSelectDefaultWindow = {},
                    onChangeContinueWindow = {},
                    onChangeMaxShadeRows = {},
                    onToggleOverflowLink = {},
                    onToggleCompactGrid = {},
                    onSendShadePreview = {},
                    onBackupDevices = {},
                    onRestoreDevices = {},
                    onOpenSaveThumbnails = {},
                    onSelectAutoDeleteDays = {},
                    onClearDismissed = {},
                    onAddTriggerWord = {},
                    onRemoveTriggerWord = {},
                    onResetTriggerWords = {},
                    onToggleDiagnosticLogging = { toggledTo = it },
                    onClearDiagnosticLog = { cleared = true },
                    onDiagnosticLogCopied = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        val expectedDesc = "Helps you recover alert snapshots if a camera or its storage is stolen or damaged. " +
            "These may be useful for police or insurance. Only images received in notifications are saved, not video. " +
            "Export important images to keep a separate copy, since auto-delete may remove them from the app."

        // Expand Storage to inspect Save Thumbnail's full theft recovery description
        composeTestRule.onNodeWithTag("settings_section_header_storage").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("settings_save_thumbnail_description", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains(expectedDesc, substring = false)

        // Collapse Storage and expand About to inspect Diagnostics
        composeTestRule.onNodeWithTag("settings_section_header_storage").performClick()
        composeTestRule.onNodeWithTag("settings_section_header_about").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("settings_diagnostics_card")
            .assertIsDisplayed()

        composeTestRule.onNodeWithTag("diagnostics_logging_switch")
            .assertIsOff()
            .performClick()
        assertEquals(true, toggledTo)

        composeTestRule.onNodeWithTag("diagnostics_view_button")
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("diagnostics_log_text")
            .assertTextContains("bundle=b1", substring = true)
        composeTestRule.onNodeWithTag("diagnostics_dialog_close_button").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("diagnostics_copy_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("diagnostics_clear_button")
            .assertIsDisplayed()
            .performClick()
        assertTrue(cleared)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1400dp-xxhdpi")
    fun `BundlesScreen shows system or other app removal reason`() {
        val now = 1_760_000_500_000L
        val removedBundle = BundleWithEvents(
            bundle = AlertBundleEntity(
                id = "b_sys",
                ruleId = "rule_eufy",
                appName = "Eufy Security",
                packageName = "com.oceanwing.battery.cam",
                title = "Doorbell",
                movementSummary = "",
                selectionRationale = "",
                status = BundleStatus.READY,
                startedAtMillis = now - 60_000L,
                updatedAtMillis = now - 10_000L,
                bestEventId = "ev_sys",
                isSwiped = false,
                statusReason = BundleReasons.removedBySystemOrOtherApp(18),
                statusReasonAtMillis = now - 5_000L,
                extendUntilMillis = now + 60_000L
            ),
            events = listOf(CameraEventEntity("ev_sys", "b_sys", "Doorbell", "Person", "", now - 10_000L))
        )

        composeTestRule.setContent {
            EufyAlertTheme {
                BundlesScreen(
                    bundles = listOf(removedBundle),
                    activeRulesCount = 1,
                    totalAlertsFolded = 1,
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
        composeTestRule.onNodeWithTag("bundle_collapsed_reason_b_sys", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("Removed by system or another app (reason 18) · ", substring = true)
    }
}
