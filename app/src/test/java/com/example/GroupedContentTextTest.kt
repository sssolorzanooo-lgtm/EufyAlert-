package com.example

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.provider.Settings
import android.text.format.DateFormat
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.example.data.AlertBundleEntity
import com.example.data.BundleStatus
import com.example.data.BundleWithEvents
import com.example.data.CameraEventEntity
import com.example.notifications.LocalNotificationPublisher
import com.example.notifications.formatGroupedContentText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Date

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GroupedContentTextTest {

    private lateinit var context: Application

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancelAll()
    }

    @Test
    fun `short description appends separator and time`() {
        assertEquals(
            "Snapshot #8 · 9:25 PM",
            formatGroupedContentText(
                cameraTitle = "Walkway",
                description = "Snapshot #8",
                timeText = "9:25 PM"
            )
        )
    }

    @Test
    fun `empty or blank description shows only time`() {
        assertEquals(
            "9:25 PM",
            formatGroupedContentText("Walkway", "", "9:25 PM")
        )
        assertEquals(
            "21:25",
            formatGroupedContentText("Walkway", "   \n  ", "21:25")
        )
    }

    @Test
    fun `long description shortens with ellipsis and stays on one line with time intact`() {
        val result = formatGroupedContentText(
            cameraTitle = "Front Yard",
            description = "Person spotted near the\ndriveway gate carrying a very large package",
            timeText = "10:42 PM"
        )
        assertFalse("Must stay on one line", result.contains('\n'))
        assertTrue("Expected ellipsis in shortened text: $result", result.contains('…'))
        assertTrue("Expected time at end: $result", result.endsWith(" · 10:42 PM"))
        assertTrue(
            "Full line should fit budget: Front Yard $result",
            "Front Yard $result".length <= 48
        )
    }

    @Test
    fun `extremely long camera title falls back to time only so time is not cut off`() {
        assertEquals(
            "9:25 PM",
            formatGroupedContentText(
                cameraTitle = "North Driveway Side Gate Entrance Camera Unit",
                description = "Someone detected",
                timeText = "9:25 PM"
            )
        )
    }

    @Test
    fun `published notification EXTRA_TEXT uses latest alert time and keeps custom subtitle unchanged`() = runBlocking {
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, "24")
        val earlier = 1_700_000_000_000L
        val latest = earlier + 5 * 60_000L
        val expectedTime = DateFormat.getTimeFormat(context).format(Date(latest))
        val longCaption = "Person spotted near the driveway gate carrying a large brown box"

        val bundle = AlertBundleEntity(
            id = "bundle_time",
            ruleId = "rule_eufy",
            appName = "Eufy Security",
            packageName = "com.oceanwing.battery.cam",
            title = "Front Yard",
            movementSummary = "Front Yard",
            selectionRationale = "Rank #1",
            status = BundleStatus.READY,
            windowSeconds = 60,
            startedAtMillis = earlier,
            updatedAtMillis = latest,
            bestEventId = "ev_1",
            notificationId = 6001
        )
        val item = BundleWithEvents(
            bundle = bundle,
            events = listOf(
                CameraEventEntity(
                    id = "ev_1",
                    bundleId = "bundle_time",
                    cameraZone = "Front Yard",
                    caption = longCaption,
                    imageRef = "",
                    capturedAtMillis = earlier,
                    priorityRank = 1
                ),
                CameraEventEntity(
                    id = "ev_2",
                    bundleId = "bundle_time",
                    cameraZone = "Backyard",
                    caption = "Snapshot #2",
                    imageRef = "",
                    capturedAtMillis = latest,
                    priorityRank = 2
                )
            )
        )

        val publisher = LocalNotificationPublisher(context)
        assertTrue(publisher.publishBundleNotification(item))

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val posted = shadowOf(nm).allNotifications.last()
        val extraText = posted.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        assertTrue("Expected EXTRA_TEXT to end with '$expectedTime', got '$extraText'", extraText.endsWith(" · $expectedTime"))
        assertTrue("Expected shortened EXTRA_TEXT with ellipsis, got '$extraText'", extraText.contains('…'))

        // Custom collapsed and expanded views must keep the full unshortened description.
        val parent = FrameLayout(context)
        @Suppress("DEPRECATION")
        val collapsed = posted.contentView.apply(context, parent)
        @Suppress("DEPRECATION")
        val expanded = posted.bigContentView.apply(context, parent)
        assertEquals(longCaption, collapsed.findViewById<TextView>(R.id.notif_subtitle).text.toString())
        assertEquals(longCaption, expanded.findViewById<TextView>(R.id.notif_subtitle).text.toString())
    }
}
