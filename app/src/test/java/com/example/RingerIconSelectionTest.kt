package com.example

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.example.data.AlertBundleEntity
import com.example.data.AppBackupPayload
import com.example.data.BundleStatus
import com.example.data.BundleWithEvents
import com.example.data.CameraEventEntity
import com.example.data.DeviceBackupManager
import com.example.data.RingerIconOption
import com.example.data.UserPreferences
import com.example.data.UserPreferencesRepository
import com.example.notifications.LocalNotificationPublisher
import com.example.ui.components.RingerIconPickerCard
import com.example.ui.screens.BundlesScreen
import com.example.ui.theme.EufyAlertTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RingerIconSelectionTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Application

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Shadows.shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        context.getSystemService(NotificationManager::class.java).cancelAll()
    }

    @Test
    fun `six unique gold ringer icon options exist with valid drawables and safe fallback`() {
        val options = RingerIconOption.entries
        assertEquals(6, options.size)
        assertEquals(6, options.map { it.key }.toSet().size)
        assertEquals(6, options.map { it.drawableRes }.toSet().size)
        assertEquals(RingerIconOption.FINGER, RingerIconOption.DEFAULT)
        assertEquals(RingerIconOption.BELL, RingerIconOption.fromKey("bell"))
        assertEquals(RingerIconOption.DEFAULT, RingerIconOption.fromKey("UNKNOWN_KEY"))
        assertEquals(RingerIconOption.DEFAULT, RingerIconOption.fromKey(null))

        options.forEach { option ->
            assertNotNull(
                "Expected drawable resource for ${option.key}",
                ContextCompat.getDrawable(context, option.drawableRes)
            )
            assertTrue(context.getString(option.labelRes).isNotBlank())
        }
    }

    @Test
    fun `ringerIconKey persists in UserPreferencesRepository and restores safely`() = runBlocking {
        val repo = UserPreferencesRepository(context)
        try {
            repo.setRingerIconKey(RingerIconOption.DOORBELL.key)
            assertEquals(RingerIconOption.DOORBELL.key, repo.preferences.first().ringerIconKey)

            repo.setRingerIconKey("invalid")
            assertEquals(RingerIconOption.DEFAULT.key, repo.preferences.first().ringerIconKey)
        } finally {
            repo.setRingerIconKey(RingerIconOption.DEFAULT.key)
        }
    }

    @Test
    fun `DeviceBackupManager round trips ringerIconKey and defaults legacy backups`() {
        val encoded = DeviceBackupManager.encodeBackupJson(
            AppBackupPayload(
                preferences = UserPreferences(ringerIconKey = RingerIconOption.CHIME.key)
            )
        )
        val decoded = DeviceBackupManager.decodeBackupJson(encoded)
        assertEquals(RingerIconOption.CHIME.key, decoded.preferences?.ringerIconKey)

        val legacyJson = """{"app":"EufyAlert","version":2,"devices":[],"preferences":{"defaultWindowSeconds":60}}"""
        val legacyDecoded = DeviceBackupManager.decodeBackupJson(legacyJson)
        assertEquals(RingerIconOption.DEFAULT.key, legacyDecoded.preferences?.ringerIconKey)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1200dp-xxhdpi")
    fun `RingerIconPickerCard displays all 6 options and notifies selection`() {
        var selected = RingerIconOption.DEFAULT.key
        composeTestRule.setContent {
            EufyAlertTheme {
                RingerIconPickerCard(
                    selectedKey = selected,
                    onSelectIcon = { selected = it }
                )
            }
        }
        composeTestRule.waitForIdle()

        RingerIconOption.entries.forEach { option ->
            composeTestRule.onNodeWithTag("ringer_icon_option_${option.key.lowercase()}")
                .assertIsDisplayed()
        }
        composeTestRule.onNodeWithTag("ringer_icon_option_finger").assertIsSelected()

        composeTestRule.onNodeWithTag("ringer_icon_option_bell").performClick()
        assertEquals(RingerIconOption.BELL.key, selected)

        composeTestRule.onNodeWithTag("ringer_icon_option_doorbell").performClick()
        assertEquals(RingerIconOption.DOORBELL.key, selected)
    }

    @Suppress("DEPRECATION")
    @Test
    fun `LocalNotificationPublisher applies selected ringer icon drawable to notification headers`() = runBlocking {
        val now = 1_760_000_000_000L
        val event = CameraEventEntity(
            id = "ev_ring_1",
            bundleId = "bundle_ring_1",
            cameraZone = "Doorbell",
            caption = "Someone is ringing",
            imageRef = "",
            capturedAtMillis = now,
            priorityRank = 1
        )
        val bundle = AlertBundleEntity(
            id = "bundle_ring_1",
            ruleId = "rule_eufy",
            appName = "Eufy Security",
            packageName = "com.oceanwing.battery.cam",
            title = "Ringing Doorbell",
            movementSummary = "",
            selectionRationale = "",
            status = BundleStatus.READY,
            startedAtMillis = now,
            updatedAtMillis = now,
            bestEventId = event.id,
            notificationId = 9401
        )
        val item = BundleWithEvents(bundle = bundle, events = listOf(event))
        val publisher = LocalNotificationPublisher(context)
        val parent = FrameLayout(context)

        for (option in listOf(RingerIconOption.BELL, RingerIconOption.DOORBELL, RingerIconOption.ALERT)) {
            assertTrue(
                publisher.publishBundleNotification(
                    item = item,
                    ringerIconKey = option.key
                )
            )
            val notif = Shadows.shadowOf(context.getSystemService(NotificationManager::class.java))
                .allNotifications.last()
            val collapsedIcon = notif.contentView.apply(context, parent)
                .findViewById<ImageView>(R.id.notif_ringing_icon)
            val expandedIcon = notif.bigContentView.apply(context, parent)
                .findViewById<ImageView>(R.id.notif_ringing_icon)

            assertEquals(View.VISIBLE, collapsedIcon.visibility)
            assertEquals(View.VISIBLE, expandedIcon.visibility)
            assertEquals(option.drawableRes, Shadows.shadowOf(collapsedIcon.drawable).createdFromResId)
            assertEquals(option.drawableRes, Shadows.shadowOf(expandedIcon.drawable).createdFromResId)
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1200dp-xxhdpi")
    fun `BundlesScreen renders ringing icon with custom ringerIconKey`() {
        val now = 1_760_000_000_000L
        val event = CameraEventEntity(
            id = "ev_ui_ring",
            bundleId = "bundle_ui_ring",
            cameraZone = "Doorbell",
            caption = "Someone is ringing",
            imageRef = "",
            capturedAtMillis = now,
            priorityRank = 1
        )
        val bundle = AlertBundleEntity(
            id = "bundle_ui_ring",
            ruleId = "rule_eufy",
            appName = "Eufy Security",
            packageName = "com.oceanwing.battery.cam",
            title = "Ringing Doorbell",
            movementSummary = "",
            selectionRationale = "",
            status = BundleStatus.READY,
            startedAtMillis = now,
            updatedAtMillis = now,
            bestEventId = event.id,
            notificationId = 9402
        )

        composeTestRule.setContent {
            EufyAlertTheme {
                BundlesScreen(
                    bundles = listOf(BundleWithEvents(bundle, listOf(event))),
                    activeRulesCount = 1,
                    totalAlertsFolded = 1,
                    notificationsSaved = 0,
                    hasNotificationPermission = true,
                    hasNotificationAccess = true,
                    cameraOrderPreview = "Doorbell",
                    nowMillis = now,
                    activeSimulation = null,
                    ringerIconKey = RingerIconOption.CHIME.key,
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

        composeTestRule.onNodeWithTag("bundle_collapsed_ringing_icon_bundle_ui_ring", useUnmergedTree = true)
            .assertIsDisplayed()
    }

    @Suppress("DEPRECATION")
    @Test
    fun `ringer icon change silently updates only showing notification and never recreates removed one`() = runBlocking {
        val now = 1_760_000_000_000L
        fun makeRingingBundle(id: String, notifId: Int): BundleWithEvents {
            val event = CameraEventEntity(
                id = "ev_$id",
                bundleId = id,
                cameraZone = "Doorbell",
                caption = "Someone is ringing",
                imageRef = "",
                capturedAtMillis = now,
                priorityRank = 1
            )
            val bundle = AlertBundleEntity(
                id = id,
                ruleId = "rule_eufy",
                appName = "Eufy Security",
                packageName = "com.oceanwing.battery.cam",
                title = "Ringing Doorbell",
                movementSummary = "",
                selectionRationale = "",
                status = BundleStatus.READY,
                startedAtMillis = now,
                updatedAtMillis = now,
                bestEventId = event.id,
                notificationId = notifId,
                hasPostedNotification = true,
                isSwiped = false
            )
            return BundleWithEvents(bundle = bundle, events = listOf(event))
        }

        val showing = makeRingingBundle("bundle_showing", 9501)
        val removed = makeRingingBundle("bundle_removed", 9502)
        val publisher = LocalNotificationPublisher(context)
        val nm = context.getSystemService(NotificationManager::class.java)
        val parent = FrameLayout(context)

        // Initially post both with the default icon
        assertTrue(publisher.publishBundleNotification(showing, ringerIconKey = RingerIconOption.FINGER.key))
        assertTrue(publisher.publishBundleNotification(removed, ringerIconKey = RingerIconOption.FINGER.key))
        assertEquals(setOf(9501, 9502), nm.activeNotifications.map { it.id }.toSet())

        // Simulate the second notification being removed externally / lost / cleared
        nm.cancel(9502)
        assertEquals(setOf(9501), nm.activeNotifications.map { it.id }.toSet())

        // Switch ringer icon — only the showing notification must update, and silently
        val updatedIds = publisher.updateActiveRingingNotificationsForIcon(
            bundles = listOf(showing, removed),
            ringerIconKey = RingerIconOption.BELL.key
        )

        assertEquals(listOf(showing.bundle.id), updatedIds)
        val activeAfter = nm.activeNotifications
        assertEquals(setOf(9501), activeAfter.map { it.id }.toSet())

        val updatedNotif = activeAfter.first { it.id == 9501 }.notification
        assertTrue(
            "Updated notification must be silent (onlyAlertOnce)",
            (updatedNotif.flags and android.app.Notification.FLAG_ONLY_ALERT_ONCE) != 0
        )
        assertEquals(android.app.Notification.PRIORITY_DEFAULT, updatedNotif.priority)

        val collapsedIcon = updatedNotif.contentView.apply(context, parent)
            .findViewById<ImageView>(R.id.notif_ringing_icon)
        val expandedIcon = updatedNotif.bigContentView.apply(context, parent)
            .findViewById<ImageView>(R.id.notif_ringing_icon)
        assertEquals(View.VISIBLE, collapsedIcon.visibility)
        assertEquals(View.VISIBLE, expandedIcon.visibility)
        assertEquals(RingerIconOption.BELL.drawableRes, Shadows.shadowOf(collapsedIcon.drawable).createdFromResId)
        assertEquals(RingerIconOption.BELL.drawableRes, Shadows.shadowOf(expandedIcon.drawable).createdFromResId)
    }
}
