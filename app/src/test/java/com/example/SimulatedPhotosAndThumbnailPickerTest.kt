package com.example

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.AlertBundleEntity
import com.example.data.AlertBundlerRepository
import com.example.data.AlertFoldDatabase
import com.example.data.BundleStatus
import com.example.data.CachedThumbnailItem
import com.example.data.CameraEventEntity
import com.example.data.ImageUtils
import com.example.data.ThumbnailExportManager
import com.example.ui.MainViewModel
import com.example.ui.UiToast
import com.example.ui.components.SaveThumbnailSheet
import com.example.ui.theme.EufyAlertTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.util.Locale

private const val TEST_AUTHORITY = "com.example.test.photoprovider"

class FakePhotoContentProvider : ContentProvider() {
    companion object {
        val entries: MutableMap<String, Pair<File, String?>> = mutableMapOf()
    }

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? = entries[uri.path]?.second

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = entries[uri.path]?.first
            ?: throw FileNotFoundException("No fake photo for $uri")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SimulatedPhotosAndThumbnailPickerTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application
    private lateinit var context: Context
    private lateinit var tempSourceDir: File
    private lateinit var thumbsDir: File

    @Before
    fun setUp() {
        Locale.setDefault(Locale.US)
        app = ApplicationProvider.getApplicationContext()
        context = app
        tempSourceDir = File(context.cacheDir, "test_photo_sources").apply {
            deleteRecursively()
            mkdirs()
        }
        thumbsDir = File(context.filesDir, "captured_thumbs").apply {
            deleteRecursively()
            mkdirs()
        }
        FakePhotoContentProvider.entries.clear()
        Robolectric.buildContentProvider(FakePhotoContentProvider::class.java).create(TEST_AUTHORITY)

        runBlocking {
            val db = AlertFoldDatabase.getInstance(context)
            db.alertBundleDao().clearAll()
            AlertBundlerRepository(db).ensureSeeded()
        }
    }

    @After
    fun tearDown() {
        FakePhotoContentProvider.entries.clear()
        tempSourceDir.deleteRecursively()
        thumbsDir.deleteRecursively()
        runBlocking {
            AlertFoldDatabase.getInstance(context).alertBundleDao().clearAll()
        }
    }

    @Test
    fun `copyUriToPrivateThumbnail preserves exact bytes extensions and uniqueness`() {
        val jpgBytes = createEncodedBytes(Bitmap.CompressFormat.JPEG, 160, 120)
        val pngBytes = createEncodedBytes(Bitmap.CompressFormat.PNG, 120, 160)
        val webpBytes = createEncodedBytes(Bitmap.CompressFormat.WEBP_LOSSY, 200, 100)

        val jpgUri = registerFakePhoto("/photo_a", "jpg_src.bin", jpgBytes, "image/jpeg")
        val pngUri = registerFakePhoto("/photo_b", "png_src.bin", pngBytes, "image/png")
        val webpUri = registerFakePhoto("/photo_c", "webp_src.bin", webpBytes, "image/webp")
        val magicPngUri = registerFakePhoto("/photo_d", "no_ext_bin", pngBytes, null)

        val copiedJpg1 = ImageUtils.copyUriToPrivateThumbnail(context, jpgUri)
        val copiedJpg2 = ImageUtils.copyUriToPrivateThumbnail(context, jpgUri)
        val copiedPng = ImageUtils.copyUriToPrivateThumbnail(context, pngUri)
        val copiedWebp = ImageUtils.copyUriToPrivateThumbnail(context, webpUri)
        val copiedMagicPng = ImageUtils.copyUriToPrivateThumbnail(context, magicPngUri)

        assertNotNull(copiedJpg1)
        assertNotNull(copiedJpg2)
        assertNotNull(copiedPng)
        assertNotNull(copiedWebp)
        assertNotNull(copiedMagicPng)

        assertNotEquals("Each copy must use a unique filename", copiedJpg1, copiedJpg2)
        assertTrue(copiedJpg1!!.startsWith("file://") && copiedJpg1.endsWith(".jpg"))
        assertTrue(copiedPng!!.startsWith("file://") && copiedPng.endsWith(".png"))
        assertTrue(copiedWebp!!.startsWith("file://") && copiedWebp.endsWith(".webp"))
        assertTrue(copiedMagicPng!!.startsWith("file://") && copiedMagicPng.endsWith(".png"))

        val jpgFile = File(Uri.parse(copiedJpg1).path!!)
        val pngFile = File(Uri.parse(copiedPng).path!!)
        val webpFile = File(Uri.parse(copiedWebp).path!!)

        assertEquals(thumbsDir.canonicalPath, jpgFile.parentFile?.canonicalPath)
        assertArrayEquals(jpgBytes, jpgFile.readBytes())
        assertArrayEquals(pngBytes, pngFile.readBytes())
        assertArrayEquals(webpBytes, webpFile.readBytes())
    }

