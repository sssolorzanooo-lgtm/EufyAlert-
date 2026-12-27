package com.example

import android.app.Application
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.example.data.AlertBundleEntity
import com.example.data.BundleStatus
import com.example.data.BundleWithEvents
import com.example.data.CameraEventEntity
import com.example.data.RingerIconOption
import com.example.notifications.EufyNotificationFilter
import com.example.ui.components.FirstTimeSetupDialog
import com.example.ui.screens.BundleDayGrouping
import com.example.ui.screens.BundlesScreen
import com.example.ui.theme.EufyAlertTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BundleDayGroupingAndUiUpdatesTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun millis(
        year: Int,
        month1Based: Int,
        day: Int,
        hour: Int,
        minute: Int,
        tz: TimeZone = TimeZone.getDefault()
    ): Long {
        return Calendar.getInstance(tz).apply {
            clear()
            set(year, month1Based - 1, day, hour, minute, 0)
        }.timeInMillis
    }

    private fun makeBundle(
        id: String,
        title: String,
        alertTimes: List<Long>
    ): BundleWithEvents {
        val sorted = alertTimes.sorted()
        val events = sorted.mapIndexed { idx, ts ->
            CameraEventEntity(
                id = "${id}_ev_$idx",
                bundleId = id,
                cameraZone = title,
                caption = "Motion $idx",
                imageRef = "",
                capturedAtMillis = ts,
                priorityRank = idx + 1
            )
        }
        val bundle = AlertBundleEntity(
            id = id,
            ruleId = "rule_eufy",
            appName = "Eufy Security",
            packageName = "com.oceanwing.battery.cam",
            title = title,
            movementSummary = "",
            selectionRationale = "",
            status = BundleStatus.READY,
            startedAtMillis = sorted.first(),
            updatedAtMillis = sorted.last(),
            bestEventId = events.first().id,
            notificationId = id.hashCode()
        )
        return BundleWithEvents(bundle = bundle, events = events)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1400dp-xxhdpi")
    fun `FirstTimeSetupDialog step 0 omits Device Title Order and App Bundling Rules`() {
        composeTestRule.setContent {
            EufyAlertTheme {
                FirstTimeSetupDialog(
                    hasNotificationPermission = true,
                    hasNotificationAccess = false,
                    rules = emptyList(),
                    cameraPriorities = emptyList(),
                    activeRulesCount = 1,
                    cameraOrderPreview = "Doorbell → Driveway",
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

        composeTestRule.onNodeWithTag("setup_popup_system_notifications").assertIsDisplayed()
        composeTestRule.onNodeWithTag("setup_popup_notification_access").assertIsDisplayed()
        composeTestRule.onNodeWithTag("setup_popup_device_order").assertDoesNotExist()
        composeTestRule.onNodeWithTag("setup_popup_app_rules").assertDoesNotExist()
    }

    @Test
    fun `default trigger words include person`() {
        assertTrue("person" in EufyNotificationFilter.DEFAULT_TRIGGER_WORDS)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1200dp-xxhdpi")
    fun `BundlesScreen empty state is compact and removes Open Rules button`() {
        composeTestRule.setContent {
            EufyAlertTheme {
                BundlesScreen(
                    bundles = emptyList(),
                    activeRulesCount = 1,
                    totalAlertsFolded = 0,
                    notificationsSaved = 0,
                    hasNotificationPermission = true,
                    hasNotificationAccess = true,
                    cameraOrderPreview = "Doorbell",
                    nowMillis = System.currentTimeMillis(),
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

        composeTestRule.onNodeWithTag("bundles_empty_state_card").assertIsDisplayed()
        composeTestRule.onNodeWithText("Waiting for security alerts").assertIsDisplayed()
        composeTestRule.onNodeWithTag("empty_open_rules_button").assertDoesNotExist()
        composeTestRule.onNodeWithText("Open Rules & Order").assertDoesNotExist()
    }

    @Test
    fun `BundleDayGrouping formats labels, groups by latest alert in time zone, and sorts newest first`() {
        val tz = TimeZone.getTimeZone("America/Los_Angeles")
        val now = millis(2026, 12, 27, 10, 0, tz)

        // Starts Dec 26 23:59, latest alert Dec 27 00:01 -> must group under Today (Dec 27)
        val crossMidnight = makeBundle(
            "b_cross",
            "Cross Midnight",
            listOf(millis(2026, 12, 26, 23, 59, tz), millis(2026, 12, 27, 0, 1, tz))
        )
        val yesterday = makeBundle(
            "b_yest",
            "Yesterday Cam",
            listOf(millis(2026, 12, 26, 14, 0, tz))
        )
        val dec24 = makeBundle(
            "b_dec24",
            "Dec 24 Cam",
            listOf(millis(2026, 12, 24, 9, 0, tz), millis(2026, 12, 24, 9, 1, tz))
        )
        val lastYear = makeBundle(
            "b_2025",
            "Last Year Cam",
            listOf(millis(2025, 12, 24, 15, 0, tz))
        )

        val groups = BundleDayGrouping.groupBundlesByDay(
            bundles = listOf(lastYear, yesterday, dec24, crossMidnight),
            nowMillis = now,
            timeZone = tz,
            locale = Locale.US
        )

        assertEquals(listOf("2026-12-27", "2026-12-26", "2026-12-24", "2025-12-24"), groups.map { it.dayKey })
        assertEquals(listOf("Today", "Yesterday", "Thu, Dec 24", "Wed, Dec 24, 2025"), groups.map { it.label })
        assertTrue(groups[0].isToday)
        assertFalse(groups[1].isToday)
        assertEquals(listOf("b_cross"), groups[0].bundles.map { it.bundle.id })
        assertEquals(2, groups[0].totalAlerts)
        assertEquals("1 bundle · 2 alerts", BundleDayGrouping.formatDayCountsSummary(1, 2))
        assertEquals("2 bundles · 1 alert", BundleDayGrouping.formatDayCountsSummary(2, 1))
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1600dp-xxhdpi")
    fun `BundlesScreen expands Today always, toggles other days independently, preserves open days on new alerts, and rolls over at midnight`() {
        val tz = TimeZone.getDefault()
        val nowState = mutableLongStateOf(millis(2026, 12, 27, 23, 55, tz))
        val todayBundle = makeBundle("b_today", "Today Cam", listOf(millis(2026, 12, 27, 10, 0, tz)))
        val yestBundle = makeBundle("b_yest", "Yesterday Cam", listOf(millis(2026, 12, 26, 18, 0, tz)))
        val olderBundle = makeBundle("b_older", "Older Cam", listOf(millis(2026, 12, 24, 12, 0, tz)))

        val bundlesState = mutableStateOf(listOf(todayBundle, yestBundle, olderBundle))
        val expandedKeysState = mutableStateOf(setOf<String>())

        composeTestRule.setContent {
            EufyAlertTheme {
                BundlesScreen(
                    bundles = bundlesState.value,
                    activeRulesCount = 1,
                    totalAlertsFolded = bundlesState.value.sumOf { it.events.size },
                    notificationsSaved = 0,
                    hasNotificationPermission = true,
                    hasNotificationAccess = true,
                    cameraOrderPreview = "Doorbell",
                    nowMillis = nowState.longValue,
                    activeSimulation = null,
                    expandedDayKeys = expandedKeysState.value,
                    onToggleDayExpanded = { key ->
                        expandedKeysState.value = if (key in expandedKeysState.value) {
                            expandedKeysState.value - key
                        } else {
                            expandedKeysState.value + key
                        }
                    },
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

        // Today is always expanded; Yesterday and Dec 24 start collapsed
        composeTestRule.onNodeWithTag("day_header_2026-12-27").assertIsDisplayed()
        composeTestRule.onNodeWithTag("bundle_card_b_today").assertIsDisplayed()
        composeTestRule.onNodeWithTag("day_header_2026-12-26").assertIsDisplayed()
        composeTestRule.onNodeWithTag("bundle_card_b_yest").assertDoesNotExist()
        composeTestRule.onNodeWithTag("day_header_2026-12-24").assertIsDisplayed()
        composeTestRule.onNodeWithTag("bundle_card_b_older").assertDoesNotExist()

        // Expand Dec 24 independently — Yesterday stays collapsed
        composeTestRule.onNodeWithTag("day_header_2026-12-24").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("bundle_card_b_older").assertIsDisplayed()
        composeTestRule.onNodeWithTag("bundle_card_b_yest").assertDoesNotExist()

        // New alert arrives on Today -> Dec 24 stays open!
        val newTodayBundle = makeBundle("b_today_2", "Today New", listOf(millis(2026, 12, 27, 23, 56, tz)))
        composeTestRule.runOnIdle {
            bundlesState.value = listOf(newTodayBundle, todayBundle, yestBundle, olderBundle)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("bundle_card_b_today_2").assertIsDisplayed()
        composeTestRule.onNodeWithTag("bundle_card_b_older").assertIsDisplayed()

        // Midnight rollover to Dec 28 -> old Today (Dec 27) becomes collapsed Yesterday with updated heading!
        composeTestRule.runOnIdle {
            nowState.longValue = millis(2026, 12, 28, 0, 1, tz)
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("day_header_2026-12-27")
            .assertIsDisplayed()
            .assertTextContains("Yesterday", substring = true)
        composeTestRule.onNodeWithTag("bundle_card_b_today").assertDoesNotExist()
        composeTestRule.onNodeWithTag("bundle_card_b_today_2").assertDoesNotExist()
        // Dec 24 stayed open across midnight!
        composeTestRule.onNodeWithTag("bundle_card_b_older").assertIsDisplayed()
    }

    @Test
    fun `emoji-style gold ringer icons all inflate cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        RingerIconOption.entries.forEach { option ->
            val drawable = ContextCompat.getDrawable(context, option.drawableRes)
            assertNotNull("Drawable failed to inflate for ${option.key}", drawable)
        }
    }
}
