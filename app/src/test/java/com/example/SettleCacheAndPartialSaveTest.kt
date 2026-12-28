package com.example

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.example.data.AlertBundleEntity
import com.example.data.AlertBundlerRepository
import com.example.data.AlertFoldDatabase
import com.example.data.BundleStatus
import com.example.data.CachedThumbnailItem
import com.example.data.CameraEventEntity
import com.example.data.ImageUtils
import com.example.notifications.PendingCaptureCoordinator
import com.example.notifications.pendingSettleMaxWaitLoops
import com.example.notifications.pendingSettleMaxWaitMs
import com.example.notifications.remainingSettleWaitMs
import com.example.ui.MainViewModel
import com.example.ui.SaveThumbnailUiState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettleCacheAndPartialSaveTest {

    private lateinit var app: Application
    private lateinit var context: Context
    private lateinit var thumbsDir: File

    @Before
    fun setUp() {
        Locale.setDefault(Locale.US)
        app = ApplicationProvider.getApplicationContext()
        context = app
        thumbsDir = File(context.filesDir, "captured_thumbs").apply {
            deleteRecursively()
            mkdirs()
        }
        runBlocking {
            val db = AlertFoldDatabase.getInstance(context)
            db.alertBundleDao().clearAll()
            AlertBundlerRepository(db).ensureSeeded()
        }
    }

    @After
    fun tearDown() {
        thumbsDir.deleteRecursively()
        runBlocking {
            AlertFoldDatabase.getInstance(context).alertBundleDao().clearAll()
        }
    }

    @Test
    fun `window finalizer pending wait scales with thumbnail settle setting plus margin`() {
        assertEquals(7_000L, pendingSettleMaxWaitMs(5))
        assertEquals(12_000L, pendingSettleMaxWaitMs(10))
        assertEquals(14_000L, pendingSettleMaxWaitMs(12))
        assertEquals(16_000L, pendingSettleMaxWaitMs(14))
        assertEquals(4_000L, pendingSettleMaxWaitMs(1))
        assertEquals(32_000L, pendingSettleMaxWaitMs(30))
        assertEquals(47_000L, pendingSettleMaxWaitMs(45))
        assertEquals(182_000L, pendingSettleMaxWaitMs(180))
        assertEquals(182_000L, pendingSettleMaxWaitMs(200))

        assertEquals(14, pendingSettleMaxWaitLoops(5))
        assertEquals(24, pendingSettleMaxWaitLoops(10))
        assertEquals(28, pendingSettleMaxWaitLoops(12))
        assertEquals(32, pendingSettleMaxWaitLoops(14))
        assertEquals(64, pendingSettleMaxWaitLoops(30))
        assertEquals(364, pendingSettleMaxWaitLoops(180))

        // Confirm longer presets exceed the old fixed ~8s (16 loop) cap
        assertTrue(pendingSettleMaxWaitLoops(10) > 16)
        assertTrue(pendingSettleMaxWaitLoops(12) > 16)
        assertTrue(pendingSettleMaxWaitLoops(14) > 16)
        assertTrue(pendingSettleMaxWaitLoops(30) > 32)
        assertTrue(pendingSettleMaxWaitLoops(180) > 64)
    }

    @Test
    fun `same alert update keeps original settle deadline and distinct alert resets it`() = runBlocking {
        assertEquals(10_000L, remainingSettleWaitMs(1_000L, settleSeconds = 10, nowMillis = 1_000L))
        assertEquals(7_000L, remainingSettleWaitMs(1_000L, settleSeconds = 10, nowMillis = 4_000L))
        assertEquals(0L, remainingSettleWaitMs(1_000L, settleSeconds = 10, nowMillis = 12_000L))
        assertEquals(30_000L, remainingSettleWaitMs(1_000L, settleSeconds = 30, nowMillis = 1_000L))
        assertEquals(40_000L, remainingSettleWaitMs(1_000L, settleSeconds = 40, nowMillis = 1_000L))
        assertEquals(180_000L, remainingSettleWaitMs(1_000L, settleSeconds = 180, nowMillis = 1_000L))
        assertEquals(180_000L, remainingSettleWaitMs(1_000L, settleSeconds = 220, nowMillis = 1_000L))
        assertEquals(2_000L, remainingSettleWaitMs(1_000L, settleSeconds = 1, nowMillis = 1_000L))

        val coordinator = PendingCaptureCoordinator<String>(
            scope = this,
            isSameAlert = { previous, incoming -> previous.payload.startsWith("same") && incoming.startsWith("same") },
            mergeSameAlert = { _, incoming -> incoming },
            prepareAndWait = {
                delay(5_000L)
                true
            },
            commitSlot = { _, _ -> },
            commitDisplaced = { }
        )

        val firstSlot = coordinator.submit("key_1", "same_v1", nowMillis = 1_000L)
        firstSlot.settleWindowMs = 17_000L

        // Same notification updates without image 4s later -> keeps original settleStartAtMillis and settleWindowMs
        val updatedSlot = coordinator.submit("key_1", "same_v2", nowMillis = 5_000L)
        assertEquals(1_000L, updatedSlot.settleStartedAtMillis)
        assertEquals(5_000L, updatedSlot.receivedAtMillis)
        assertEquals(17_000L, updatedSlot.settleWindowMs)

        // Distinct alert reuses same key 7s later -> gets a fresh settleStartAtMillis
        val distinctSlot = coordinator.submit("key_1", "different_alert", nowMillis = 8_000L)
        assertEquals(8_000L, distinctSlot.settleStartedAtMillis)

        coordinator.clearAll()
    }

    @Test
    fun `savePrivateThumbnail stores full received size as PNG while display decode still downscales`() {
        val original = Bitmap.createBitmap(1600, 900, Bitmap.Config.ARGB_8888)
        original.eraseColor(0xFF123456.toInt())

        val ref = ImageUtils.savePrivateThumbnail(context, original)
        original.recycle()

        assertNotNull(ref)
        assertTrue("Expected file:// URI, got $ref", ref!!.startsWith("file://"))
        assertTrue("Expected lossless .png cache file, got $ref", ref.endsWith(".png"))

        val savedFile = File(Uri.parse(ref).path!!)
        assertTrue(savedFile.exists() && savedFile.length() > 0L)

        // Check PNG magic bytes
        val header = savedFile.inputStream().use { s ->
            val buf = ByteArray(4)
            s.read(buf)
            buf
        }
        assertEquals(0x89, header[0].toInt() and 0xFF)
        assertEquals('P'.code, header[1].toInt() and 0xFF)
        assertEquals('N'.code, header[2].toInt() and 0xFF)
        assertEquals('G'.code, header[3].toInt() and 0xFF)

        // Check full received dimensions are preserved (NOT downscaled to 1024px)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(savedFile.absolutePath, bounds)
        assertEquals(1600, bounds.outWidth)
        assertEquals(900, bounds.outHeight)

        // Notification display decoding still downscales cleanly
        val displayBitmap = ImageUtils.decodeScaledBitmap(context, ref, maxEdgePx = 480)
        assertNotNull(displayBitmap)
        assertTrue("Expected display bitmap <= 480px wide, got ${displayBitmap!!.width}", displayBitmap.width <= 480)
        assertTrue("Expected display bitmap <= 270px high, got ${displayBitmap.height}", displayBitmap.height <= 270)
        displayBitmap.recycle()
    }

    @Test
    fun `saveSelectedThumbnailsToDocuments unselects only successfully saved thumbnails`() = runBlocking {
        val validBitmap = Bitmap.createBitmap(240, 135, Bitmap.Config.ARGB_8888)
        val validRef = ImageUtils.savePrivateThumbnail(context, validBitmap)!!
        validBitmap.recycle()
        val missingRef = Uri.fromFile(File(thumbsDir, "vanished_thumb.png")).toString()

        val validItem = CachedThumbnailItem(
            eventId = "ev_ok",
            bundleId = "b_partial",
            deviceLabel = "Doorbell",
            appName = "Eufy Security",
            imageRef = validRef,
            capturedAtMillis = 1_700_000_000_000L,
            isDismissed = false,
            widthPx = 240,
            heightPx = 135
        )
        val failingItem = CachedThumbnailItem(
            eventId = "ev_fail",
            bundleId = "b_partial",
            deviceLabel = "Patio",
            appName = "Eufy Security",
            imageRef = missingRef,
            capturedAtMillis = 1_700_000_005_000L,
            isDismissed = false,
            widthPx = 240,
            heightPx = 135
        )

        val vm = MainViewModel(app)
        // Seed saveThumbnailState with both items selected (simulating a file removed after listing)
        val field = MainViewModel::class.java.getDeclaredField("_saveThumbnailState")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val stateFlow = field.get(vm) as MutableStateFlow<SaveThumbnailUiState>
        stateFlow.value = SaveThumbnailUiState(
            isVisible = true,
            isLoading = false,
            isSaving = false,
            items = listOf(validItem, failingItem),
            selectedEventIds = setOf("ev_ok", "ev_fail"),
            savedEventIds = emptySet()
        )

        vm.saveSelectedThumbnailsToDocuments()
        val deadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (!vm.saveThumbnailState.value.isSaving && vm.saveThumbnailState.value.savedEventIds.contains("ev_ok")) {
                break
            }
            delay(25L)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        val after = vm.saveThumbnailState.value
        assertFalse(after.isSaving)
        assertEquals(setOf("ev_ok"), after.savedEventIds)
        assertEquals("Only the failed thumbnail should stay selected", setOf("ev_fail"), after.selectedEventIds)
    }
}