    @Test
    fun `copyUriToPrivateThumbnail returns null and leaves no tmp file on failure`() {
        val missingUri = Uri.parse("content://$TEST_AUTHORITY/does_not_exist")
        val emptyUri = registerFakePhoto("/empty", "empty.jpg", ByteArray(0), "image/jpeg")

        assertNull(ImageUtils.copyUriToPrivateThumbnail(context, missingUri))
        assertNull(ImageUtils.copyUriToPrivateThumbnail(context, emptyUri))
        assertTrue(thumbsDir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test
    fun `runCustomPhotoBurst copies picked content URIs to captured_thumbs and stores file URIs`() = runBlocking {
        val pngBytes = createEncodedBytes(Bitmap.CompressFormat.PNG, 180, 120)
        val jpgBytes = createEncodedBytes(Bitmap.CompressFormat.JPEG, 240, 135)
        val uri1 = registerFakePhoto("/sim_1", "sim1.bin", pngBytes, "image/png")
        val uri2 = registerFakePhoto("/sim_2", "sim2.bin", jpgBytes, "image/jpeg")

        val vm = MainViewModel(app)
        val toastCollected = mutableListOf<String>()
        val job = launch {
            vm.toasts.collect { toast ->
                if (toast is UiToast.Info) toastCollected.add(toast.message)
            }
        }

        vm.runCustomPhotoBurst(listOf(uri1 to "Doorbell", uri2 to "Walkway"))
        waitUntil(timeoutMs = 5_000L) {
            toastCollected.isNotEmpty()
        }
        job.cancel()
        assertFalse(
            "Expected no copy failure toast, got $toastCollected",
            toastCollected.any { it.contains("failed", ignoreCase = true) || it.contains("Could not copy", ignoreCase = true) }
        )

        val bundles = AlertFoldDatabase.getInstance(context).alertBundleDao().getActiveBundlesSnapshot()
        assertEquals(1, bundles.size)
        val events = bundles.first().events
        assertEquals(2, events.size)

        events.forEach { ev ->
            assertTrue("Expected file:// URI, got ${ev.imageRef}", ev.imageRef.startsWith("file://"))
            assertFalse("Must not store content:// URI", ev.imageRef.startsWith("content://"))
        }

        val doorbellRef = events.first { it.cameraZone == "Doorbell" }.imageRef
        val walkwayRef = events.first { it.cameraZone == "Walkway" }.imageRef
        assertTrue(doorbellRef.endsWith(".png"))
        assertTrue(walkwayRef.endsWith(".jpg"))
        assertArrayEquals(pngBytes, File(Uri.parse(doorbellRef).path!!).readBytes())
        assertArrayEquals(jpgBytes, File(Uri.parse(walkwayRef).path!!).readBytes())
    }

    @Test
    fun `runCustomPhotoBurst shows message and creates no bundle when all copies fail`() = runBlocking {
        val badUri = Uri.parse("content://$TEST_AUTHORITY/unreadable_photo")

        val vm = MainViewModel(app)
        val toast = mutableListOf<String>()
        val job = launch {
            vm.toasts.collect { if (it is UiToast.Info) toast.add(it.message) }
        }

        vm.runCustomPhotoBurst(listOf(badUri to "Patio"))
        waitUntil(timeoutMs = 5_000L) { toast.isNotEmpty() }
        job.cancel()

        val bundles = AlertFoldDatabase.getInstance(context).alertBundleDao().getActiveBundlesSnapshot()
        assertTrue("No bundle should be created when all photos fail to copy", bundles.isEmpty())
        assertTrue(
            "Expected failure message, got $toast",
            toast.any { it.contains("Could not copy", ignoreCase = true) }
        )
        assertTrue(
            "No stray files should remain",
            thumbsDir.listFiles().orEmpty().isEmpty()
        )
    }

    @Test
    fun `runCustomPhotoBurst succeeds with 1 photo and partial failure`() = runBlocking {
        val validBytes = createEncodedBytes(Bitmap.CompressFormat.JPEG, 100, 100)
        val validUri = registerFakePhoto("/only_valid", "ok.jpg", validBytes, "image/jpeg")
        val badUri = Uri.parse("content://$TEST_AUTHORITY/unreadable_photo")

        val vm = MainViewModel(app)
        val toast = mutableListOf<String>()
        val job = launch {
            vm.toasts.collect { if (it is UiToast.Info) toast.add(it.message) }
        }

        vm.runCustomPhotoBurst(listOf(validUri to "Doorbell", badUri to "Patio"))
        waitUntil(timeoutMs = 5_000L) { toast.isNotEmpty() }
        job.cancel()

        val db = AlertFoldDatabase.getInstance(context)
        val bundles = db.alertBundleDao().getActiveBundlesSnapshot()
        assertEquals(1, bundles.size)
        val events = db.alertBundleDao().getBundleWithEvents(bundles.first().bundle.id)!!.events
        assertEquals(1, events.size)
        assertTrue(
            "Expected singular folded message with partial copy warning, got $toast",
            toast.any { it.contains("Folded 1 notification", ignoreCase = true) && it.contains("1 photo failed to copy", ignoreCase = true) }
        )
    }

    @Test
    fun `runCustomPhotoBurst succeeds with 6 photos without enforcing a 4 photo cap`() = runBlocking {
        val uris = (1..6).map { idx ->
            val bytes = createEncodedBytes(Bitmap.CompressFormat.JPEG, 80 + idx, 80)
            registerFakePhoto("/six_$idx", "p$idx.jpg", bytes, "image/jpeg") to "Camera $idx"
        }

        val vm = MainViewModel(app)
        val toast = mutableListOf<String>()
        val job = launch {
            vm.toasts.collect { if (it is UiToast.Info) toast.add(it.message) }
        }

        vm.runCustomPhotoBurst(uris)
        waitUntil(timeoutMs = 5_000L) { toast.isNotEmpty() }
        job.cancel()

        val db = AlertFoldDatabase.getInstance(context)
        val bundles = db.alertBundleDao().getActiveBundlesSnapshot()
        assertEquals(1, bundles.size)
        val events = db.alertBundleDao().getBundleWithEvents(bundles.first().bundle.id)!!.events
        assertEquals(6, events.size)
        assertTrue(toast.any { it.contains("Folded 6 notifications", ignoreCase = true) })
    }

    @Test
    fun `save thumbnail picker starts empty saves nothing automatically and exports only selected`() = runBlocking {
        val file1 = File(thumbsDir, "thumb_pick_1.jpg").apply {
            writeBytes(createEncodedBytes(Bitmap.CompressFormat.JPEG, 160, 90))
        }
        val file2 = File(thumbsDir, "thumb_pick_2.png").apply {
            writeBytes(createEncodedBytes(Bitmap.CompressFormat.PNG, 120, 120))
        }

        val db = AlertFoldDatabase.getInstance(context)
        val bundle = AlertBundleEntity(
            id = "b_picker_test",
            ruleId = "rule_eufy",
            appName = "Eufy Security",
            packageName = "com.oceanwing.battery.cam",
            title = "Doorbell",
            movementSummary = "Summary",
            selectionRationale = "Rationale",
            status = BundleStatus.READY,
            startedAtMillis = 1_000L,
            updatedAtMillis = 3_000L
        )
        db.alertBundleDao().upsertBundle(bundle)
        db.cameraEventDao().insertEvents(
            listOf(
                CameraEventEntity(
                    id = "ev_pick_1",
                    bundleId = bundle.id,
                    cameraZone = "Doorbell",
                    caption = "Motion",
                    imageRef = Uri.fromFile(file1).toString(),
                    capturedAtMillis = 2_000L
                ),
                CameraEventEntity(
                    id = "ev_pick_2",
                    bundleId = bundle.id,
                    cameraZone = "Patio",
                    caption = "Person",
                    imageRef = Uri.fromFile(file2).toString(),
                    capturedAtMillis = 3_000L
                )
            )
        )

        val beforeCount = queryExportedFileNames().size
        val vm = MainViewModel(app)
        vm.openSaveThumbnailsSheet()
        waitUntil(timeoutMs = 5_000L) {
            !vm.saveThumbnailState.value.isLoading && vm.saveThumbnailState.value.items.size == 2
        }

        // Opening starts with none selected and saves nothing automatically.
        assertTrue(vm.saveThumbnailState.value.selectedEventIds.isEmpty())
        assertTrue(vm.saveThumbnailState.value.savedEventIds.isEmpty())
        assertEquals(beforeCount, queryExportedFileNames().size)

        // Calling save with nothing selected does nothing.
        vm.saveSelectedThumbnailsToDocuments()
        assertEquals(beforeCount, queryExportedFileNames().size)

        // Select only ev_pick_2 (Patio), toggle ev_pick_1 on then off.
        vm.toggleThumbnailSelection("ev_pick_1")
        assertEquals(setOf("ev_pick_1"), vm.saveThumbnailState.value.selectedEventIds)
        vm.toggleThumbnailSelection("ev_pick_1")
        assertTrue(vm.saveThumbnailState.value.selectedEventIds.isEmpty())

        vm.toggleThumbnailSelection("ev_pick_2")
        assertEquals(setOf("ev_pick_2"), vm.saveThumbnailState.value.selectedEventIds)

        val patioItem = vm.saveThumbnailState.value.items.first { it.eventId == "ev_pick_2" }
        val doorbellItem = vm.saveThumbnailState.value.items.first { it.eventId == "ev_pick_1" }
        val expectedPatioName = ThumbnailExportManager.formatThumbnailFileName(patioItem, "png")
        val unexpectedDoorbellName = ThumbnailExportManager.formatThumbnailFileName(doorbellItem, "jpg")

        vm.saveSelectedThumbnailsToDocuments()
        waitUntil(timeoutMs = 5_000L) {
            !vm.saveThumbnailState.value.isSaving && vm.saveThumbnailState.value.savedEventIds.contains("ev_pick_2")
        }

        // Selection is cleared and only selected item is marked saved and exported.
        assertTrue(vm.saveThumbnailState.value.selectedEventIds.isEmpty())
        assertEquals(setOf("ev_pick_2"), vm.saveThumbnailState.value.savedEventIds)
        val exportedNames = queryExportedFileNames()
        assertTrue("Expected $expectedPatioName in $exportedNames", expectedPatioName in exportedNames)
        assertFalse("Did not expect $unexpectedDoorbellName in $exportedNames", unexpectedDoorbellName in exportedNames)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h915dp-xxhdpi")
    fun `SaveThumbnailSheet shows checkboxes single Save selected button and preview expand`() {
        val item1 = CachedThumbnailItem(
            eventId = "ui_ev_1",
            bundleId = "b1",
            deviceLabel = "Doorbell",
            appName = "Eufy Security",
            imageRef = "drawable:img_cam_porch_clear",
            capturedAtMillis = 1_700_000_000_000L,
            isDismissed = false,
            widthPx = 640,
            heightPx = 360
        )
        val item2 = CachedThumbnailItem(
            eventId = "ui_ev_2",
            bundleId = "b1",
            deviceLabel = "Patio",
            appName = "Eufy Security",
            imageRef = "drawable:img_cam_driveway_far",
            capturedAtMillis = 1_700_000_010_000L,
            isDismissed = false,
            widthPx = 480,
            heightPx = 360
        )

        var selected = setOf<String>()
        var saved = setOf("ui_ev_2")
        var saveSelectedClicks = 0

        composeRule.setContent {
            EufyAlertTheme {
                val selectedState = androidx.compose.runtime.remember {
                    androidx.compose.runtime.mutableStateOf(selected)
                }
                val savedState = androidx.compose.runtime.remember {
                    androidx.compose.runtime.mutableStateOf(saved)
                }
                SaveThumbnailSheet(
                    thumbnails = listOf(item1, item2),
                    isLoading = false,
                    isSaving = false,
                    selectedEventIds = selectedState.value,
                    savedEventIds = savedState.value,
                    onToggleSelect = { id ->
                        val next = if (id in selectedState.value) {
                            selectedState.value - id
                        } else {
                            selectedState.value + id
                        }
                        selected = next
                        selectedState.value = next
                    },
                    onSaveSelected = {
                        saveSelectedClicks++
                        saved = savedState.value + selectedState.value
                        savedState.value = saved
                        selected = emptySet()
                        selectedState.value = emptySet()
                    },
                    onDismiss = {}
                )
            }
        }

        // Initial state: Save selected (0) disabled, no Save All button, saved badge visible on item 2
        composeRule.onNodeWithText("Save selected (0)").assertIsDisplayed()
        composeRule.onNodeWithTag("save_selected_thumbnails_button").assertIsNotEnabled()
        composeRule.onNodeWithText("Save All").assertDoesNotExist()
        composeRule.onNodeWithTag("thumbnail_saved_badge_ui_ev_2", useUnmergedTree = true).assertIsDisplayed()

        // Tap preview to enlarge, then tap again to collapse
        composeRule.onNodeWithTag("thumbnail_preview_ui_ev_1").performClick()
        composeRule.onNodeWithTag("thumbnail_expanded_preview_ui_ev_1").assertIsDisplayed()
        composeRule.onNodeWithTag("thumbnail_expanded_preview_ui_ev_1").performClick()
        composeRule.onNodeWithTag("thumbnail_expanded_preview_ui_ev_1").assertDoesNotExist()

        // Select item 1 via checkbox -> Save selected (1) enabled -> click saves and clears selection
        composeRule.onNodeWithTag("thumbnail_checkbox_ui_ev_1").performClick()
        composeRule.onNodeWithText("Save selected (1)").assertIsDisplayed()
        composeRule.onNodeWithTag("save_selected_thumbnails_button").assertIsEnabled()

        composeRule.onNodeWithTag("save_selected_thumbnails_button").performClick()
        assertEquals(1, saveSelectedClicks)
        composeRule.onNodeWithText("Save selected (0)").assertIsDisplayed()
        composeRule.onNodeWithTag("save_selected_thumbnails_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("thumbnail_saved_badge_ui_ev_1", useUnmergedTree = true).assertIsDisplayed()
    }

    private fun registerFakePhoto(
        path: String,
        fileName: String,
        bytes: ByteArray,
        mimeType: String?
    ): Uri {
        val file = File(tempSourceDir, fileName).apply { writeBytes(bytes) }
        FakePhotoContentProvider.entries[path] = file to mimeType
        return Uri.parse("content://$TEST_AUTHORITY$path")
    }

    private fun createEncodedBytes(format: Bitmap.CompressFormat, width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        bitmap.compress(format, 90, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    private fun queryExportedFileNames(): Set<String> {
        val names = mutableSetOf<String>()
        val collection = MediaStore.Files.getContentUri("external")
        context.contentResolver.query(
            collection,
            arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH),
            null,
            null,
            null
        )?.use { cursor ->
            val nameCol = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
            val relCol = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
            while (cursor.moveToNext()) {
                val rel = if (relCol >= 0) cursor.getString(relCol) else null
                val name = if (nameCol >= 0) cursor.getString(nameCol) else null
                if (rel == ThumbnailExportManager.RELATIVE_PATH && name != null) {
                    names.add(name)
                }
            }
        }
        return names
    }

    private suspend fun waitUntil(timeoutMs: Long, condition: suspend () -> Boolean) {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            kotlinx.coroutines.delay(25L)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }
}
