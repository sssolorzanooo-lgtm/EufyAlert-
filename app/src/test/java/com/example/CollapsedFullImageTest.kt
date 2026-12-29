package com.example

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.database.sqlite.SQLiteDatabase
import android.util.TypedValue
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AlertBundleEntity
import com.example.data.AlertFoldDatabase
import com.example.data.AppIconKey
import com.example.data.AppRuleEntity
import com.example.data.BundleStatus
import com.example.data.BundleWithEvents
import com.example.data.CameraEventEntity
import com.example.data.DeviceBackupManager
import com.example.notifications.LocalNotificationPublisher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CollapsedFullImageTest {

    private lateinit var context: Application
    private lateinit var publisher: LocalNotificationPublisher
    private val testRuleIds = listOf("rule_full_on_test", "rule_full_off_test")

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Shadows.shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        context.getSystemService(NotificationManager::class.java).cancelAll()
        publisher = LocalNotificationPublisher(context)
    }

    @After
    fun tearDown() = runBlocking {
        val dao = AlertFoldDatabase.getInstance(context).appRuleDao()
        testRuleIds.forEach { dao.deleteRule(it) }
    }

    @Suppress("DEPRECATION")
    private fun latestNotification(): Notification {
        val nm = context.getSystemService(NotificationManager::class.java)
        return Shadows.shadowOf(nm).allNotifications.last()
    }

    private fun makeBundle(ruleId: String, notifId: Int): BundleWithEvents {
        val now = 1_760_000_000_000L
        val events = listOf(
            CameraEventEntity(
                id = "ev_${notifId}_1",
                bundleId = "bundle_$notifId",
                cameraZone = "Doorbell",
                caption = "Person detected",
                imageRef = "",
                capturedAtMillis = now,
                priorityRank = 1
            ),
            CameraEventEntity(
                id = "ev_${notifId}_2",
                bundleId = "bundle_$notifId",
                cameraZone = "Walkway",
                caption = "Motion detected",
                imageRef = "",
                capturedAtMillis = now + 1_000L,
                priorityRank = 2
            )
        )
        return BundleWithEvents(
            bundle = AlertBundleEntity(
                id = "bundle_$notifId",
                ruleId = ruleId,
                appName = "Eufy Security",
                packageName = "com.oceanwing.battery.cam",
                title = "Doorbell",
                movementSummary = "",
                selectionRationale = "",
                status = BundleStatus.READY,
                startedAtMillis = now,
                updatedAtMillis = now + 1_000L,
                bestEventId = events.first().id,
                notificationId = notifId
            ),
            events = events
        )
    }

    private fun dpToPx(dp: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, context.resources.displayMetrics).roundToInt()

    @Test
    fun `migration 9 to 10 preserves existing data and defaults showFullCollapsedImage to true`() = runBlocking {
        val dbFile = File(context.cacheDir, "migration_9_10_test.db")
        dbFile.delete()
        File(dbFile.path + "-wal").delete()
        File(dbFile.path + "-shm").delete()

        val rawDb = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            rawDb.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `camera_priorities` (
                    `id` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `sortOrder` INTEGER NOT NULL,
                    `enabled` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            rawDb.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `app_rules` (
                    `id` TEXT NOT NULL,
                    `appName` TEXT NOT NULL,
                    `packageName` TEXT NOT NULL,
                    `iconKey` TEXT NOT NULL,
                    `accentHex` INTEGER NOT NULL,
                    `enabled` INTEGER NOT NULL,
                    `windowSeconds` INTEGER NOT NULL,
                    `minEventsToBundle` INTEGER NOT NULL,
                    `thumbnailPriority` TEXT NOT NULL,
                    `autoNotify` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            rawDb.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `alert_bundles` (
                    `id` TEXT NOT NULL,
                    `ruleId` TEXT NOT NULL,
                    `appName` TEXT NOT NULL,
                    `packageName` TEXT NOT NULL,
                    `iconKey` TEXT NOT NULL,
                    `accentHex` INTEGER NOT NULL,
                    `title` TEXT NOT NULL,
                    `movementSummary` TEXT NOT NULL,
                    `selectionRationale` TEXT NOT NULL,
                    `status` TEXT NOT NULL,
                    `windowSeconds` INTEGER NOT NULL,
                    `windowEndsAtMillis` INTEGER NOT NULL,
                    `startedAtMillis` INTEGER NOT NULL,
                    `updatedAtMillis` INTEGER NOT NULL,
                    `bestEventId` TEXT,
                    `isManualCover` INTEGER NOT NULL,
                    `isExpanded` INTEGER NOT NULL,
                    `isShadeExpanded` INTEGER NOT NULL,
                    `notificationId` INTEGER NOT NULL,
                    `extendUntilMillis` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            rawDb.execSQL("CREATE INDEX IF NOT EXISTS `index_alert_bundles_ruleId` ON `alert_bundles` (`ruleId`)")
            rawDb.execSQL("CREATE INDEX IF NOT EXISTS `index_alert_bundles_status` ON `alert_bundles` (`status`)")
            rawDb.execSQL("CREATE INDEX IF NOT EXISTS `index_alert_bundles_updatedAtMillis` ON `alert_bundles` (`updatedAtMillis`)")
            rawDb.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `camera_events` (
                    `id` TEXT NOT NULL,
                    `bundleId` TEXT NOT NULL,
                    `cameraZone` TEXT NOT NULL,
                    `caption` TEXT NOT NULL,
                    `imageRef` TEXT NOT NULL,
                    `capturedAtMillis` INTEGER NOT NULL,
                    `priorityRank` INTEGER NOT NULL,
                    `matchLabel` TEXT NOT NULL,
                    `sourceKey` TEXT NOT NULL,
                    `searchText` TEXT NOT NULL,
                    `waveNumber` INTEGER NOT NULL,
                    `lastPostTimeMillis` INTEGER NOT NULL,
                    PRIMARY KEY(`id`),
                    FOREIGN KEY(`bundleId`) REFERENCES `alert_bundles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            rawDb.execSQL("CREATE INDEX IF NOT EXISTS `index_camera_events_bundleId` ON `camera_events` (`bundleId`)")
            rawDb.execSQL("CREATE INDEX IF NOT EXISTS `index_camera_events_capturedAtMillis` ON `camera_events` (`capturedAtMillis`)")

            rawDb.execSQL("INSERT INTO `camera_priorities` VALUES ('cam_1', 'Doorbell', 0, 1)")
            rawDb.execSQL(
                """
                INSERT INTO `app_rules` VALUES (
                    'rule_eufy', 'Eufy Security', 'com.oceanwing.battery.cam', 'EUFY',
                    4279552248, 1, 60, 2, 'PRIORITY_ORDER', 1
                )
                """.trimIndent()
            )
            rawDb.execSQL(
                """
                INSERT INTO `alert_bundles` VALUES (
                    'b_v9', 'rule_eufy', 'Eufy Security', 'com.oceanwing.battery.cam', 'EUFY',
                    4279552248, 'Doorbell', 'Summary', 'Rationale', 'READY', 60, 0,
                    1000, 2000, 'ev_v9', 0, 0, 0, 5555, 0
                )
                """.trimIndent()
            )
            rawDb.execSQL(
                """
                INSERT INTO `camera_events` VALUES (
                    'ev_v9', 'b_v9', 'Doorbell', 'Motion', '', 1500, 1, 'Doorbell',
                    'eufy|v9', 'Doorbell Motion', 0, 12345
                )
                """.trimIndent()
            )
            rawDb.version = 9
        } finally {
            rawDb.close()
        }

        val migratedDb = Room.databaseBuilder(context, AlertFoldDatabase::class.java, dbFile.absolutePath)
            .addMigrations(
                AlertFoldDatabase.MIGRATION_7_8,
                AlertFoldDatabase.MIGRATION_8_9,
                AlertFoldDatabase.MIGRATION_9_10,
                AlertFoldDatabase.MIGRATION_10_11,
                AlertFoldDatabase.MIGRATION_11_12,
                AlertFoldDatabase.MIGRATION_12_13
            )
            .allowMainThreadQueries()
            .build()
        try {
            val migratedRule = migratedDb.appRuleDao().getRuleById("rule_eufy")
            assertNotNull("Existing rule must survive migration", migratedRule)
            assertTrue("Existing rule must default showFullCollapsedImage to true", migratedRule!!.showFullCollapsedImage)

            val priorities = migratedDb.cameraPriorityDao().getPrioritiesSnapshot()
            assertEquals(1, priorities.size)
            assertEquals("Doorbell", priorities[0].title)

            val bundle = migratedDb.alertBundleDao().getBundleWithEvents("b_v9")
            assertNotNull("Existing bundle must survive migration", bundle)
            assertEquals(1, bundle!!.events.size)
            assertEquals(12345L, bundle.events[0].lastPostTimeMillis)

            migratedDb.appRuleDao().upsertRule(migratedRule.copy(showFullCollapsedImage = false))
            assertFalse(migratedDb.appRuleDao().getRuleById("rule_eufy")!!.showFullCollapsedImage)
        } finally {
            migratedDb.close()
            dbFile.delete()
            File(dbFile.path + "-wal").delete()
            File(dbFile.path + "-shm").delete()
        }
    }

    @Suppress("DEPRECATION")
    @Test
    fun `publisher selects full or standard collapsed layout per rule toggle while leaving expanded untouched`() = runBlocking {
        val dao = AlertFoldDatabase.getInstance(context).appRuleDao()
        dao.upsertRule(
            AppRuleEntity(
                id = "rule_full_on_test",
                appName = "Eufy Security",
                packageName = "com.oceanwing.battery.cam",
                iconKey = AppIconKey.EUFY,
                showFullCollapsedImage = true
            )
        )
        dao.upsertRule(
            AppRuleEntity(
                id = "rule_full_off_test",
                appName = "Arlo",
                packageName = "com.arlo.app",
                iconKey = AppIconKey.ARLO,
                showFullCollapsedImage = false
            )
        )

        val parent = FrameLayout(context)

        // Toggle ON -> notif_bundle_collapsed_full (0dp top/bottom padding, 86x48dp fitCenter thumb)
        assertTrue(publisher.publishBundleNotification(makeBundle("rule_full_on_test", 9101)))
        val notifOn = latestNotification()
        assertEquals(R.layout.notif_bundle_collapsed_full, notifOn.contentView.layoutId)
        assertEquals(R.layout.notif_bundle_expanded, notifOn.bigContentView.layoutId)
        val viewOn = notifOn.contentView.apply(context, parent)
        val rootOn = viewOn.findViewById<View>(R.id.notif_collapsed_root)
        assertEquals(0, rootOn.paddingTop)
        assertEquals(0, rootOn.paddingBottom)
        val thumbOn = viewOn.findViewById<ImageView>(R.id.notif_cover_thumb)
        assertEquals(dpToPx(86f), thumbOn.layoutParams.width)
        assertEquals(dpToPx(48f), thumbOn.layoutParams.height)
        assertEquals(ImageView.ScaleType.FIT_CENTER, thumbOn.scaleType)

        // Toggle OFF -> notif_bundle_collapsed (original cropped behavior)
        assertTrue(publisher.publishBundleNotification(makeBundle("rule_full_off_test", 9102)))
        val notifOff = latestNotification()
        assertEquals(R.layout.notif_bundle_collapsed, notifOff.contentView.layoutId)
        assertEquals(R.layout.notif_bundle_expanded, notifOff.bigContentView.layoutId)
        val viewOff = notifOff.contentView.apply(context, parent)
        val thumbOff = viewOff.findViewById<ImageView>(R.id.notif_cover_thumb)
        assertEquals(ImageView.ScaleType.CENTER_CROP, thumbOff.scaleType)
    }

    @Test
    fun `backup decode preserves explicit false and defaults missing field to true`() {
        val explicitFalseJson = """
            {
              "app": "EufyAlert",
              "version": 2,
              "devices": [],
              "rules": [{"id": "r1", "appName": "Ring", "packageName": "com.ringapp", "showFullCollapsedImage": false}]
            }
        """.trimIndent()
        val decodedFalse = DeviceBackupManager.decodeBackupJson(explicitFalseJson)
        assertEquals(false, decodedFalse.rules?.first()?.showFullCollapsedImage)

        val defaultTrueJson = """
            {
              "app": "EufyAlert",
              "version": 2,
              "devices": [],
              "rules": [{"id": "r1", "appName": "Ring", "packageName": "com.ringapp"}]
            }
        """.trimIndent()
        val decodedDefault = DeviceBackupManager.decodeBackupJson(defaultTrueJson)
        assertEquals(true, decodedDefault.rules?.first()?.showFullCollapsedImage)
    }
}
