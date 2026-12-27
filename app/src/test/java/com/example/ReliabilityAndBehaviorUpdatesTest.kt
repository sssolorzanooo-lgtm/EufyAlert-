package com.example

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.os.Process
import android.os.UserHandle
import android.service.notification.StatusBarNotification
import androidx.compose.ui.test.assertIsDisplayed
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
import com.example.data.UserPreferences
import com.example.data.UserPreferencesRepository
import com.example.notifications.AlertFoldNotificationListener
import com.example.notifications.NotificationAccessHelper
import com.example.ui.screens.BundleDayGrouping
import com.example.ui.screens.BundleScrollRequest
import com.example.ui.screens.BundlesScreen
import com.example.ui.theme.EufyAlertTheme
import com.example.updates.AppUpdateManager
import com.example.updates.UpdateCheckResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReliabilityAndBehaviorUpdatesTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Application
    private lateinit var originalInvoker: (ComponentName) -> Unit

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        originalInvoker = NotificationAccessHelper.rebindInvoker
        Shadows.shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        context.getSystemService(NotificationManager::class.java).cancelAll()
    }

    @After
    fun tearDown() {
        NotificationAccessHelper.rebindInvoker = originalInvoker
        context.getSystemService(NotificationManager::class.java).cancelAll()
    }

    // --- 1. Only save last update check time after GitHub responds successfully (incl. NoReleaseYet) ---

    @Test
    fun `checkAndRecordIfSuccessful saves timestamp only on UpdateAvailable, UpToDate, and NoReleaseYet`() = runBlocking {
        val releaseJson = """
            {
              "tag_name": "build-10",
              "assets": [
                {
                  "name": "EufyAlert-build-10.apk",
                  "browser_download_url": "https://github.com/sssolorzanooo-lgtm/EufyAlert-/releases/download/build-10/EufyAlert-build-10.apk",
                  "size": 1024
                }
              ]
            }
        """.trimIndent()

        val savedTimestamps = mutableListOf<Long>()
        val okClient = mockClient { req -> jsonResponse(req, 200, releaseJson) }

        val available = AppUpdateManager(okClient).checkAndRecordIfSuccessful(currentBuild = 2, nowMillis = 100L) {
            savedTimestamps.add(it)
        }
        assertTrue(available is UpdateCheckResult.UpdateAvailable)
        assertEquals(listOf(100L), savedTimestamps)

        val upToDate = AppUpdateManager(okClient).checkAndRecordIfSuccessful(currentBuild = 10, nowMillis = 200L) {
            savedTimestamps.add(it)
        }
        assertTrue(upToDate is UpdateCheckResult.UpToDate)
        assertEquals(listOf(100L, 200L), savedTimestamps)

        val noReleaseClient = mockClient { req -> jsonResponse(req, 404, """{"message":"Not Found"}""") }
        val noRelease = AppUpdateManager(noReleaseClient).checkAndRecordIfSuccessful(currentBuild = 1, nowMillis = 300L) {
            savedTimestamps.add(it)
        }
        assertTrue(noRelease is UpdateCheckResult.NoReleaseYet)
        assertEquals(listOf(100L, 200L, 300L), savedTimestamps)

        val serverErrorClient = mockClient { req -> jsonResponse(req, 502, "Bad Gateway") }
        val serverErr = AppUpdateManager(serverErrorClient).checkAndRecordIfSuccessful(currentBuild = 1, nowMillis = 400L) {
            savedTimestamps.add(it)
        }
        assertTrue(serverErr is UpdateCheckResult.Error)
        assertEquals(listOf(100L, 200L, 300L), savedTimestamps)

        val offlineClient = mockClient { throw IOException("No network") }
        val offlineErr = AppUpdateManager(offlineClient).checkAndRecordIfSuccessful(currentBuild = 1, nowMillis = 500L) {
            savedTimestamps.add(it)
        }
        assertTrue(offlineErr is UpdateCheckResult.Error)
        assertEquals("Errors must not save last update check time", listOf(100L, 200L, 300L), savedTimestamps)
    }

    // --- 2. Tapping a notification expands that bundle's day and scrolls to the bundle ---

    @Test
    fun `findBundleListItemIndex maps expanded and collapsed days accurately`() {
        val tz = TimeZone.getTimeZone("UTC")
        val now = 1_766_850_000_000L // Dec 27, 2025
        val dayMs = 86_400_000L
        val todayBundle = makeBundle("b_today", now - 1_000L)
        val yesterdayBundle = makeBundle("b_yesterday", now - dayMs)
        val olderBundle = makeBundle("b_older", now - 3 * dayMs)
        val groups = BundleDayGrouping.groupBundlesByDay(
            bundles = listOf(todayBundle, yesterdayBundle, olderBundle),
            nowMillis = now,
            timeZone = tz
        )
        val olderDayKey = BundleDayGrouping.formatDayKey(now - 3 * dayMs, tz)

        // Header = 0, Today header = 1, b_today = 2, Yesterday header = 3 (collapsed), Older header = 4 (collapsed)
        assertEquals(2, BundleDayGrouping.findBundleListItemIndex(groups, emptySet(), "b_today"))
        assertNull(BundleDayGrouping.findBundleListItemIndex(groups, emptySet(), "b_yesterday"))
        assertNull(BundleDayGrouping.findBundleListItemIndex(groups, emptySet(), "b_older"))

        // Expanding older day makes b_older visible right after its header (index 5).
        assertEquals(5, BundleDayGrouping.findBundleListItemIndex(groups, setOf(olderDayKey), "b_older"))
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h900dp-xxhdpi")
    fun `BundlesScreen expands target day and scrolls to requested bundle from notification tap`() {
        val now = 1_766_850_000_000L
        val dayMs = 86_400_000L
        val todayBundles = (1..6).map { i -> makeBundle("b_today_$i", now - i * 60_000L) }
        val olderBundle = makeBundle("b_target_old", now - 4 * dayMs)
        val olderDayKey = BundleDayGrouping.formatDayKey(now - 4 * dayMs, TimeZone.getDefault())
        var consumedToken: Long? = null

        composeTestRule.setContent {
            EufyAlertTheme {
                BundlesScreen(
                    bundles = todayBundles + olderBundle,
                    activeRulesCount = 1,
                    totalAlertsFolded = 7,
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
                    onClearAllBundles = {},
                    expandedDayKeys = setOf(olderDayKey),
                    scrollToBundleRequest = BundleScrollRequest(
                        bundleId = "b_target_old",
                        dayKey = olderDayKey,
                        token = 42L
                    ),
                    onConsumeScrollToBundle = { consumedToken = it }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("bundle_card_b_target_old").assertIsDisplayed()
        assertEquals(42L, consumedToken)
    }

    // --- 3. requestRebind on disconnect/app open + missed alerts without duplicates or reposting swiped bundles ---

    @Test
    fun `requestListenerRebind triggers only when enabled and onListenerDisconnected invokes it`() {
        val reboundComponents = mutableListOf<ComponentName>()
        NotificationAccessHelper.rebindInvoker = { reboundComponents.add(it) }

        // With notification access disabled, requestListenerRebind should be skipped.
        assertFalse(NotificationAccessHelper.requestListenerRebind(context))
        assertTrue(reboundComponents.isEmpty())

        // Enable notification access in Settings.Secure shadow.
        enableNotificationListenerAccess()
        assertTrue(NotificationAccessHelper.requestListenerRebind(context))
        assertEquals(1, reboundComponents.size)
        assertEquals(AlertFoldNotificationListener::class.java.name, reboundComponents.first().className)

        // Disconnect event should call requestRebind again.
        val service = Robolectric.buildService(AlertFoldNotificationListener::class.java).create().get()
        try {
            service.onListenerDisconnected()
            assertEquals(2, reboundComponents.size)
            assertEquals(AlertFoldNotificationListener::class.java.name, reboundComponents.last().className)
        } finally {
            service.onDestroy()
        }
    }

    @Test
    fun `processMissedActiveNotifications skips duplicates, preserves swiped bundles, and captures new alerts once`() = runBlocking {
        val db = AlertFoldDatabase.getInstance(context)
        val repo = AlertBundlerRepository(db)
        repo.ensureSeeded()
        val rule = repo.getRule("rule_eufy")!!
        val nm = context.getSystemService(NotificationManager::class.java)

        val now = System.currentTimeMillis()
        val service = Robolectric.buildService(AlertFoldNotificationListener::class.java).create().get()
        try {
            // Feed: (1) duplicate already in swiped bundle, (2) new alert falling into swiped bundle,
            // (3) non-matching Eufy alert (no trigger word), (4) own-package alert.
            val dupSbn = makeSbn(
                pkg = rule.packageName,
                id = 101,
                keyTag = "swiped_key",
                title = "Doorbell",
                text = "Person detected",
                postTime = now - 30_000L
            )
            // Pre-record an alert that belongs to a swiped bundle using the exact sbn.key.
            val existing = repo.recordLiveNotification(
                rule = rule,
                sourceKey = dupSbn.key,
                title = "Doorbell",
                caption = "Person detected",
                searchText = "Doorbell Person detected",
                imageRef = "",
                postedAtMillis = now - 30_000L,
                lastPostTimeMillis = now - 30_000L
            )
            repo.markBundlePosted(existing.bundle.bundle.id)
            repo.markBundleSwipedByNotificationId(
                notificationId = existing.bundle.bundle.notificationId,
                reason = BundleReasons.SWIPED_AWAY,
                reasonAtMillis = now - 20_000L
            )
            nm.cancelAll()

            val newMissedInSwipedSbn = makeSbn(
                pkg = rule.packageName,
                id = 102,
                keyTag = "missed_new_key",
                title = "Walkway",
                text = "Human spotted",
                postTime = now - 5_000L
            )
            val ignoredSbn = makeSbn(
                pkg = rule.packageName,
                id = 103,
                keyTag = "ignored_key",
                title = "Doorbell",
                text = "Firmware updated",
                postTime = now - 4_000L
            )
            val ownSbn = makeSbn(
                pkg = context.packageName,
                id = 999,
                keyTag = "own_key",
                title = "Doorbell",
                text = "Person detected",
                postTime = now - 3_000L
            )

            val processedFirst = service.processMissedActiveNotifications(
                arrayOf(dupSbn, newMissedInSwipedSbn, ignoredSbn, ownSbn)
            )
            assertEquals("Only the single genuinely new matching alert should be processed", 1, processedFirst)

            val afterFirst = repo.getBundleWithEvents(existing.bundle.bundle.id)!!
            assertEquals("Duplicate must not be added; only original + new missed alert", 2, afterFirst.events.size)
            assertTrue("Swiped bundle must remain swiped during missed-alert scan", afterFirst.bundle.isSwiped)
            assertTrue(
                "Swiped bundle notification must not be reposted",
                Shadows.shadowOf(nm).allNotifications.isEmpty()
            )

            // Running the missed-alert scan again must be completely idempotent (0 new events).
            val processedSecond = service.processMissedActiveNotifications(
                arrayOf(dupSbn, newMissedInSwipedSbn)
            )
            assertEquals(0, processedSecond)
            assertEquals(2, repo.getBundleWithEvents(existing.bundle.bundle.id)!!.events.size)
        } finally {
            service.onDestroy()
            db.alertBundleDao().clearAll()
            db.cameraEventDao().clearAll()
        }
    }

    // --- 4. Default auto-delete is 7 days without deleting existing bundles because default changed ---

    @Test
    fun `default auto-delete is 7 days and migrating an unset default protects existing bundles`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AlertFoldDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val repo = AlertBundlerRepository(db)
        val prefsRepo = UserPreferencesRepository(context)
        try {
            assertEquals(7, UserPreferences().autoDeleteDays)
            val now = 1_766_850_000_000L
            val dayMs = 86_400_000L

            // Insert a 10-day-old existing bundle before migration.
            val oldExisting = AlertBundleEntity(
                id = "b_old_existing",
                ruleId = "rule_eufy",
                appName = "Eufy Security",
                packageName = "com.oceanwing.battery.cam",
                title = "Doorbell",
                movementSummary = "",
                selectionRationale = "",
                status = BundleStatus.READY,
                startedAtMillis = now - 10 * dayMs,
                updatedAtMillis = now - 10 * dayMs,
                notificationId = 5001
            )
            db.alertBundleDao().upsertBundle(oldExisting)

            // Start from an unset DataStore regardless of test execution order.
            prefsRepo.clearAllForTest()

            // Migrate while auto_delete_days is unset and an existing bundle is present.
            prefsRepo.ensureAutoDeleteDefaultMigrated(hasExistingBundles = true, nowMillis = now)
            val migratedPrefs = prefsRepo.preferences.first()
            assertEquals(7, migratedPrefs.autoDeleteDays)
            assertEquals(now, migratedPrefs.autoDeleteProtectedBeforeMillis)

            // Pruning with the migrated protection floor must NOT delete the pre-existing 10-day-old bundle.
            val removedAfterMigration = repo.pruneOldBundles(
                retentionDays = migratedPrefs.autoDeleteDays,
                minUpdatedAtMillis = migratedPrefs.autoDeleteProtectedBeforeMillis,
                nowMillis = now
            )
            assertTrue(removedAfterMigration.isEmpty())
            assertNotNull(repo.getBundleWithEvents("b_old_existing"))

            // A new bundle created AFTER migration that ages past 7 days IS pruned normally.
            val newBundle = oldExisting.copy(
                id = "b_new_after_migration",
                startedAtMillis = now + 1_000L,
                updatedAtMillis = now + 1_000L,
                notificationId = 5002
            )
            db.alertBundleDao().upsertBundle(newBundle)
            val futureNow = now + 8 * dayMs
            val removedLater = repo.pruneOldBundles(
                retentionDays = migratedPrefs.autoDeleteDays,
                minUpdatedAtMillis = migratedPrefs.autoDeleteProtectedBeforeMillis,
                nowMillis = futureNow
            )
            assertEquals(listOf(5002), removedLater)
            assertNull(repo.getBundleWithEvents("b_new_after_migration"))
            assertNotNull(repo.getBundleWithEvents("b_old_existing"))

            // Explicit user selection lifts protection and applies to all bundles.
            prefsRepo.setAutoDeleteDays(7)
            val explicitPrefs = prefsRepo.preferences.first()
            assertEquals(0L, explicitPrefs.autoDeleteProtectedBeforeMillis)
            val removedAfterExplicit = repo.pruneOldBundles(
                retentionDays = explicitPrefs.autoDeleteDays,
                minUpdatedAtMillis = explicitPrefs.autoDeleteProtectedBeforeMillis,
                nowMillis = now
            )
            assertEquals(listOf(5001), removedAfterExplicit)
            assertNull(repo.getBundleWithEvents("b_old_existing"))
        } finally {
            db.close()
        }
    }

    private fun makeBundle(id: String, timestamp: Long) = BundleWithEvents(
        bundle = AlertBundleEntity(
            id = id,
            ruleId = "rule_eufy",
            appName = "Eufy Security",
            packageName = "com.oceanwing.battery.cam",
            title = "Camera $id",
            movementSummary = "",
            selectionRationale = "",
            status = BundleStatus.READY,
            startedAtMillis = timestamp,
            updatedAtMillis = timestamp,
            bestEventId = "ev_$id"
        ),
        events = listOf(
            CameraEventEntity(
                id = "ev_$id",
                bundleId = id,
                cameraZone = "Doorbell",
                caption = "Motion",
                imageRef = "",
                capturedAtMillis = timestamp
            )
        )
    )

    private fun makeSbn(
        pkg: String,
        id: Int,
        keyTag: String,
        title: String,
        text: String,
        postTime: Long
    ): StatusBarNotification {
        val notification = Notification.Builder(context)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .build()
        return StatusBarNotification(
            pkg,
            pkg,
            id,
            keyTag,
            Process.myUid(),
            Process.myPid(),
            0,
            notification,
            UserHandle.getUserHandleForUid(Process.myUid()),
            postTime
        )
    }

    private fun enableNotificationListenerAccess() {
        val component = ComponentName(context, AlertFoldNotificationListener::class.java)
        android.provider.Settings.Secure.putString(
            context.contentResolver,
            "enabled_notification_listeners",
            component.flattenToString()
        )
    }

    private fun mockClient(handler: (Request) -> Response): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain -> handler(chain.request()) }
            .build()

    private fun jsonResponse(request: Request, code: Int, body: String): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message(if (code in 200..299) "OK" else "Error")
            .body(body.toResponseBody("application/json".toMediaType()))
            .build()
}
