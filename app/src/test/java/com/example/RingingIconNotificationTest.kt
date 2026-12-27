package com.example

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.test.core.app.ApplicationProvider
import com.example.data.AlertBundleEntity
import com.example.data.BundleStatus
import com.example.data.BundleWithEvents
import com.example.data.CameraEventEntity
import com.example.notifications.LocalNotificationPublisher
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RingingIconNotificationTest {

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

    private fun makeBundle(
        totalEvents: Int,
        caption: String,
        notifId: Int
    ): BundleWithEvents {
        val now = 1_760_000_000_000L
        val events = (0 until totalEvents).map { idx ->
            CameraEventEntity(
                id = "ev_$idx",
                bundleId = "bundle_$notifId",
                cameraZone = if (idx == 0) "Doorbell" else "Camera $idx",
                caption = if (idx == 0) caption else "Motion $idx",
                imageRef = "",
                capturedAtMillis = now + idx * 1_000L,
                priorityRank = idx + 1
            )
        }
        val bundle = AlertBundleEntity(
            id = "bundle_$notifId",
            ruleId = "rule_eufy",
            appName = "Eufy Security",
            packageName = "com.oceanwing.battery.cam",
            title = if (caption.contains("ringing", ignoreCase = true)) "Ringing Doorbell" else "Doorbell",
            movementSummary = "",
            selectionRationale = "",
            status = BundleStatus.READY,
            startedAtMillis = now,
            updatedAtMillis = now,
            bestEventId = events.first().id,
            notificationId = notifId
        )
        return BundleWithEvents(bundle = bundle, events = events)
    }

    @Suppress("DEPRECATION")
    @Test
    fun `ringing icon shows only for ringing alerts across collapsed expanded and grid layouts`() = runBlocking {
        val parent = FrameLayout(context)

        // Ringing list layout (collapsed + expanded)
        assertTrue(publisher.publishBundleNotification(makeBundle(2, "Someone is ringing", 8001)))
        val ringingList = latestNotification()
        val ringingCollapsed = ringingList.contentView.apply(context, parent)
        val ringingExpanded = ringingList.bigContentView.apply(context, parent)
        assertEquals(View.VISIBLE, ringingCollapsed.findViewById<ImageView>(R.id.notif_ringing_icon).visibility)
        assertEquals(View.VISIBLE, ringingExpanded.findViewById<ImageView>(R.id.notif_ringing_icon).visibility)

        // Ringing compact grid layout (7 events)
        assertTrue(
            publisher.publishBundleNotification(
                item = makeBundle(7, "Someone is ringing", 8002),
                compactGridLargeBundles = true
            )
        )
        val ringingGrid = latestNotification()
        val ringingGridView = ringingGrid.bigContentView.apply(context, parent)
        assertEquals(View.VISIBLE, ringingGridView.findViewById<ImageView>(R.id.notif_ringing_icon).visibility)

        // Non-ringing notification keeps icon hidden
        assertTrue(publisher.publishBundleNotification(makeBundle(2, "Human spotted", 8003)))
        val normalNotif = latestNotification()
        val normalCollapsed = normalNotif.contentView.apply(context, parent)
        val normalExpanded = normalNotif.bigContentView.apply(context, parent)
        assertEquals(View.GONE, normalCollapsed.findViewById<ImageView>(R.id.notif_ringing_icon).visibility)
        assertEquals(View.GONE, normalExpanded.findViewById<ImageView>(R.id.notif_ringing_icon).visibility)
    }

    private fun createSolidJpeg(name: String, color: Int): String {
        val file = java.io.File(context.cacheDir, "$name.jpg")
        val bmp = android.graphics.Bitmap.createBitmap(160, 100, android.graphics.Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        java.io.FileOutputStream(file).use { out ->
            bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, out)
        }
        bmp.recycle()
        return file.toURI().toString()
    }

    private fun centerPixelColor(imageView: ImageView): Int {
        val drawable = imageView.drawable as android.graphics.drawable.BitmapDrawable
        val bmp = drawable.bitmap
        return bmp.getPixel(bmp.width / 2, bmp.height / 2)
    }

    @Suppress("DEPRECATION")
    @Test
    fun `ringing notification borrows cover image with subtitle note and replaces when own picture arrives`() = runBlocking {
        val parent = FrameLayout(context)
        val now = 1_760_000_000_000L
        val yardUri = createSolidJpeg("borrow_yard", android.graphics.Color.BLUE)
        val ringUri = createSolidJpeg("own_ring", android.graphics.Color.RED)

        val ringingNoThumb = CameraEventEntity(
            id = "ev_ring",
            bundleId = "b_borrow",
            cameraZone = "Doorbell",
            caption = "Someone is ringing",
            imageRef = "",
            capturedAtMillis = now + 1_000L,
            priorityRank = 1,
            matchLabel = "Ringing Doorbell"
        )
        val yardWithThumb = CameraEventEntity(
            id = "ev_yard",
            bundleId = "b_borrow",
            cameraZone = "Front Yard",
            caption = "Motion detected",
            imageRef = yardUri,
            capturedAtMillis = now,
            priorityRank = 3,
            matchLabel = "Front Yard"
        )
        val patioWithThumb = CameraEventEntity(
            id = "ev_patio",
            bundleId = "b_borrow",
            cameraZone = "Patio",
            caption = "Motion detected",
            imageRef = ringUri,
            capturedAtMillis = now + 2_000L,
            priorityRank = 5,
            matchLabel = "Patio"
        )
        val bundle = AlertBundleEntity(
            id = "b_borrow",
            ruleId = "rule_eufy",
            appName = "Eufy Security",
            packageName = "com.oceanwing.battery.cam",
            title = "Ringing Doorbell",
            movementSummary = "",
            selectionRationale = "",
            status = BundleStatus.READY,
            startedAtMillis = now,
            updatedAtMillis = now + 2_000L,
            bestEventId = "ev_ring",
            notificationId = 8010
        )

        // Borrowed state (collapsed + expanded list)
        val borrowedItem = BundleWithEvents(bundle = bundle, events = listOf(yardWithThumb, ringingNoThumb, patioWithThumb))
        assertTrue(publisher.publishBundleNotification(borrowedItem))
        val borrowedNotif = latestNotification()
        val collapsed = borrowedNotif.contentView.apply(context, parent)
        val expanded = borrowedNotif.bigContentView.apply(context, parent)

        assertEquals("Ringing Doorbell", collapsed.findViewById<android.widget.TextView>(R.id.notif_title).text.toString())
        assertEquals(View.VISIBLE, collapsed.findViewById<ImageView>(R.id.notif_ringing_icon).visibility)
        assertTrue(collapsed.findViewById<android.widget.TextView>(R.id.notif_subtitle).text.toString().contains("Picture from Front Yard"))
        assertTrue(android.graphics.Color.blue(centerPixelColor(collapsed.findViewById(R.id.notif_cover_thumb))) > 180)

        assertEquals("Ringing Doorbell", expanded.findViewById<android.widget.TextView>(R.id.notif_title).text.toString())
        assertEquals(View.VISIBLE, expanded.findViewById<ImageView>(R.id.notif_ringing_icon).visibility)
        assertTrue(expanded.findViewById<android.widget.TextView>(R.id.notif_subtitle).text.toString().contains("Picture from Front Yard"))
        assertTrue(android.graphics.Color.blue(centerPixelColor(expanded.findViewById(R.id.notif_cover_thumb))) > 180)

        // Confirm ringing event's own imageRef was NOT mutated
        assertEquals("", ringingNoThumb.imageRef)

        // Borrowed state in compact grid layout (7 total events)
        val extraEvents = (0 until 4).map { idx ->
            CameraEventEntity(
                id = "ev_extra_$idx",
                bundleId = "b_borrow",
                cameraZone = "Backyard $idx",
                caption = "Motion",
                imageRef = "",
                capturedAtMillis = now + 3_000L + idx * 1_000L,
                priorityRank = 0
            )
        }
        val gridItem = BundleWithEvents(
            bundle = bundle.copy(notificationId = 8011),
            events = listOf(yardWithThumb, ringingNoThumb, patioWithThumb) + extraEvents
        )
        assertTrue(publisher.publishBundleNotification(gridItem, compactGridLargeBundles = true))
        val gridExpanded = latestNotification().bigContentView.apply(context, parent)
        assertEquals(View.VISIBLE, gridExpanded.findViewById<ImageView>(R.id.notif_ringing_icon).visibility)
        assertTrue(gridExpanded.findViewById<android.widget.TextView>(R.id.notif_subtitle).text.toString().contains("Picture from Front Yard"))
        assertTrue(android.graphics.Color.blue(centerPixelColor(gridExpanded.findViewById(R.id.notif_cover_thumb))) > 180)

        // Own picture arrives -> replaces borrowed picture and removes "Picture from ..." note
        val ringingWithThumb = ringingNoThumb.copy(imageRef = ringUri)
        val ownItem = BundleWithEvents(bundle = bundle.copy(notificationId = 8012), events = listOf(yardWithThumb, ringingWithThumb, patioWithThumb))
        assertTrue(publisher.publishBundleNotification(ownItem))
        val ownNotif = latestNotification()
        val ownCollapsed = ownNotif.contentView.apply(context, parent)
        val ownExpanded = ownNotif.bigContentView.apply(context, parent)

        assertEquals("Ringing Doorbell", ownCollapsed.findViewById<android.widget.TextView>(R.id.notif_title).text.toString())
        assertEquals(View.VISIBLE, ownCollapsed.findViewById<ImageView>(R.id.notif_ringing_icon).visibility)
        assertEquals("Someone is ringing", ownCollapsed.findViewById<android.widget.TextView>(R.id.notif_subtitle).text.toString())
        assertTrue(android.graphics.Color.red(centerPixelColor(ownCollapsed.findViewById(R.id.notif_cover_thumb))) > 180)

        assertEquals("Someone is ringing", ownExpanded.findViewById<android.widget.TextView>(R.id.notif_subtitle).text.toString())
        assertTrue(android.graphics.Color.red(centerPixelColor(ownExpanded.findViewById(R.id.notif_cover_thumb))) > 180)
    }

    @Suppress("DEPRECATION")
    @Test
    fun `manual non-ringing cover hides ringing icon and borrowed note even when bundle title had Ringing`() = runBlocking {
        val parent = FrameLayout(context)
        val now = 1_760_000_000_000L
        val patioUri = createSolidJpeg("manual_patio", android.graphics.Color.GREEN)

        val ringing = CameraEventEntity(
            id = "ev_ring",
            bundleId = "b_manual",
            cameraZone = "Doorbell",
            caption = "Someone is ringing",
            imageRef = "",
            capturedAtMillis = now,
            priorityRank = 1,
            matchLabel = "Ringing Doorbell"
        )
        val patio = CameraEventEntity(
            id = "ev_patio",
            bundleId = "b_manual",
            cameraZone = "Patio",
            caption = "Motion detected",
            imageRef = patioUri,
            capturedAtMillis = now + 1_000L,
            priorityRank = 5,
            matchLabel = "Patio"
        )
        val manualBundle = BundleWithEvents(
            bundle = AlertBundleEntity(
                id = "b_manual",
                ruleId = "rule_eufy",
                appName = "Eufy Security",
                packageName = "com.oceanwing.battery.cam",
                title = "Ringing Doorbell",
                movementSummary = "",
                selectionRationale = "Manually pinned",
                status = BundleStatus.READY,
                startedAtMillis = now,
                updatedAtMillis = now + 1_000L,
                bestEventId = "ev_patio",
                isManualCover = true,
                notificationId = 8013
            ),
            events = listOf(ringing, patio)
        )

        assertTrue(publisher.publishBundleNotification(manualBundle))
        val notif = latestNotification()
        val collapsed = notif.contentView.apply(context, parent)
        val expanded = notif.bigContentView.apply(context, parent)

        assertEquals("Patio", collapsed.findViewById<android.widget.TextView>(R.id.notif_title).text.toString())
        assertEquals(View.GONE, collapsed.findViewById<ImageView>(R.id.notif_ringing_icon).visibility)
        assertEquals("Motion detected", collapsed.findViewById<android.widget.TextView>(R.id.notif_subtitle).text.toString())

        assertEquals("Patio", expanded.findViewById<android.widget.TextView>(R.id.notif_title).text.toString())
        assertEquals(View.GONE, expanded.findViewById<ImageView>(R.id.notif_ringing_icon).visibility)
        assertEquals("Motion detected", expanded.findViewById<android.widget.TextView>(R.id.notif_subtitle).text.toString())
    }
}
