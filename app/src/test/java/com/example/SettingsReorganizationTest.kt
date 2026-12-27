package com.example

import android.app.Application
import android.os.Looper
import android.os.PowerManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.UserPreferences
import com.example.ui.AppTab
import com.example.ui.MainViewModel
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SettingsSection
import com.example.ui.screens.formatStatusSummary
import com.example.ui.screens.initialExpandedSettingsSections
import com.example.ui.theme.EufyAlertTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.example.updates.AppReleaseInfo
import com.example.updates.AppUpdateStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsReorganizationTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun renderSettings(
        hasNotificationPermission: Boolean = true,
        hasNotificationAccess: Boolean = true,
        isIgnoringBatteryOptimizations: Boolean = true,
        preferences: UserPreferences = UserPreferences(),
        dismissedCount: Int = 2,
        updateStatus: AppUpdateStatus = AppUpdateStatus.Idle,
        scrollToUpdatesToken: Int = 0,
        expandedSections: Set<SettingsSection>? = null,
        onToggleSection: ((SettingsSection) -> Unit)? = null
    ) {
        composeTestRule.setContent {
            EufyAlertTheme {
                SettingsScreen(
                    hasNotificationPermission = hasNotificationPermission,
                    hasNotificationAccess = hasNotificationAccess,
                    isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations,
                    preferences = preferences,
                    dismissedCount = dismissedCount,
                    updateStatus = updateStatus,
                    scrollToUpdatesToken = scrollToUpdatesToken,
                    expandedSections = expandedSections,
                    onToggleSection = onToggleSection,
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
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1000dp-xxhdpi")
    fun `sections appear in exact required order`() {
        assertEquals(
            listOf(
                SettingsSection.STATUS,
                SettingsSection.BUNDLING,
                SettingsSection.APPEARANCE,
                SettingsSection.STORAGE,
                SettingsSection.ABOUT
            ),
            SettingsSection.entries
        )

        renderSettings()

        val statusTop = composeTestRule.onNodeWithTag("settings_section_header_status")
            .fetchSemanticsNode().boundsInRoot.top
        val bundlingTop = composeTestRule.onNodeWithTag("settings_section_header_bundling")
            .fetchSemanticsNode().boundsInRoot.top
        val appearanceTop = composeTestRule.onNodeWithTag("settings_section_header_appearance")
            .fetchSemanticsNode().boundsInRoot.top
        val storageTop = composeTestRule.onNodeWithTag("settings_section_header_storage")
            .fetchSemanticsNode().boundsInRoot.top
        val aboutTop = composeTestRule.onNodeWithTag("settings_section_header_about")
            .fetchSemanticsNode().boundsInRoot.top
        val updatesTop = composeTestRule.onNodeWithTag("settings_app_updates_card")
            .fetchSemanticsNode().boundsInRoot.top

        assertTrue(statusTop < bundlingTop)
        assertTrue(bundlingTop < appearanceTop)
        assertTrue(appearanceTop < storageTop)
        assertTrue(storageTop < aboutTop)
        assertTrue(aboutTop < updatesTop)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1000dp-xxhdpi")
    fun `all sections start collapsed and Status shows All set when healthy`() {
        renderSettings(
            hasNotificationPermission = true,
            hasNotificationAccess = true,
            isIgnoringBatteryOptimizations = true
        )

        composeTestRule.onNodeWithTag("settings_section_summary_status", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains("All set", substring = false)

        // Child rows from every collapsible section must not be mounted initially
        composeTestRule.onNodeWithTag("settings_autonotify_switch").assertDoesNotExist()
        composeTestRule.onNodeWithTag("continue_window_slider").assertDoesNotExist()
        composeTestRule.onNodeWithTag("settings_compact_grid_switch").assertDoesNotExist()
        composeTestRule.onNodeWithTag("settings_save_thumbnail_card").assertDoesNotExist()
        composeTestRule.onNodeWithTag("settings_diagnostics_card").assertDoesNotExist()

        // App updates is always visible below About (not hidden in a collapsible menu)
        composeTestRule.onNodeWithTag("settings_app_updates_card").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1200dp-xxhdpi")
    fun `Status starts expanded only when something needs attention`() {
        assertEquals(
            emptySet<SettingsSection>(),
            initialExpandedSettingsSections(true, true, true)
        )
        assertEquals(
            setOf(SettingsSection.STATUS),
            initialExpandedSettingsSections(false, true, true)
        )
        assertEquals(
            setOf(SettingsSection.STATUS),
            initialExpandedSettingsSections(true, false, true)
        )
        assertEquals(
            setOf(SettingsSection.STATUS),
            initialExpandedSettingsSections(true, true, false)
        )
        assertEquals("All set", formatStatusSummary(true, true, true))
        assertEquals(
            "Notifications off · Access off",
            formatStatusSummary(false, false, true)
        )

        renderSettings(
            hasNotificationPermission = true,
            hasNotificationAccess = false,
            isIgnoringBatteryOptimizations = true
        )

        composeTestRule.onNodeWithTag("open_notification_access_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("continue_window_slider").assertDoesNotExist()
        composeTestRule.onNodeWithTag("settings_diagnostics_card").assertDoesNotExist()
        composeTestRule.onNodeWithTag("settings_app_updates_card").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1000dp-xxhdpi")
    fun `section headings display short live summaries of current values`() {
        val prefs = UserPreferences(
            defaultWindowSeconds = 60,
            continueBundleWindowSeconds = 180,
            thumbnailSettleSeconds = 14,
            bundleTriggerWords = listOf("person", "motion"),
            maxShadeExtraRows = 8,
            compactGridLargeBundles = true,
            ringerIconKey = "BELL",
            autoDeleteDays = 0,
            diagnosticLoggingEnabled = true
        )
        val release = AppReleaseInfo(
            buildNumber = 42,
            tagName = "build-42",
            apkName = "EufyAlert-build-42.apk",
            downloadUrl = "https://example.com/app.apk",
            sizeBytes = 1024L,
            releaseNotes = ""
        )

        renderSettings(
            preferences = prefs,
            dismissedCount = 3,
            updateStatus = AppUpdateStatus.UpdateAvailable(release)
        )

        composeTestRule.onNodeWithTag("settings_section_summary_status", useUnmergedTree = true)
            .assertTextContains("All set", substring = false)
        composeTestRule.onNodeWithTag("settings_section_summary_bundling", useUnmergedTree = true)
            .assertTextContains("1m · 3.0m follow-up · 14s settle · 2 words", substring = false)
        composeTestRule.onNodeWithTag("settings_section_summary_appearance", useUnmergedTree = true)
            .assertTextContains("8 rows · Grid on · Bell", substring = false)
        composeTestRule.onNodeWithTag("settings_section_summary_storage", useUnmergedTree = true)
            .assertTextContains("Never delete · 3 dismissed", substring = false)
        composeTestRule.onNodeWithTag("settings_section_summary_about", useUnmergedTree = true)
            .assertTextContains(
                "v${BuildConfig.VERSION_NAME} (b${BuildConfig.VERSION_CODE}) · Logs on",
                substring = false
            )
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1800dp-xxhdpi")
    fun `each section contains its expected settings and full theft recovery description`() {
        renderSettings()

        // Bundling: collection, follow-up, settle wait, trigger words
        composeTestRule.onNodeWithTag("settings_section_header_bundling").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("continue_window_slider").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settle_delay_14s").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_trigger_words_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_section_header_bundling").performClick()

        // Appearance: extra rows, overflow link, compact grid, ringer icon
        composeTestRule.onNodeWithTag("settings_section_header_appearance").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("shade_rows_slider").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_overflow_link_switch").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_compact_grid_switch").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_ringer_icon_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_section_header_appearance").performClick()

        // Storage: auto-delete, history, Save Thumbnail (full theft recovery text), backup
        composeTestRule.onNodeWithTag("settings_section_header_storage").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("auto_delete_7d").assertIsDisplayed()
        composeTestRule.onNodeWithTag("clear_dismissed_button").assertIsDisplayed()
        val expectedTheftDesc = "Helps you recover alert snapshots if a camera or its storage is stolen or damaged. " +
            "These may be useful for police or insurance. Only images received in notifications are saved, not video. " +
            "Export important images to keep a separate copy, since auto-delete may remove them from the app."
        composeTestRule.onNodeWithTag("settings_save_thumbnail_description", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains(expectedTheftDesc, substring = false)
        composeTestRule.onNodeWithTag("settings_backup_devices_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_restore_devices_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_section_header_storage").performClick()

        // About: diagnostics and disclaimer (Updates stays visible outside About)
        composeTestRule.onNodeWithTag("settings_section_header_about").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("settings_diagnostics_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_disclaimer_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_app_updates_card").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h640dp-xxhdpi")
    fun `scrollToUpdatesToken scrolls App updates into view without expanding About`() {
        renderSettings(
            hasNotificationPermission = true,
            hasNotificationAccess = true,
            isIgnoringBatteryOptimizations = true,
            scrollToUpdatesToken = 1
        )

        composeTestRule.onNodeWithTag("settings_app_updates_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("check_for_updates_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_diagnostics_card").assertDoesNotExist()
    }

    @Test
    fun `MainViewModel remembers open sections across tab switches and opens About on update banner`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val pm = app.getSystemService(PowerManager::class.java)
        Shadows.shadowOf(pm).setIgnoringBatteryOptimizations(app.packageName, true)
        val viewModel = MainViewModel(app)
        var latestState = viewModel.uiState.value
        val collectorJob = CoroutineScope(Dispatchers.Unconfined + Job()).launch {
            viewModel.uiState.collect { latestState = it }
        }
        try {
            fun awaitState(predicate: (com.example.ui.MainUiState) -> Boolean) {
                val deadline = System.currentTimeMillis() + 5_000L
                while (!predicate(latestState) && System.currentTimeMillis() < deadline) {
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                    Thread.sleep(20L)
                }
                assertTrue("Timed out waiting for expected MainUiState: $latestState", predicate(latestState))
            }

            viewModel.toggleSettingsSection(SettingsSection.BUNDLING)
            viewModel.toggleSettingsSection(SettingsSection.STORAGE)
            viewModel.selectTab(AppTab.BUNDLES)
            viewModel.selectTab(AppTab.SETTINGS)

            awaitState {
                it.currentTab == AppTab.SETTINGS &&
                    SettingsSection.BUNDLING in it.expandedSettingsSections &&
                    SettingsSection.STORAGE in it.expandedSettingsSections
            }
            assertFalse(SettingsSection.APPEARANCE in latestState.expandedSettingsSections)

            val previousToken = latestState.scrollToUpdatesToken
            viewModel.downloadAndInstallUpdate(
                release = AppReleaseInfo(
                    buildNumber = 99,
                    tagName = "build-99",
                    apkName = "EufyAlert-build-99.apk",
                    downloadUrl = "https://127.0.0.1:1/missing.apk",
                    sizeBytes = 100L,
                    releaseNotes = ""
                ),
                openSettingsTab = true
            )

            awaitState {
                it.currentTab == AppTab.SETTINGS &&
                    it.scrollToUpdatesToken > previousToken
            }
            assertFalse(SettingsSection.ABOUT in latestState.expandedSettingsSections)
            assertTrue(SettingsSection.BUNDLING in latestState.expandedSettingsSections)
            assertTrue(SettingsSection.STORAGE in latestState.expandedSettingsSections)
        } finally {
            collectorJob.cancel()
        }
    }
}
