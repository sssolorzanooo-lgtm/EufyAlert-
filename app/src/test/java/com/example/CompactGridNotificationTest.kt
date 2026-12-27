package com.example

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Parcel
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.example.data.AlertBundleEntity
import com.example.data.BundleStatus
import com.example.data.BundleWithEvents
import com.example.data.CameraEventEntity
import com.example.data.UserPreferencesRepository
import com.example.notifications.ExpandedLayoutMode
import com.example.notifications.LocalNotificationPublisher
import com.example.notifications.computeLayoutPlan
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CompactGridNotificationTest {

    private lateinit var context: Application

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancelAll()
    }

    private fun makeBundle(
        eventCount: Int,
        notifId: Int = 4001,
        imageRefProvider: (Int) -> String = { "" }
    ): BundleWithEvents {
        val baseTime = 1_700_000_000_000L
        val events = (0 until eventCount).map { idx ->
            // idx 0 is the #1 priority winner (oldest timestamp so we prove newest-first ordering for others).
            val isWinner = idx == 0
            CameraEventEntity(
                id = "ev_$idx",
                bundleId = "bundle_test",
                cameraZone = if (isWinner) "Walkway" else "Camera $idx",
                caption = "Detected motion #$idx",
                imageRef = imageRefProvider(idx),
                capturedAtMillis = baseTime + idx * 60_000L,
                priorityRank = idx + 1,
                sourceKey = "src_$idx"
            )
        }
        val bundle = AlertBundleEntity(
            id = "bundle_test",
            ruleId = "rule_eufy",
            appName = "Eufy Security",
            packageName = "com.oceanwing.battery.cam",
            title = "Walkway",
            movementSummary = "Walkway → Camera 1",
            selectionRationale = "Rank #1",
            status = BundleStatus.READY,
            windowSeconds = 60,
            startedAtMillis = baseTime,
            updatedAtMillis = baseTime + eventCount * 60_000L,
            bestEventId = "ev_0",
            notificationId = notifId
        )
        return BundleWithEvents(bundle = bundle, events = events)
    }

    private fun createTempJpeg(name: String, width: Int = 480, height: Int = 270, color: Int = Color.BLUE): String {
        val file = File(context.cacheDir, "$name.jpg")
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(color)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        }
        bmp.recycle()
        return file.toURI().toString()
    }

    private fun latestNotification(): Notification {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val list = shadowOf(nm).allNotifications
        assertTrue("Expected at least one posted notification", list.isNotEmpty())
        return list.last()
    }

    private fun parcelSizeBytes(notification: Notification): Int {
        val parcel = Parcel.obtain()
        return try {
            notification.writeToParcel(parcel, 0)
            parcel.dataSize()
        } finally {
            parcel.recycle()
        }
    }

    @Test
    fun `compact grid preference defaults to false and persists across restart`() = runBlocking {
        val repo = UserPreferencesRepository(context)
        assertFalse(repo.preferences.first().compactGridLargeBundles)

        repo.setCompactGridLargeBundles(true)
        assertTrue(UserPreferencesRepository(context).preferences.first().compactGridLargeBundles)

        repo.setCompactGridLargeBundles(false)
        assertFalse(UserPreferencesRepository(context).preferences.first().compactGridLargeBundles)
    }

    @Test
    fun `computeLayoutPlan keeps list layout when compact grid is OFF`() {
        for (count in listOf(6, 7, 10, 11)) {
            val item = makeBundle(count)
            val plan = computeLayoutPlan(
                totalEventsCount = item.events.size,
                otherEvents = item.waveSortedOtherEvents(),
                compactGridEnabled = false,
                maxOtherRows = 6,
                showOverflowLink = true
            )
            assertEquals("count=$count should stay LIST when OFF", ExpandedLayoutMode.LIST, plan.mode)
            assertFalse(plan.showGridOverflowCell)
        }
    }

    @Test
    fun `computeLayoutPlan handles 6, 7, 10, 11, and 12 events when compact grid is ON`() {
        val p6 = makeBundle(6).let {
            computeLayoutPlan(it.events.size, it.waveSortedOtherEvents(), true, maxOtherRows = 3, showOverflowLink = true)
        }
        assertEquals(ExpandedLayoutMode.LIST, p6.mode)
        assertEquals(5, p6.visibleOthers.size)
        assertEquals(0, p6.overflowCount)

        val p7 = makeBundle(7).let {
            computeLayoutPlan(it.events.size, it.waveSortedOtherEvents(), true, maxOtherRows = 6, showOverflowLink = true)
        }
        assertEquals(ExpandedLayoutMode.COMPACT_GRID, p7.mode)
        assertEquals(6, p7.visibleOthers.size)
        assertEquals(2, p7.totalGridRows)
        assertEquals(0, p7.overflowCount)
        assertFalse(p7.showGridOverflowCell)

        val p10 = makeBundle(10).let {
            computeLayoutPlan(it.events.size, it.waveSortedOtherEvents(), true, maxOtherRows = 6, showOverflowLink = true)
        }
        assertEquals(ExpandedLayoutMode.COMPACT_GRID, p10.mode)
        assertEquals(9, p10.visibleOthers.size)
        assertEquals(3, p10.totalGridRows)
        assertEquals(0, p10.overflowCount)
        assertFalse(p10.showGridOverflowCell)

        val p11 = makeBundle(11).let {
            computeLayoutPlan(it.events.size, it.waveSortedOtherEvents(), true, maxOtherRows = 6, showOverflowLink = true)
        }
        assertEquals(ExpandedLayoutMode.COMPACT_GRID, p11.mode)
        assertEquals(8, p11.visibleOthers.size)
        assertEquals(3, p11.totalGridRows)
        assertEquals(2, p11.overflowCount)
        assertTrue(p11.showGridOverflowCell)
        // Newest 8 other events: ev_10 down to ev_3
        assertEquals((10 downTo 3).map { "ev_$it" }, p11.visibleOthers.map { it.id })

        val p12 = makeBundle(12).let {
            computeLayoutPlan(it.events.size, it.waveSortedOtherEvents(), true, maxOtherRows = 6, showOverflowLink = true)
        }
        assertEquals(ExpandedLayoutMode.COMPACT_GRID, p12.mode)
        assertEquals(8, p12.visibleOthers.size)
        assertEquals(3, p12.overflowCount)
        assertTrue(p12.showGridOverflowCell)
    }

    @Test
    fun `publishBundleNotification switches layouts cleanly for 6, 7, 10, and 11 events`() = runBlocking {
        val publisher = LocalNotificationPublisher(context)
        val parent = FrameLayout(context)

        // 6 events, ON -> list layout (cover + 5 rows)
        assertTrue(
            publisher.publishBundleNotification(
                item = makeBundle(6, notifId = 5006),
                compactGridLargeBundles = true
            )
        )
        val n6 = latestNotification()
        assertEquals(R.layout.notif_bundle_collapsed_full, n6.contentView.layoutId)
        assertEquals(R.layout.notif_bundle_expanded, n6.bigContentView.layoutId)
        val v6 = n6.bigContentView.apply(context, parent)
        assertEquals(View.VISIBLE, v6.findViewById<View>(R.id.notif_row_4).visibility)
        assertEquals(View.GONE, v6.findViewById<View>(R.id.notif_row_5).visibility)
        assertEquals(View.GONE, v6.findViewById<View>(R.id.notif_overflow_row).visibility)

        // 7 events, ON -> grid layout, 2 rows visible, 6 other cells visible
        assertTrue(
            publisher.publishBundleNotification(
                item = makeBundle(7, notifId = 5007),
                compactGridLargeBundles = true
            )
        )
        val n7 = latestNotification()
        assertEquals(R.layout.notif_bundle_collapsed_full, n7.contentView.layoutId)
        assertEquals(R.layout.notif_bundle_expanded_grid, n7.bigContentView.layoutId)
        val v7 = n7.bigContentView.apply(context, parent)
        assertEquals(View.VISIBLE, v7.findViewById<View>(R.id.notif_grid_row_0).visibility)
        assertEquals(View.VISIBLE, v7.findViewById<View>(R.id.notif_grid_row_1).visibility)
        assertEquals(View.GONE, v7.findViewById<View>(R.id.notif_grid_row_2).visibility)
        assertEquals(View.VISIBLE, v7.findViewById<View>(R.id.notif_grid_cell_5).visibility)
        // Newest other event for 7 total is ev_6 ("Camera 6")
        assertEquals("Camera 6", v7.findViewById<TextView>(R.id.notif_grid_cell_0_label).text.toString())
        assertTrue(v7.findViewById<TextView>(R.id.notif_grid_cell_0_time).text.isNotBlank())

        // 10 events, ON -> grid layout, 3 rows visible, cell 8 shows event (no "+N more")
        assertTrue(
            publisher.publishBundleNotification(
                item = makeBundle(10, notifId = 5010),
                compactGridLargeBundles = true
            )
        )
        val n10 = latestNotification()
        assertEquals(R.layout.notif_bundle_expanded_grid, n10.bigContentView.layoutId)
        val v10 = n10.bigContentView.apply(context, parent)
        assertEquals(View.VISIBLE, v10.findViewById<View>(R.id.notif_grid_row_2).visibility)
        assertEquals(View.VISIBLE, v10.findViewById<View>(R.id.notif_grid_cell_8).visibility)
        assertEquals(View.VISIBLE, v10.findViewById<View>(R.id.notif_grid_cell_8_content).visibility)
        assertEquals(View.GONE, v10.findViewById<View>(R.id.notif_grid_cell_8_more).visibility)
        assertEquals("Camera 1", v10.findViewById<TextView>(R.id.notif_grid_cell_8_label).text.toString())

        // 11 events with real images, ON -> grid layout, 8 newest + "+2 more", watch pic & Binder budget intact
        val imageUris = (0 until 11).map { idx ->
            createTempJpeg("grid_test_$idx", color = Color.rgb(idx * 20, 80, 180))
        }
        assertTrue(
            publisher.publishBundleNotification(
                item = makeBundle(11, notifId = 5011, imageRefProvider = { imageUris[it] }),
                compactGridLargeBundles = true
            )
        )
        val n11 = latestNotification()
        assertEquals(R.layout.notif_bundle_collapsed_full, n11.contentView.layoutId)
        assertEquals(R.layout.notif_bundle_expanded_grid, n11.bigContentView.layoutId)
        assertNotNull("Expected watch BigPictureStyle template", n11.extras.getString(Notification.EXTRA_TEMPLATE))
        assertNotNull("Expected large icon for watch", n11.getLargeIcon())
        val sizeBytes = parcelSizeBytes(n11)
        assertTrue("Notification parcel ${sizeBytes}B should stay well under 1 MB Binder limit", sizeBytes < 750_000)

        val v11 = n11.bigContentView.apply(context, parent)
        assertEquals(View.VISIBLE, v11.findViewById<View>(R.id.notif_grid_row_2).visibility)
        assertEquals(View.VISIBLE, v11.findViewById<View>(R.id.notif_grid_cell_8).visibility)
        assertEquals(View.GONE, v11.findViewById<View>(R.id.notif_grid_cell_8_content).visibility)
        assertEquals(View.VISIBLE, v11.findViewById<View>(R.id.notif_grid_cell_8_more).visibility)
        assertEquals("+2 more", v11.findViewById<TextView>(R.id.notif_grid_cell_8_more).text.toString())
        assertEquals("Camera 10", v11.findViewById<TextView>(R.id.notif_grid_cell_0_label).text.toString())
        assertEquals("Camera 3", v11.findViewById<TextView>(R.id.notif_grid_cell_7_label).text.toString())

        // 11 events, OFF -> stays on original list layout
        assertTrue(
            publisher.publishBundleNotification(
                item = makeBundle(11, notifId = 5012),
                compactGridLargeBundles = false
            )
        )
        val n11Off = latestNotification()
        assertEquals(R.layout.notif_bundle_expanded, n11Off.bigContentView.layoutId)
    }
}
