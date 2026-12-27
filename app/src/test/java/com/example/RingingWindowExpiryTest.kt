package com.example

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import com.example.data.AlertBundleEntity
import com.example.data.AlertBundlerRepository
import com.example.data.AlertFoldDatabase
import com.example.data.BundleStatus
import com.example.data.BundleWithEvents
import com.example.data.CameraEventEntity
import com.example.data.CameraPriorityMatcher
import com.example.data.RingerIconOption
import com.example.data.UserPreferencesRepository
import com.example.notifications.EndedRingingLaunchResult
import com.example.notifications.EventActionVault
import com.example.notifications.LocalNotificationPublisher
import com.example.notifications.RingingExpiryReceiver
import com.example.notifications.RingingExpiryScheduler
import com.example.notifications.RingingLaunchActivity
import com.example.ui.screens.BundlesScreen
import com.example.ui.theme.EufyAlertTheme
import kotlinx.coroutines.runBlocking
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RingingWindowExpiryTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Application
    private lateinit var notificationManager: NotificationManager
    private lateinit var alarmManager: AlarmManager
    private lateinit var publisher: LocalNotificationPublisher
    private lateinit var db: AlertFoldDatabase
    private lateinit var repository: AlertBundlerRepository

    private val eufyPkg = "com.oceanwing.battery.cam"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Shadows.shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        notificationManager = context.getSystemService(NotificationManager::class.java)
        alarmManager = context.getSystemService(AlarmManager::class.java)
        notificationManager.cancelAll()
        publisher = LocalNotificationPublisher(context)
        db = AlertFoldDatabase.getInstance(context)
        runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            db.clearAllTables()
            UserPreferencesRepository(context).setRingerIconKey(RingerIconOption.BELL.key)
        }
        repository = AlertBundlerRepository(db)
        EventActionVault.pruneTo(emptySet(), emptySet())
        Shadows.shadowOf(alarmManager).scheduledAlarms.clear()
    }

    private fun inflate(remoteViews: android.widget.RemoteViews): View =
        remoteViews.apply(context, FrameLayout(context))

    private fun makePendingIntent(action: String, requestCode: Int): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            Intent(action).setPackage(eufyPkg),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun registerFakeEufyLauncher() {
        val shadowPm = Shadows.shadowOf(context.packageManager)
        val launcherIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
            setPackage(eufyPkg)
        }
        val component = android.content.ComponentName(eufyPkg, "$eufyPkg.MainActivity")
        val activityInfo = ActivityInfo().apply {
            packageName = eufyPkg
            name = "$eufyPkg.MainActivity"
            exported = true
        }
        val resolveInfo = android.content.pm.ResolveInfo().apply {
            this.activityInfo = activityInfo
        }
        shadowPm.addResolveInfoForIntent(launcherIntent, resolveInfo)
        shadowPm.addActivityIfNotPresent(component)
        shadowPm.addIntentFilterForActivity(
            component,
            IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
        )
    }

    private fun makeRingingBundle(
        id: String = "b_ring",
        notifId: Int = 9601,
        status: BundleStatus = BundleStatus.READY,
        title: String = "Ringing Doorbell",
        extendUntilMillis: Long,
        isSwiped: Boolean = false,
        isExpanded: Boolean = false,
        baseTimeMillis: Long = 1_700_000_000_000L,
        events: List<CameraEventEntity> = listOf(
            CameraEventEntity(
                id = "${id}_ring",
                bundleId = id,
                cameraZone = "Doorbell",
                caption = "Someone is ringing",
                imageRef = "",
                capturedAtMillis = baseTimeMillis,
                priorityRank = 1,
                matchLabel = "Ringing Doorbell"
            )
        )
    ): BundleWithEvents = BundleWithEvents(
        bundle = AlertBundleEntity(
            id = id,
            ruleId = "rule_eufy",
            appName = "eufy",
            packageName = eufyPkg,
            title = title,
            movementSummary = "Doorbell",
            selectionRationale = "Ringing alert",
            status = status,
            windowSeconds = 60,
            windowEndsAtMillis = if (status == BundleStatus.COLLECTING) baseTimeMillis + 60_000L else 0L,
            startedAtMillis = baseTimeMillis,
            updatedAtMillis = baseTimeMillis,
            bestEventId = events.firstOrNull { CameraPriorityMatcher.isRingingEvent(it) }?.id ?: events.firstOrNull()?.id,
            isExpanded = isExpanded,
            notificationId = notifId,
            extendUntilMillis = extendUntilMillis,
            isSwiped = isSwiped,
            hasPostedNotification = true
        ),
        events = events
    )

    private fun makeNonRingingBundle(
        id: String = "b_walkway",
        notifId: Int = 9650,
        extendUntilMillis: Long,
        baseTimeMillis: Long = 1_700_000_000_000L
    ): BundleWithEvents {
        val ev = CameraEventEntity(
            id = "${id}_ev",
            bundleId = id,
            cameraZone = "Walkway",
            caption = "Person detected",
            imageRef = "",
            capturedAtMillis = baseTimeMillis,
            priorityRank = 1,
            matchLabel = "Walkway"
        )
        return BundleWithEvents(
            bundle = AlertBundleEntity(
                id = id,
                ruleId = "rule_eufy",
                appName = "eufy",
                packageName = eufyPkg,
                title = "Walkway",
                movementSummary = "Walkway",
                selectionRationale = "Priority match",
                status = BundleStatus.READY,
                windowSeconds = 60,
                windowEndsAtMillis = 0L,
                startedAtMillis = baseTimeMillis,
                updatedAtMillis = baseTimeMillis,
                bestEventId = ev.id,
                notificationId = notifId,
                extendUntilMillis = extendUntilMillis,
                hasPostedNotification = true
            ),
            events = listOf(ev)
        )
    }

    // --- Case 1: While window is open ---

    @Test
    fun `open window keeps ringing title icon and live view tap action`() = runBlocking {
        val base = 1_700_000_000_000L
        val item = makeRingingBundle(extendUntilMillis = base + 180_000L, baseTimeMillis = base)
        val livePi = makePendingIntent("com.eufy.LIVE_VIEW", 101)
        EventActionVault.bindToEventId("${item.bundle.id}_ring", "k_ring", livePi, eufyPkg)

        assertTrue(
            publisher.publishBundleNotification(
                item = item,
                ringerIconKey = RingerIconOption.BELL.key,
                nowMillis = base + 60_000L
            )
        )

        val notif = notificationManager.activeNotifications.first { it.id == 9601 }.notification
        val collapsed = inflate(notif.contentView)
        assertEquals("Ringing Doorbell", collapsed.findViewById<TextView>(R.id.notif_title).text.toString())
        assertEquals(View.VISIBLE, collapsed.findViewById<ImageView>(R.id.notif_ringing_icon).visibility)
        assertEquals(
            RingerIconOption.BELL.drawableRes,
            Shadows.shadowOf(collapsed.findViewById<ImageView>(R.id.notif_ringing_icon).drawable).createdFromResId
        )
        assertEquals(
            "com.eufy.LIVE_VIEW",
            Shadows.shadowOf(notif.contentIntent).savedIntent.action
        )
    }

    @Test
    fun `collecting window keeps ringing title icon and live view tap action`() = runBlocking {
        val base = 1_700_000_000_000L
        val item = makeRingingBundle(
            status = BundleStatus.COLLECTING,
            extendUntilMillis = 0L,
            baseTimeMillis = base
        )
        val livePi = makePendingIntent("com.eufy.LIVE_COLLECTING", 102)
        EventActionVault.bindToEventId("${item.bundle.id}_ring", "k_ring_c", livePi, eufyPkg)

        assertTrue(
            publisher.publishBundleNotification(
                item = item,
                ringerIconKey = RingerIconOption.BELL.key,
                nowMillis = base + 10_000L
            )
        )

        val notif = notificationManager.activeNotifications.first { it.id == 9601 }.notification
        val collapsed = inflate(notif.contentView)
        assertEquals("Ringing Doorbell", collapsed.findViewById<TextView>(R.id.notif_title).text.toString())
        assertEquals(
            "com.eufy.LIVE_COLLECTING",
            Shadows.shadowOf(notif.contentIntent).savedIntent.action
        )
    }

    // --- Case 2: When follow-up window ends ---

    @Test
    fun `ended ringing window silently updates title to Doorbell was Rung with same selected ringer icon`() = runBlocking {
        val base = 1_700_000_000_000L
        val end = base + 180_000L
        val item = makeRingingBundle(extendUntilMillis = end, baseTimeMillis = base)

        assertTrue(
            publisher.publishBundleNotification(
                item = item,
                silentUpdate = false,
                ringerIconKey = RingerIconOption.CHIME.key,
                nowMillis = base + 30_000L
            )
        )

        val updated = publisher.updateEndedRingingNotificationIfActive(
            item = item,
            ringerIconKey = RingerIconOption.CHIME.key,
            nowMillis = end
        )
        assertTrue(updated)

        val notif = notificationManager.activeNotifications.first { it.id == 9601 }.notification
        assertTrue((notif.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0)
        assertEquals("Doorbell was Rung", notif.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())

        val collapsed = inflate(notif.contentView)
        assertEquals("Doorbell was Rung", collapsed.findViewById<TextView>(R.id.notif_title).text.toString())
        assertEquals(View.VISIBLE, collapsed.findViewById<ImageView>(R.id.notif_ringing_icon).visibility)
        assertEquals(
            RingerIconOption.CHIME.drawableRes,
            Shadows.shadowOf(collapsed.findViewById<ImageView>(R.id.notif_ringing_icon).drawable).createdFromResId
        )

        // Tap intent routes through RingingLaunchActivity, never MainActivity.
        val savedIntent = Shadows.shadowOf(notif.contentIntent).savedIntent
        assertEquals(RingingLaunchActivity::class.java.name, savedIntent.component?.className)
    }

    // --- Case 3: Tap fallback order after window ends (never another camera, never EufyAlert) ---

    @Test
    fun `closest non-ringing alert from same doorbell wins over farther one and never picks another camera`() {
        val base = 1_700_000_000_000L
        val ringing = CameraEventEntity(
            id = "ev_ring",
            bundleId = "b1",
            cameraZone = "Doorbell",
            caption = "Someone is ringing",
            imageRef = "",
            capturedAtMillis = base + 10_000L,
            priorityRank = 1,
            matchLabel = "Ringing Doorbell"
        )
        val otherCameraCloser = CameraEventEntity(
            id = "ev_walkway_1s",
            bundleId = "b1",
            cameraZone = "Walkway",
            caption = "Person detected",
            imageRef = "",
            capturedAtMillis = base + 11_000L, // only 1s away — MUST NOT be chosen!
            priorityRank = 2,
            matchLabel = "Walkway"
        )
        val sameDoorbellFar = CameraEventEntity(
            id = "ev_doorbell_far",
            bundleId = "b1",
            cameraZone = "Doorbell",
            caption = "Motion detected",
            imageRef = "",
            capturedAtMillis = base + 40_000L, // 30s away
            priorityRank = 1,
            matchLabel = "Doorbell"
        )
        val sameDoorbellClose = CameraEventEntity(
            id = "ev_doorbell_close",
            bundleId = "b1",
            cameraZone = "Doorbell",
            caption = "Person detected",
            imageRef = "",
            capturedAtMillis = base + 5_000L, // 5s away — MUST win!
            priorityRank = 1,
            matchLabel = "Doorbell"
        )

        val chosen = CameraPriorityMatcher.findClosestSameDoorbellNonRingingEvent(
            events = listOf(ringing, otherCameraCloser, sameDoorbellFar, sameDoorbellClose),
            ringingEvent = ringing
        )
        assertEquals("ev_doorbell_close", chosen?.id)

        // When only another camera exists, returns null (never another camera's event).
        val none = CameraPriorityMatcher.findClosestSameDoorbellNonRingingEvent(
            events = listOf(ringing, otherCameraCloser),
            ringingEvent = ringing
        )
        assertNull(none)
    }

    @Test
    fun `ended ringing launch follows strict order closest same-doorbell then live view then eufy app`() {
        registerFakeEufyLauncher()

        val closestPi = makePendingIntent("com.eufy.DOORBELL_MOTION", 201)
        val livePi = makePendingIntent("com.eufy.DOORBELL_LIVE", 202)
        EventActionVault.bindToEventId("ev_db_close", "k1", closestPi, eufyPkg)
        EventActionVault.bindToEventId("ev_db_ring", "k2", livePi, eufyPkg)

        // 1. Closest same-doorbell link works -> opens it.
        val res1 = EventActionVault.launchEndedRingingDoorbellAction(
            context = context,
            closestSameDoorbellEventId = "ev_db_close",
            ringingEventId = "ev_db_ring",
            fallbackPackageName = eufyPkg
        )
        assertEquals(EndedRingingLaunchResult.OPENED_CLOSEST_SAME_DOORBELL, res1)
        assertEquals("com.eufy.DOORBELL_MOTION", Shadows.shadowOf(context).nextStartedActivity?.action)

        // 2. Closest same-doorbell link is canceled/broken -> falls back to ringing live view link.
        closestPi.cancel()
        val res2 = EventActionVault.launchEndedRingingDoorbellAction(
            context = context,
            closestSameDoorbellEventId = "ev_db_close",
            ringingEventId = "ev_db_ring",
            fallbackPackageName = eufyPkg
        )
        assertEquals(EndedRingingLaunchResult.OPENED_RINGING_LIVE_VIEW, res2)
        assertEquals("com.eufy.DOORBELL_LIVE", Shadows.shadowOf(context).nextStartedActivity?.action)

        // 3. Neither link works -> launches the eufy app directly (never EufyAlert).
        livePi.cancel()
        val res3 = EventActionVault.launchEndedRingingDoorbellAction(
            context = context,
            closestSameDoorbellEventId = "ev_db_close",
            ringingEventId = "ev_db_ring",
            fallbackPackageName = eufyPkg
        )
        assertEquals(EndedRingingLaunchResult.OPENED_SOURCE_APP, res3)
        val launchedApp = Shadows.shadowOf(context).nextStartedActivity
        assertEquals(eufyPkg, launchedApp?.`package`)
    }

    @Test
    fun `RingingLaunchActivity launches target and finishes immediately`() {
        registerFakeEufyLauncher()
        val intent = RingingLaunchActivity.createIntent(
            context = context,
            closestSameDoorbellEventId = null,
            ringingEventId = null,
            fallbackPackageName = eufyPkg
        )
        val controller = Robolectric.buildActivity(RingingLaunchActivity::class.java, intent).create()
        val activity = controller.get()
        assertTrue(activity.isFinishing)
        assertEquals(eufyPkg, Shadows.shadowOf(context).nextStartedActivity?.`package`)
    }

    @Test
    fun `expanded notification routes ringing row to RingingLaunchActivity and other camera row to its own link`() = runBlocking {
        val base = 1_700_000_000_000L
        val ringing = CameraEventEntity(
            id = "ev_ring",
            bundleId = "b_mix",
            cameraZone = "Doorbell",
            caption = "Someone is ringing",
            imageRef = "",
            capturedAtMillis = base,
            priorityRank = 1,
            matchLabel = "Ringing Doorbell"
        )
        val walkway = CameraEventEntity(
            id = "ev_walk",
            bundleId = "b_mix",
            cameraZone = "Walkway",
            caption = "Person detected",
            imageRef = "",
            capturedAtMillis = base + 5_000L,
            priorityRank = 2,
            matchLabel = "Walkway"
        )
        val walkPi = makePendingIntent("com.eufy.WALKWAY_CLIP", 301)
        EventActionVault.bindToEventId("ev_walk", "kw", walkPi, eufyPkg)

        // Pin walkway as manual cover so ringing appears as an expanded row underneath.
        val item = makeRingingBundle(
            id = "b_mix",
            notifId = 9602,
            extendUntilMillis = base + 120_000L,
            baseTimeMillis = base,
            events = listOf(ringing, walkway)
        ).let { it.copy(bundle = it.bundle.copy(bestEventId = "ev_walk", isManualCover = true)) }

        assertTrue(
            publisher.publishBundleNotification(
                item = item,
                ringerIconKey = RingerIconOption.BELL.key,
                nowMillis = base + 120_000L
            )
        )

        val notif = notificationManager.activeNotifications.first { it.id == 9602 }.notification
        val expanded = inflate(notif.bigContentView)
        assertEquals("Doorbell was Rung", expanded.findViewById<TextView>(R.id.notif_title).text.toString())
        val savedHeaderIntent = Shadows.shadowOf(notif.contentIntent).savedIntent
        assertEquals(RingingLaunchActivity::class.java.name, savedHeaderIntent.component?.className)
        assertEquals("", savedHeaderIntent.getStringExtra(RingingLaunchActivity.EXTRA_CLOSEST_SAME_DOORBELL_EVENT_ID))
        assertEquals("ev_ring", savedHeaderIntent.getStringExtra(RingingLaunchActivity.EXTRA_RINGING_EVENT_ID))
    }

    // --- Case 4: Bundles tab title, icon, event-based detection, and thumbnail tap behavior ---

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1200dp-xxhdpi")
    fun `BundlesScreen shows Doorbell was Rung detects ringing from events and routes only ringing taps to eufy`() {
        val base = 1_700_000_000_000L
        val ringingEv = CameraEventEntity(
            id = "ev_ui_ring",
            bundleId = "b_ui_ended",
            cameraZone = "Doorbell",
            caption = "Someone is ringing",
            imageRef = "",
            capturedAtMillis = base,
            priorityRank = 1,
            matchLabel = "Ringing Doorbell"
        )
        val walkwayEv = CameraEventEntity(
            id = "ev_ui_walk",
            bundleId = "b_ui_ended",
            cameraZone = "Walkway",
            caption = "Person detected",
            imageRef = "",
            capturedAtMillis = base + 2_000L,
            priorityRank = 2,
            matchLabel = "Walkway"
        )
        // Stored title is arbitrary — ringing must still be detected from events!
        val endedRinging = makeRingingBundle(
            id = "b_ui_ended",
            title = "Arbitrary Saved Title",
            extendUntilMillis = base + 120_000L,
            isExpanded = true,
            baseTimeMillis = base,
            events = listOf(ringingEv, walkwayEv)
        )
        // Stored title says "Doorbell was Rung" but NO event is ringing -> must NOT be ringing!
        val fakeTitleNonRinging = makeNonRingingBundle(
            id = "b_ui_fake",
            extendUntilMillis = base + 120_000L,
            baseTimeMillis = base
        ).let { it.copy(bundle = it.bundle.copy(title = CameraPriorityMatcher.DOORBELL_WAS_RUNG_TITLE)) }

        var endedRingingTaps = 0
        val inspectedIds = mutableListOf<String>()

        composeTestRule.setContent {
            EufyAlertTheme {
                BundlesScreen(
                    bundles = listOf(endedRinging, fakeTitleNonRinging),
                    activeRulesCount = 1,
                    totalAlertsFolded = 3,
                    notificationsSaved = 1,
                    hasNotificationPermission = true,
                    hasNotificationAccess = true,
                    cameraOrderPreview = "Doorbell → Walkway",
                    nowMillis = base + 120_000L,
                    activeSimulation = null,
                    onPermissionResult = {},
                    onOpenNotificationAccess = {},
                    onOpenAppNotificationSettings = {},
                    onToggleExpand = { _, _ -> },
                    onDismissBundle = { _, _ -> },
                    onOpenApp = { _, _ -> },
                    onReapplyPriority = {},
                    onInspectEvent = { _, ev -> inspectedIds.add(ev.id) },
                    onOpenEvent = { _, _, _ -> },
                    onOpenEndedRingingDoorbell = { endedRingingTaps++ },
                    onGoToRules = {},
                    onClearAllBundles = {},
                    ringerIconKey = RingerIconOption.BELL.key
                )
            }
        }
        composeTestRule.waitForIdle()

        // Ended ringing bundle shows "Doorbell was Rung" with ringing icon.
        composeTestRule.onNodeWithText("Doorbell was Rung").assertIsDisplayed()
        composeTestRule.onNodeWithTag("bundle_expanded_ringing_icon_b_ui_ended", useUnmergedTree = true)
            .assertIsDisplayed()

        // Non-ringing bundle whose saved title says "Doorbell was Rung" is NOT treated as ringing.
        assertFalse(fakeTitleNonRinging.resolveCoverDisplay(base + 120_000L).isRinging)
        assertEquals("Walkway", fakeTitleNonRinging.resolveCoverDisplay(base + 120_000L).title)
        composeTestRule.onNodeWithTag("bundle_collapsed_ringing_icon_b_ui_fake", useUnmergedTree = true)
            .assertDoesNotExist()

        // Tapping hero thumbnail opens eufy (never inspector).
        composeTestRule.onNodeWithTag("bundle_expanded_hero_b_ui_ended").performClick()
        assertEquals(1, endedRingingTaps)
        assertTrue(inspectedIds.isEmpty())

        // Tapping ringing row thumbnail opens eufy (never inspector).
        composeTestRule.onNodeWithTag("inspect_thumb_ev_ui_ring").performClick()
        assertEquals(2, endedRingingTaps)
        assertTrue(inspectedIds.isEmpty())

        // Tapping other camera's thumbnail still opens FrameInspectorSheet.
        composeTestRule.onNodeWithTag("inspect_thumb_ev_ui_walk").performClick()
        assertEquals(2, endedRingingTaps)
        assertEquals(listOf("ev_ui_walk"), inspectedIds)
    }

    // --- Case 5: Active-only update (never recreate swiped/removed notification) ---

    @Test
    fun `ended ringing window never recreates swiped or removed notifications`() = runBlocking {
        val base = 1_700_000_000_000L
        val end = base + 120_000L
        val activeItem = makeRingingBundle(id = "b_active", notifId = 9610, extendUntilMillis = end, baseTimeMillis = base)
        val removedItem = makeRingingBundle(id = "b_removed", notifId = 9611, extendUntilMillis = end, baseTimeMillis = base)
        val swipedItem = makeRingingBundle(id = "b_swiped", notifId = 9612, extendUntilMillis = end, isSwiped = true, baseTimeMillis = base)

        assertTrue(publisher.publishBundleNotification(activeItem, ringerIconKey = RingerIconOption.BELL.key, nowMillis = base))
        assertTrue(publisher.publishBundleNotification(removedItem, ringerIconKey = RingerIconOption.BELL.key, nowMillis = base))
        // Simulate user or another app removing b_removed from shade.
        notificationManager.cancel(9611)

        assertTrue(publisher.updateEndedRingingNotificationIfActive(activeItem, RingerIconOption.BELL.key, nowMillis = end))
        assertFalse(publisher.updateEndedRingingNotificationIfActive(removedItem, RingerIconOption.BELL.key, nowMillis = end))
        assertFalse(publisher.updateEndedRingingNotificationIfActive(swipedItem, RingerIconOption.BELL.key, nowMillis = end))

        val activeIds = notificationManager.activeNotifications.map { it.id }.toSet()
        assertTrue(9610 in activeIds)
        assertFalse(9611 in activeIds)
        assertFalse(9612 in activeIds)
        assertEquals(
            "Doorbell was Rung",
            notificationManager.activeNotifications.first { it.id == 9610 }
                .notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        )
    }

    // --- Case 6: Doze-safe AlarmManager & process restart recovery ---

    @Test
    fun `scheduler uses setAndAllowWhileIdle and receiver handles expiry and extended windows`() = runBlocking {
        val base = 1_700_000_000_000L
        val firstEnd = base + 180_000L
        val item = makeRingingBundle(id = "b_alarm", notifId = 9620, extendUntilMillis = firstEnd, baseTimeMillis = base)
        db.alertBundleDao().upsertBundle(item.bundle)
        db.cameraEventDao().insertEvents(item.events)
        assertTrue(publisher.publishBundleNotification(item, ringerIconKey = RingerIconOption.BELL.key, nowMillis = base))

        RingingExpiryScheduler.scheduleOrUpdate(context, item, nowMillis = base + 10_000L)
        val scheduled = Shadows.shadowOf(alarmManager).scheduledAlarms
        assertEquals(1, scheduled.size)
        assertEquals(AlarmManager.RTC_WAKEUP, scheduled.first().type)
        assertEquals(firstEnd, scheduled.first().triggerAtTime)
        assertTrue(scheduled.first().allowWhileIdle)

        // If a follow-up alert extended extendUntilMillis, firing the old alarm reschedules instead of ending early.
        val extendedEnd = base + 300_000L
        db.alertBundleDao().upsertBundle(item.bundle.copy(extendUntilMillis = extendedEnd))
        assertFalse(RingingExpiryReceiver.handleExpiry(context, "b_alarm", nowMillis = firstEnd))
        val afterExtendTitle = notificationManager.activeNotifications.first { it.id == 9620 }
            .notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        assertEquals("Ringing Doorbell", afterExtendTitle)
        assertEquals(extendedEnd, Shadows.shadowOf(alarmManager).scheduledAlarms.last().triggerAtTime)

        // When the extended window actually ends, receiver silently updates the active notification.
        assertTrue(RingingExpiryReceiver.handleExpiry(context, "b_alarm", nowMillis = extendedEnd))
        val endedTitle = notificationManager.activeNotifications.first { it.id == 9620 }
            .notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        assertEquals("Doorbell was Rung", endedTitle)
    }

    @Test
    fun `rescheduleAll recovers future alarms and updates already-expired active bundles after restart`() = runBlocking {
        val base = 1_700_000_000_000L
        val futureEnd = base + 240_000L
        val pastEnd = base + 60_000L
        val nowAfterRestart = base + 120_000L

        val futureBundle = makeRingingBundle(id = "b_future", notifId = 9630, extendUntilMillis = futureEnd, baseTimeMillis = base)
        val expiredActive = makeRingingBundle(id = "b_exp_act", notifId = 9631, extendUntilMillis = pastEnd, baseTimeMillis = base)
        val expiredGone = makeRingingBundle(id = "b_exp_gone", notifId = 9632, extendUntilMillis = pastEnd, baseTimeMillis = base)

        listOf(futureBundle, expiredActive, expiredGone).forEach {
            db.alertBundleDao().upsertBundle(it.bundle)
            db.cameraEventDao().insertEvents(it.events)
        }
        assertTrue(publisher.publishBundleNotification(expiredActive, ringerIconKey = RingerIconOption.BELL.key, nowMillis = base))
        // Do NOT post expiredGone (simulates removed or lost in restart).

        RingingExpiryScheduler.rescheduleAll(context, nowMillis = nowAfterRestart)

        val scheduledAlarms = Shadows.shadowOf(alarmManager).scheduledAlarms
        assertEquals(1, scheduledAlarms.size)
        assertEquals(futureEnd, scheduledAlarms.first().triggerAtTime)

        val activeIds = notificationManager.activeNotifications.map { it.id }.toSet()
        assertTrue(9631 in activeIds)
        assertFalse(9632 in activeIds)
        assertEquals(
            "Doorbell was Rung",
            notificationManager.activeNotifications.first { it.id == 9631 }
                .notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        )
    }

    // --- Case 7: Non-ringing bundles don't change ---

    @Test
    fun `non-ringing bundle schedules no expiry alarm and never changes when follow-up window ends`() = runBlocking {
        val base = 1_700_000_000_000L
        val end = base + 120_000L
        val nonRinging = makeNonRingingBundle(extendUntilMillis = end, baseTimeMillis = base)
        db.alertBundleDao().upsertBundle(nonRinging.bundle)
        db.cameraEventDao().insertEvents(nonRinging.events)

        val walkPi = makePendingIntent("com.eufy.WALKWAY_ONLY", 401)
        EventActionVault.bindToEventId("b_walkway_ev", "k_w", walkPi, eufyPkg)

        assertTrue(publisher.publishBundleNotification(nonRinging, nowMillis = base))
        RingingExpiryScheduler.scheduleOrUpdate(context, nonRinging, nowMillis = base + 10_000L)
        assertTrue(Shadows.shadowOf(alarmManager).scheduledAlarms.isEmpty())

        assertFalse(RingingExpiryReceiver.handleExpiry(context, "b_walkway", nowMillis = end))
        assertFalse(publisher.updateEndedRingingNotificationIfActive(nonRinging, RingerIconOption.BELL.key, nowMillis = end))

        assertTrue(publisher.publishBundleNotification(nonRinging, nowMillis = end))
        val notif = notificationManager.activeNotifications.first { it.id == 9650 }.notification
        val collapsed = inflate(notif.contentView)
        assertEquals("Walkway", collapsed.findViewById<TextView>(R.id.notif_title).text.toString())
        assertEquals(View.GONE, collapsed.findViewById<ImageView>(R.id.notif_ringing_icon).visibility)
        assertEquals("com.eufy.WALKWAY_ONLY", Shadows.shadowOf(notif.contentIntent).savedIntent.action)
    }
}
