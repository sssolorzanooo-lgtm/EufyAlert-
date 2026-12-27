package com.example

import android.app.Application
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.UserPreferences
import com.example.data.UserPreferencesRepository
import com.example.notifications.BatteryOptimizationHelper
import com.example.ui.components.FirstTimeSetupDialog
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.EufyAlertTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class BatteryOptimizationTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Application

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val pm = context.getSystemService(PowerManager::class.java)
        Shadows.shadowOf(pm).setIgnoringBatteryOptimizations(context.packageName, false)
    }

    @Test
    fun `manifest declares REQUEST_IGNORE_BATTERY_OPTIMIZATIONS permission`() {
        @Suppress("DEPRECATION")
        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        )
        val perms = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertTrue(
            "AndroidManifest must declare REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
            "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" in perms
        )
    }

    @Test
    fun `isIgnoringBatteryOptimizations reflects PowerManager state`() {
        val pm = context.getSystemService(PowerManager::class.java)
        Shadows.shadowOf(pm).setIgnoringBatteryOptimizations(context.packageName, false)
        assertFalse(BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context))

        Shadows.shadowOf(pm).setIgnoringBatteryOptimizations(context.packageName, true)
        assertTrue(BatteryOptimizationHelper.isIgnoringBatteryOptimizations(context))
    }

    @Test
    fun `openBatteryOptimizationPrompt launches direct request when resolvable and falls back otherwise`() {
        val shadowApp = Shadows.shadowOf(context)
        val shadowPm = Shadows.shadowOf(context.packageManager)

        // Clear any previously started intents
        while (shadowApp.nextStartedActivity != null) { /* drain */ }

        // 1) No handler registered for direct request -> falls back to battery optimization settings
        val directLaunched = BatteryOptimizationHelper.openBatteryOptimizationPrompt(context)
        assertFalse(directLaunched)
        val fallbackIntent = shadowApp.nextStartedActivity
        assertNotNull(fallbackIntent)
        assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, fallbackIntent.action)

        // 2) Register handler for direct request -> launches ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS with package URI
        val component = android.content.ComponentName("com.android.settings", "BatteryOptDialog")
        @Suppress("DEPRECATION")
        shadowPm.addActivityIfNotPresent(component)
        shadowPm.addIntentFilterForActivity(
            component,
            IntentFilter(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addDataScheme("package")
            }
        )

        val launchedDirect = BatteryOptimizationHelper.openBatteryOptimizationPrompt(context)
        assertTrue(launchedDirect)
        val requestIntent = shadowApp.nextStartedActivity
        assertNotNull(requestIntent)
        assertEquals(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, requestIntent.action)
        assertEquals(
            Uri.fromParts("package", context.packageName, null),
            requestIntent.data
        )
    }

    @Test
    fun `hasPromptedBatteryOptimization persists in UserPreferencesRepository`() = runBlocking {
        val repo = UserPreferencesRepository(context)
        try {
            repo.setHasPromptedBatteryOptimization(true)
            assertTrue(repo.preferences.first().hasPromptedBatteryOptimization)
        } finally {
            repo.setHasPromptedBatteryOptimization(false)
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1400dp-xxhdpi")
    fun `FirstTimeSetupDialog explains and launches battery prompt only after notification access is granted`() {
        var requested = 0
        var dismissed = 0

        // Case 1: Notification access granted, not ignoring, not prompted -> dialog appears
        composeTestRule.setContent {
            EufyAlertTheme {
                FirstTimeSetupDialog(
                    hasNotificationPermission = true,
                    hasNotificationAccess = true,
                    rules = emptyList(),
                    cameraPriorities = emptyList(),
                    activeRulesCount = 1,
                    cameraOrderPreview = "Doorbell",
                    isIgnoringBatteryOptimizations = false,
                    hasPromptedBatteryOptimization = false,
                    onPermissionResult = {},
                    onOpenNotificationAccess = {},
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
                    onFinishSetup = {},
                    onRequestBatteryOptimization = { requested++ },
                    onDismissBatteryOptimizationPrompt = { dismissed++ }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("battery_optimization_explain_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("This lets the app bundle alerts reliably in the background.")
            .assertIsDisplayed()

        composeTestRule.onNodeWithTag("battery_optimization_continue_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, requested)
        assertEquals(0, dismissed)
        composeTestRule.onNodeWithTag("battery_optimization_explain_dialog").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1400dp-xxhdpi")
    fun `FirstTimeSetupDialog does not prompt before notification access or after denial`() {
        // Not prompted when notification access is still off
        composeTestRule.setContent {
            EufyAlertTheme {
                FirstTimeSetupDialog(
                    hasNotificationPermission = true,
                    hasNotificationAccess = false,
                    rules = emptyList(),
                    cameraPriorities = emptyList(),
                    activeRulesCount = 1,
                    cameraOrderPreview = "Doorbell",
                    isIgnoringBatteryOptimizations = false,
                    hasPromptedBatteryOptimization = false,
                    onPermissionResult = {},
                    onOpenNotificationAccess = {},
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
        composeTestRule.onNodeWithTag("battery_optimization_explain_dialog").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1400dp-xxhdpi")
    fun `FirstTimeSetupDialog does not re-prompt when already prompted or already allowed`() {
        composeTestRule.setContent {
            EufyAlertTheme {
                FirstTimeSetupDialog(
                    hasNotificationPermission = true,
                    hasNotificationAccess = true,
                    rules = emptyList(),
                    cameraPriorities = emptyList(),
                    activeRulesCount = 1,
                    cameraOrderPreview = "Doorbell",
                    isIgnoringBatteryOptimizations = false,
                    hasPromptedBatteryOptimization = true,
                    onPermissionResult = {},
                    onOpenNotificationAccess = {},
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
        composeTestRule.onNodeWithTag("battery_optimization_explain_dialog").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1400dp-xxhdpi")
    fun `FirstTimeSetupDialog Not now dismisses and marks prompted`() {
        var dismissed = 0
        composeTestRule.setContent {
            EufyAlertTheme {
                FirstTimeSetupDialog(
                    hasNotificationPermission = true,
                    hasNotificationAccess = true,
                    rules = emptyList(),
                    cameraPriorities = emptyList(),
                    activeRulesCount = 1,
                    cameraOrderPreview = "Doorbell",
                    isIgnoringBatteryOptimizations = false,
                    hasPromptedBatteryOptimization = false,
                    onPermissionResult = {},
                    onOpenNotificationAccess = {},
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
                    onFinishSetup = {},
                    onDismissBatteryOptimizationPrompt = { dismissed++ }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("battery_optimization_not_now_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals(1, dismissed)
        composeTestRule.onNodeWithTag("battery_optimization_explain_dialog").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1800dp-xxhdpi")
    fun `SettingsScreen shows Background use Not allowed and allows requesting after setup`() {
        var requestClicks = 0
        composeTestRule.setContent {
            EufyAlertTheme {
                SettingsScreen(
                    hasNotificationPermission = true,
                    hasNotificationAccess = true,
                    preferences = UserPreferences(
                        hasCompletedInitialSetup = true,
                        hasPromptedBatteryOptimization = true
                    ),
                    dismissedCount = 0,
                    isIgnoringBatteryOptimizations = false,
                    onRequestBatteryOptimization = { requestClicks++ },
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

        composeTestRule.onNodeWithTag("settings_battery_optimization_status")
            .assertIsDisplayed()
            .assertTextContains("Background use: Not allowed", substring = false)
        composeTestRule.onNodeWithTag("request_battery_optimization_button")
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, requestClicks)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1800dp-xxhdpi")
    fun `SettingsScreen shows Background use Allowed when exempted`() {
        composeTestRule.setContent {
            EufyAlertTheme {
                SettingsScreen(
                    hasNotificationPermission = true,
                    hasNotificationAccess = true,
                    preferences = UserPreferences(hasCompletedInitialSetup = true),
                    dismissedCount = 0,
                    isIgnoringBatteryOptimizations = true,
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

        composeTestRule.onNodeWithTag("settings_section_summary_status", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("All set", substring = false)
        composeTestRule.onNodeWithTag("settings_battery_optimization_status").assertDoesNotExist()

        composeTestRule.onNodeWithTag("settings_section_header_status").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("settings_battery_optimization_status")
            .assertIsDisplayed()
            .assertTextContains("Background use: Allowed", substring = false)
    }
}
