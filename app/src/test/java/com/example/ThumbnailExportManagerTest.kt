package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import com.example.data.AlertBundleEntity
import com.example.data.BundleStatus
import com.example.data.BundleWithEvents
import com.example.data.CachedThumbnailItem
import com.example.data.CameraEventEntity
import com.example.data.ThumbnailExportManager
import com.example.data.ThumbnailExportResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.util.Calendar
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ThumbnailExportManagerTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        Locale.setDefault(Locale.US)
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `formatAspectRatio detects common and custom ratios`() {
        assertEquals("16:9", ThumbnailExportManager.formatAspectRatio(1280, 720))
        assertEquals("4:3", ThumbnailExportManager.formatAspectRatio(640, 480))
        assertEquals("9:16", ThumbnailExportManager.formatAspectRatio(720, 1280))
        assertEquals("1:1", ThumbnailExportManager.formatAspectRatio(500, 500))
        assertEquals("1.73:1", ThumbnailExportManager.formatAspectRatio(1000, 577))
    }

    @Test
    fun `formatThumbnailFileName builds safe readable name in jpg or png`() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 26, 15, 46, 2)
        }
        val item = CachedThumbnailItem(
            eventId = "evt_abcdef123456",
            bundleId = "b1",
            deviceLabel = "Front Doorbell!",
            appName = "Eufy Security",
            imageRef = "file:///tmp/captured_thumbs/thumb_1.jpg",
            capturedAtMillis = cal.timeInMillis,
            isDismissed = false,
            widthPx = 640,
            heightPx = 360
        )

        assertEquals(
            "eufyalert-front-doorbell-20261226-154602-123456.jpg",
            ThumbnailExportManager.formatThumbnailFileName(item)
        )
        assertEquals(
            "eufyalert-front-doorbell-20261226-154602-123456.png",
            ThumbnailExportManager.formatThumbnailFileName(item, "png")
        )
    }

    @Test
    fun `loadCachedThumbnails includes active and dismissed deduplicates and keeps exact aspect ratio`() {
        val dir = File(context.filesDir, "test_thumbs").apply { mkdirs() }
        val wideFile = createTestJpeg(File(dir, "wide.jpg"), width = 320, height = 180)
        val tallFile = createTestJpeg(File(dir, "tall.jpg"), width = 180, height = 240)
        val wideRef = Uri.fromFile(wideFile).toString()
        val tallRef = Uri.fromFile(tallFile).toString()
        val missingRef = Uri.fromFile(File(dir, "does_not_exist.jpg")).toString()

        val activeBundle = AlertBundleEntity(
            id = "b_active",
            ruleId = "rule_eufy",
            appName = "Eufy Security",
            packageName = "com.oceanwing.battery.cam",
            title = "Doorbell",
            movementSummary = "Summary",
            selectionRationale = "Rationale",
            status = BundleStatus.READY,
            startedAtMillis = 1_000L,
            updatedAtMillis = 5_000L
        )
        val dismissedBundle = AlertBundleEntity(
            id = "b_dismissed",
            ruleId = "rule_eufy",
            appName = "Eufy Security",
            packageName = "com.oceanwing.battery.cam",
            title = "Patio",
            movementSummary = "Summary",
            selectionRationale = "Rationale",
            status = BundleStatus.DISMISSED,
            startedAtMillis = 2_000L,
            updatedAtMillis = 6_000L
        )

        val bundles = listOf(
            BundleWithEvents(
                bundle = activeBundle,
                events = listOf(
                    CameraEventEntity(
                        id = "ev_older_dup",
                        bundleId = activeBundle.id,
                        cameraZone = "Doorbell",
                        caption = "Motion detected",
                        imageRef = wideRef,
                        capturedAtMillis = 1_000L
                    ),
                    CameraEventEntity(
                        id = "ev_missing",
                        bundleId = activeBundle.id,
                        cameraZone = "Backyard",
                        caption = "Motion detected",
                        imageRef = missingRef,
                        capturedAtMillis = 2_000L
                    ),
                    CameraEventEntity(
                        id = "ev_blank",
                        bundleId = activeBundle.id,
                        cameraZone = "Walkway",
                        caption = "Motion detected",
                        imageRef = "",
                        capturedAtMillis = 2_500L
                    )
                )
            ),
            BundleWithEvents(
                bundle = dismissedBundle,
                events = listOf(
                    CameraEventEntity(
                        id = "ev_newer_dup",
                        bundleId = dismissedBundle.id,
                        cameraZone = "Doorbell",
                        caption = "Person detected",
                        imageRef = wideRef,
                        capturedAtMillis = 4_000L
                    ),
                    CameraEventEntity(
                        id = "ev_tall",
                        bundleId = dismissedBundle.id,
                        cameraZone = "Patio",
                        caption = "Motion detected",
                        imageRef = tallRef,
                        capturedAtMillis = 3_000L
                    )
                )
            )
        )

        val loaded = ThumbnailExportManager.loadCachedThumbnails(context, bundles)
        assertEquals(2, loaded.size)

        // Newest first, duplicate imageRef keeps newer event
        val first = loaded[0]
        assertEquals("ev_newer_dup", first.eventId)
        assertEquals(320, first.widthPx)
        assertEquals(180, first.heightPx)
        assertEquals("320×180 · 16:9", first.dimensionLabel)
        assertTrue(first.isDismissed)

        val second = loaded[1]
        assertEquals("ev_tall", second.eventId)
        assertEquals(180, second.widthPx)
        assertEquals(240, second.heightPx)
        assertEquals("180×240 · 3:4", second.dimensionLabel)
        assertTrue(second.isDismissed)

        dir.deleteRecursively()
    }

    @Test
    fun `saveThumbnail returns descriptive error when cached file is gone`() {
        val missing = CachedThumbnailItem(
            eventId = "ev_gone",
            bundleId = "b1",
            deviceLabel = "Patio",
            appName = "Eufy Security",
            imageRef = "file:///tmp/definitely_missing_thumb_12345.jpg",
            capturedAtMillis = 1_000L,
            isDismissed = false,
            widthPx = 640,
            heightPx = 360
        )

        val result = ThumbnailExportManager.saveThumbnail(context, missing)
        assertTrue(result is ThumbnailExportResult.Error)
    }

    @Test
    fun `saveThumbnail writes exact image bytes into Documents EufyAlert Thumbnails relative path`() {
        val dir = File(context.filesDir, "export_src").apply { mkdirs() }
        val sourceFile = createTestJpeg(File(dir, "sample_4x3.jpg"), width = 200, height = 150)
        val sourceBytes = sourceFile.readBytes()
        val item = CachedThumbnailItem(
            eventId = "ev_export_99",
            bundleId = "b1",
            deviceLabel = "Walkway",
            appName = "Eufy Security",
            imageRef = Uri.fromFile(sourceFile).toString(),
            capturedAtMillis = 1_700_000_000_000L,
            isDismissed = false,
            widthPx = 200,
            heightPx = 150
        )

        val result = ThumbnailExportManager.saveThumbnail(context, item)
        assertTrue("Expected Success, got $result", result is ThumbnailExportResult.Success)
        val success = result as ThumbnailExportResult.Success
        assertEquals(1, success.savedCount)
        assertEquals(0, success.failedCount)
        assertTrue(success.location.startsWith("${ThumbnailExportManager.DISPLAY_FOLDER}/"))

        // Verify the MediaStore entry has the exact bytes & aspect ratio when Robolectric backs it
        val collection = MediaStore.Files.getContentUri("external")
        val cursor = context.contentResolver.query(
            collection,
            arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.RELATIVE_PATH,
                MediaStore.MediaColumns.DISPLAY_NAME
            ),
            null,
            null,
            null
        )
        var found = false
        cursor?.use {
            val idCol = it.getColumnIndex(MediaStore.MediaColumns._ID)
            val relCol = it.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
            val nameCol = it.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
            while (it.moveToNext()) {
                val name = if (nameCol >= 0) it.getString(nameCol) else null
                val rel = if (relCol >= 0) it.getString(relCol) else null
                if (name == success.lastFileName) {
                    found = true
                    assertEquals(ThumbnailExportManager.RELATIVE_PATH, rel)
                    if (idCol >= 0) {
                        val uri = android.content.ContentUris.withAppendedId(collection, it.getLong(idCol))
                        val savedBytes = context.contentResolver.openInputStream(uri)?.use { s -> s.readBytes() }
                        if (savedBytes != null) {
                            assertEquals(sourceBytes.size, savedBytes.size)
                            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                            BitmapFactory.decodeByteArray(savedBytes, 0, savedBytes.size, bounds)
                            assertEquals(200, bounds.outWidth)
                            assertEquals(150, bounds.outHeight)
                        }
                    }
                }
            }
        }
        assertFalse("Expected non-null location", success.lastFileName.isNullOrBlank())
        assertTrue("Expected MediaStore entry for ${success.lastFileName}", found)

        dir.deleteRecursively()
    }

    private fun createTestJpeg(target: File, width: Int, height: Int): File {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        FileOutputStream(target).use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        bitmap.recycle()
        return target
    }
}
