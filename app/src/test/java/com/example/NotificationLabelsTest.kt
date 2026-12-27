package com.example

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.example.data.AlertBundleEntity
import com.example.data.BundleStatus
import com.example.data.BundleWithEvents
import com.example.data.CameraEventEntity
import com.example.data.CameraPriorityMatcher
import com.example.data.ThumbnailPriority
import com.example.notifications.LocalNotificationPublisher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NotificationLabelsTest {

    private lateinit var context: Application
    private lateinit var publisher: LocalNotificationPublisher

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Shadows.shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        context.getSystemService(NotificationManager::class.java).cancelAll()
        publisher = LocalNotificationPublisher(context)
    }

    @Suppress("DEPRECATION")
    private fun latestNotification(): Notification {
        val nm = context.getSystemService(NotificationManager::class.java)
        return Shadows.shadowOf(nm).allNotifications.last()
    }

    private fun createTempJpeg(name: String): String {
        val file = File(context.cacheDir, "$name.jpg")
        val bmp = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.DKGRAY)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        }
        bmp.recycle()
        return file.toURI().toString()
    }

    @Test
    fun `formatEventLabel strips rank prefixes ringing prefix and avoids synthetic Alert`() {
        val ranked = CameraEventEntity(
            id = "e1",
            bundleId = "b1",
            cameraZone = "Front Camera",
            caption = "Person spotted",
            imageRef = "",
            capturedAtMillis = 1_000L,
            priorityRank = 1,
            matchLabel = "#1 Front Yard"
        )
        assertEquals("Front Yard", CameraPriorityMatcher.formatEventLabel(ranked))

        val legacyRinging = CameraEventEntity(
            id = "e2",
            bundleId = "b1",
            cameraZone = "Front Porch",
            caption = "Someone is ringing",
            imageRef = "",
            capturedAtMillis = 2_000L,
            priorityRank = 1,
            matchLabel = "Ringing #1 Doorbell"
        )
        assertEquals("Ringing Doorbell", CameraPriorityMatcher.formatEventLabel(legacyRinging))

        val unmatched = CameraEventEntity(
            id = "e3",
            bundleId = "b1",
            cameraZone = "Side Gate",
            caption = "Motion detected",
            imageRef = "",
            capturedAtMillis = 3_000L,
            priorityRank = 0,
            matchLabel = "Unranked"
        )
        assertEquals("Side Gate", CameraPriorityMatcher.formatEventLabel(unmatched))

        val originalHumanAlert = CameraEventEntity(
            id = "e4",
            bundleId = "b1",
            cameraZone = "Human Alert",
            caption = "Motion",
            imageRef = "",
            capturedAtMillis = 4_000L,
            priorityRank = 0,
            matchLabel = "Unranked"
        )
        assertEquals("Human Alert", CameraPriorityMatcher.formatEventLabel(originalHumanAlert))

        val staleAlertMatch = CameraEventEntity(
            id = "e5",
            bundleId = "b1",
            cameraZone = "Driveway",
            caption = "Car detected",
            imageRef = "",
            capturedAtMillis = 5_000L,
            priorityRank = 0,
            matchLabel = "Alert"
        )
        assertEquals("Driveway", CameraPriorityMatcher.formatEventLabel(staleAlertMatch))
    }

    @Test
    fun `selectCover ringing promotion keeps priority rank 1 with Ringing prefix`() {
        val priorities = CameraPriorityMatcher.defaultEntities()
        val matchedEvents = listOf(
            CameraEventEntity(
                id = "walkway",
                bundleId = "b1",
                cameraZone = "Walkway",
                caption = "Motion",
                imageRef = "",
                capturedAtMillis = 1_000L
            ),
            CameraEventEntity(
                id = "ring_front",
                bundleId = "b1",
                cameraZone = "Front Yard",
                caption = "Someone is ringing",
                imageRef = "",
                capturedAtMillis = 2_000L
            )
        )
        val matchedResult = CameraPriorityMatcher.selectCover(
            events = matchedEvents,
            orderedPriorities = priorities,
            mode = ThumbnailPriority.PRIORITY_ORDER
        )
        assertEquals("ring_front", matchedResult.bestEventId)
        val promotedMatched = matchedResult.updatedEvents.first { it.id == "ring_front" }
        assertEquals(1, promotedMatched.priorityRank)
        assertEquals("Ringing Front Yard", promotedMatched.matchLabel)
        assertEquals("Ringing Front Yard", CameraPriorityMatcher.formatHeadlineForBest(promotedMatched))

        val unmatchedEvents = listOf(
            CameraEventEntity(
                id = "ring_gate",
                bundleId = "b2",
                cameraZone = "Side Gate",
                caption = "Visitor is ringing",
                imageRef = "",
                capturedAtMillis = 3_000L
            )
        )
        val unmatchedResult = CameraPriorityMatcher.selectCover(
            events = unmatchedEvents,
            orderedPriorities = priorities,
            mode = ThumbnailPriority.PRIORITY_ORDER
        )
        val promotedUnmatched = unmatchedResult.updatedEvents.first()
        assertEquals(1, promotedUnmatched.priorityRank)
        assertEquals("Ringing Side Gate", promotedUnmatched.matchLabel)
        assertEquals("Ringing Side Gate", CameraPriorityMatcher.formatHeadlineForBest(promotedUnmatched))
    }

    @Suppress("DEPRECATION")
    @Test
    fun `published notifications use only device name across headers rows grid grouped and watch titles`() = runBlocking {
        val parent = FrameLayout(context)
        val now = 1_760_000_000_000L
        val coverUri = createTempJpeg("label_cover")

        val ringingEvents = listOf(
            CameraEventEntity(
                id = "ev_0",
                bundleId = "b_ring",
                cameraZone = "Porch Cam",
                caption = "Someone is ringing",
                imageRef = coverUri,
                capturedAtMillis = now,
                priorityRank = 1,
                matchLabel = "Ringing #1 Doorbell"
            ),
            CameraEventEntity(
                id = "ev_1",
                bundleId = "b_ring",
                cameraZone = "Eufy Security",
                caption = "Motion detected",
                imageRef = "",
                capturedAtMillis = now + 1_000L,
                priorityRank = 2,
                matchLabel = "#2 Front Yard"
            ),
            CameraEventEntity(
                id = "ev_2",
                bundleId = "b_ring",
                cameraZone = "#3 Side Gate",
                caption = "Movement",
                imageRef = "",
                capturedAtMillis = now + 2_000L,
                priorityRank = 0,
                matchLabel = "Unranked"
            )
        )
        val ringingBundle = BundleWithEvents(
            bundle = AlertBundleEntity(
                id = "b_ring",
                ruleId = "rule_eufy",
                appName = "Eufy Security",
                packageName = "com.oceanwing.battery.cam",
                title = "Ringing #1 Doorbell",
                movementSummary = "",
                selectionRationale = "",
                status = BundleStatus.READY,
                startedAtMillis = now,
                updatedAtMillis = now + 2_000L,
                bestEventId = "ev_0",
                notificationId = 9001
            ),
            events = ringingEvents
        )

        assertTrue(publisher.publishBundleNotification(ringingBundle, compactGridLargeBundles = false))
        val notif = latestNotification()
        assertEquals("Ringing Doorbell", notif.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertEquals("Ringing Doorbell", notif.extras.getCharSequence(Notification.EXTRA_TITLE_BIG)?.toString())
        val contentText = notif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        assertFalse("Watch/grouped text should not contain rank prefix", contentText.contains("#1"))
        assertEquals("Someone is ringing", notif.extras.getCharSequence(Notification.EXTRA_SUMMARY_TEXT)?.toString())

        val collapsed = notif.contentView.apply(context, parent)
        assertEquals("Ringing Doorbell", collapsed.findViewById<TextView>(R.id.notif_title).text.toString())
        assertEquals(View.VISIBLE, collapsed.findViewById<ImageView>(R.id.notif_ringing_icon).visibility)

        val expanded = notif.bigContentView.apply(context, parent)
        assertEquals("Ringing Doorbell", expanded.findViewById<TextView>(R.id.notif_title).text.toString())
        assertEquals(View.VISIBLE, expanded.findViewById<ImageView>(R.id.notif_ringing_icon).visibility)
        // Newest-first other rows: ev_2 ("Side Gate"), ev_1 ("Front Yard")
        assertEquals("Side Gate", expanded.findViewById<TextView>(R.id.notif_row_0_title).text.toString())
        assertEquals("Front Yard", expanded.findViewById<TextView>(R.id.notif_row_1_title).text.toString())

        // Compact grid layout (7 events) uses matched device name / original title with no #rank or Alert
        val gridEvents = (0 until 7).map { idx ->
            CameraEventEntity(
                id = "g_$idx",
                bundleId = "b_grid",
                cameraZone = if (idx == 0) "Eufy Alert" else "Raw Cam $idx",
                caption = "Motion $idx",
                imageRef = "",
                capturedAtMillis = now + idx * 1_000L,
                priorityRank = idx + 1,
                matchLabel = if (idx == 0) "#1 Front Yard" else if (idx == 6) "#7 Backyard" else "Unranked"
            )
        }
        val gridBundle = BundleWithEvents(
            bundle = AlertBundleEntity(
                id = "b_grid",
                ruleId = "rule_eufy",
                appName = "Eufy Security",
                packageName = "com.oceanwing.battery.cam",
                title = "#1 Alert",
                movementSummary = "",
                selectionRationale = "",
                status = BundleStatus.READY,
                startedAtMillis = now,
                updatedAtMillis = now + 6_000L,
                bestEventId = "g_0",
                notificationId = 9002
            ),
            events = gridEvents
        )
        assertTrue(publisher.publishBundleNotification(gridBundle, compactGridLargeBundles = true))
        val gridNotif = latestNotification()
        assertEquals("Front Yard", gridNotif.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        val gridExpanded = gridNotif.bigContentView.apply(context, parent)
        assertEquals("Front Yard", gridExpanded.findViewById<TextView>(R.id.notif_title).text.toString())
        assertEquals("Backyard", gridExpanded.findViewById<TextView>(R.id.notif_grid_cell_0_label).text.toString())
        assertEquals("Raw Cam 5", gridExpanded.findViewById<TextView>(R.id.notif_grid_cell_1_label).text.toString())
    }
}
