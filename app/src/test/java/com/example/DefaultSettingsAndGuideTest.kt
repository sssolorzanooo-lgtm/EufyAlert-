package com.example

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AlertBundlerRepository
import com.example.data.AlertFoldDatabase
import com.example.data.AppIconKey
import com.example.data.ThumbnailPriority
import com.example.data.UserPreferences
import com.example.data.UserPreferencesRepository
import com.example.ui.components.FirstTimeSetupDialog
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.EufyAlertTheme
import kotlinx.coroutines.flow.first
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
class DefaultSettingsAndGuideTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Application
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
    fun `fresh install seeds exact device order, rules, and preferences while keeping first-time setup enabled`() = runBlocking {
        repository.ensureSeeded()

        val devices = repository.cameraPriorities.first().sortedBy { it.sortOrder }
        assertEquals(
            listOf(
                "cam_dining_room" to "Dining Room",
                "cam_walkway" to "Walkway",
                "cam_doorbell" to "Doorbell",
                "cam_front_yard" to "Front Yard",
                "cam_patio" to "Patio",
                "cam_backyard" to "Backyard",
                "cam_extra_camera" to "Extra Camera"
            ),
            devices.map { it.id to it.title }
        )
        assertTrue(devices.all { it.enabled })

        val rules = repository.rules.first()
        assertEquals(3, rules.size)
        val eufy = rules.first { it.id == "rule_eufy" }
        assertEquals("Eufy Security", eufy.appName)
        assertEquals("com.oceanwing.battery.cam", eufy.packageName)
        assertEquals(AppIconKey.EUFY, eufy.iconKey)
        assertEquals(4279552248L, eufy.accentHex)
        assertTrue(eufy.enabled)
        assertEquals(60, eufy.windowSeconds)
        assertEquals(1, eufy.minEventsToBundle)
        assertEquals(ThumbnailPriority.PRIORITY_ORDER, eufy.thumbnailPriority)
        assertTrue(eufy.autoNotify)
        assertTrue(eufy.showFullCollapsedImage)

        val arlo = rules.first { it.id == "rule_arlo" }
        assertEquals("Arlo", arlo.appName)
        assertEquals("com.arlo.app", arlo.packageName)
        assertEquals(AppIconKey.ARLO, arlo.iconKey)
        assertEquals(4281652121L, arlo.accentHex)
        assertFalse(arlo.enabled)
        assertEquals(90, arlo.windowSeconds)
        assertEquals(3, arlo.minEventsToBundle)
        assertEquals(ThumbnailPriority.LATEST, arlo.thumbnailPriority)
        assertFalse(arlo.autoNotify)
        assertTrue(arlo.showFullCollapsedImage)

        val ring = rules.first { it.id == "rule_ring" }
        assertEquals("Ring", ring.appName)
        assertEquals("com.ringapp", ring.packageName)
        assertEquals(AppIconKey.RING, ring.iconKey)
        assertEquals(4284524026L, ring.accentHex)
        assertFalse(ring.enabled)
        assertEquals(120, ring.windowSeconds)
        assertEquals(2, ring.minEventsToBundle)
        assertEquals(ThumbnailPriority.PRIORITY_ORDER, ring.thumbnailPriority)
        assertFalse(ring.autoNotify)
        assertTrue(ring.showFullCollapsedImage)

        val defaultPrefs = UserPreferences()
        assertEquals(60, defaultPrefs.defaultWindowSeconds)
        assertTrue(defaultPrefs.autoNotifyEnabled)
        assertFalse(defaultPrefs.hasRequestedNotificationPermission)
        assertEquals(45, defaultPrefs.thumbnailSettleSeconds)
        assertTrue(defaultPrefs.autoDismissOriginals)
        assertEquals(180, defaultPrefs.continueBundleWindowSeconds)
        assertEquals(7, defaultPrefs.autoDeleteDays)
        assertEquals(10, defaultPrefs.maxShadeExtraRows)
        assertTrue(defaultPrefs.showNotifOverflowLink)
        assertTrue(defaultPrefs.compactGridLargeBundles)
        assertFalse(defaultPrefs.hasCompletedInitialSetup)
        assertEquals(
            listOf("human", "person", "someone", "stranger", "ringing", "spotted", "pet", "vehicle"),
            defaultPrefs.bundleTriggerWords
        )

        val prefs = UserPreferencesRepository(context).preferences.first()
        assertEquals(60, prefs.defaultWindowSeconds)
        assertTrue(prefs.autoNotifyEnabled)
        assertFalse(prefs.hasRequestedNotificationPermission)
        assertEquals(45, prefs.thumbnailSettleSeconds)
        assertTrue(prefs.autoDismissOriginals)
        assertEquals(180, prefs.continueBundleWindowSeconds)
        assertEquals(7, prefs.autoDeleteDays)
        assertEquals(10, prefs.maxShadeExtraRows)
        assertTrue(prefs.showNotifOverflowLink)
        assertTrue(prefs.compactGridLargeBundles)
        assertFalse(prefs.hasCompletedInitialSetup)
        assertEquals(
            listOf("human", "person", "someone", "stranger", "ringing", "spotted", "pet", "vehicle"),
            prefs.bundleTriggerWords
        )
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1400dp-xxhdpi")
    fun `FirstTimeSetupDialog shows Android 13+ restricted settings instructions option and opens illustrated guide`() {
        var openedNotifAccess = 0
        composeTestRule.setContent {
            EufyAlertTheme {
                FirstTimeSetupDialog(
                    hasNotificationPermission = true,
                    hasNotificationAccess = false,
                    rules = emptyList(),
                    cameraPriorities = emptyList(),
                    activeRulesCount = 1,
                    cameraOrderPreview = "Dining Room → Walkway",
                    onPermissionResult = {},
                    onOpenNotificationAccess = { openedNotifAccess++ },
                    onOpenAppNotificationSettings = {},
                    onEditDeviceOrder = {},
                    onEditAppRules = {},
                    onToggleRule = {},
                    onSaveRule = {},
                    onDeleteRule = { _, _ -> },
                    onAddCameraTitle = {},
                    onMoveCameraTitle = { _, _ -> },
                    onDeleteCameraTitle = {},
                    onRestoreFromFile = {},
                    onFinishSetup = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("setup_popup_restricted_help_button")
            .assertIsDisplayed()
            .assertTextContains("How to Enable", substring = false)
            .performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("restricted_settings_guide_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("How to Enable Notification Access Guide").assertIsDisplayed()
        composeTestRule.onNodeWithText("App was denied access", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("restricted_guide_image").assertDoesNotExist()
        composeTestRule.onNodeWithTag("restricted_guide_open_app_info_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("restricted_guide_open_notif_access_button")
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, openedNotifAccess)

        composeTestRule.onNodeWithTag("restricted_guide_close_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("restricted_settings_guide_dialog").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1800dp-xxhdpi")
    fun `SettingsScreen Notification Access card exposes restricted settings instructions`() {
        composeTestRule.setContent {
            EufyAlertTheme {
                SettingsScreen(
                    hasNotificationPermission = true,
                    hasNotificationAccess = false,
                    preferences = UserPreferences(),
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
                    onResetTriggerWords = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("settings_restricted_help_button")
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("restricted_settings_guide_dialog").assertIsDisplayed()
    }
}
