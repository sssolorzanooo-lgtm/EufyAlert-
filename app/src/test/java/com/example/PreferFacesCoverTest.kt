package com.example

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.AlertBundleEntity
import com.example.data.AlertBundlerRepository
import com.example.data.AlertFoldDatabase
import com.example.data.AppBackupPayload
import com.example.data.BundleStatus
import com.example.data.CameraEventEntity
import com.example.data.CameraPriorityMatcher
import com.example.data.DetectedFaceMetrics
import com.example.data.DeviceBackupManager
import com.example.data.FaceDetectorEngine
import com.example.data.FaceDetectorProvider
import com.example.data.FaceScanResult
import com.example.data.FaceScanStatus
import com.example.data.FaceScorer
import com.example.data.ThumbnailPriority
import com.example.data.UserPreferences
import com.example.data.UserPreferencesRepository
import com.example.notifications.AlertFoldNotificationListener
import com.example.notifications.LocalNotificationPublisher
import com.example.ui.MainViewModel
import com.example.ui.screens.BundlesScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SimulateScreen
import com.example.ui.theme.EufyAlertTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h1800dp-xxhdpi")
class PreferFacesCoverTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application
    private lateinit var context: Context
    private lateinit var db: AlertFoldDatabase
    private lateinit var repository: AlertBundlerRepository
    private lateinit var prefsRepository: UserPreferencesRepository
    private lateinit var notifManager: NotificationManager
    private lateinit var thumbsDir: File
    private val viewModelStore = androidx.lifecycle.ViewModelStore()
    private var nextVmKey = 0

    private fun createViewModel(): MainViewModel {
        val vm = MainViewModel(app)
        viewModelStore.put("vm_${nextVmKey++}", vm)
        return vm
    }

    @Before
    fun setUp() {
        Locale.setDefault(Locale.US)
        app = ApplicationProvider.getApplicationContext()
        context = app
        db = AlertFoldDatabase.getInstance(context)
        repository = AlertBundlerRepository(db)
        prefsRepository = UserPreferencesRepository(context)
        notifManager = context.getSystemService(NotificationManager::class.java)
        Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        thumbsDir = File(context.filesDir, "captured_thumbs").apply {
            deleteRecursively()
            mkdirs()
        }
        FaceDetectorProvider.resetToDefault()
        notifManager.cancelAll()
        runBlocking(Dispatchers.IO) {
            db.alertBundleDao().clearAll()
            repository.ensureSeeded()
            prefsRepository.setPreferFacesForCover(true)
        }
    }

    @After
    fun tearDown() {
        viewModelStore.clear()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        FaceDetectorProvider.resetToDefault()
        notifManager.cancelAll()
        thumbsDir.deleteRecursively()
        runBlocking {
            db.alertBundleDao().clearAll()
            prefsRepository.setPreferFacesForCover(true)
        }
    }

    // --- 1. FaceScorer unit tests ---

    @Test
    fun `face scorer returns zero when no faces found`() {
        val result = FaceScorer.scoreFaces(emptyList(), 640, 480)
        assertEquals(FaceScanStatus.SCANNED, result.status)
        assertFalse(result.faceFound)
        assertEquals(0, result.faceCount)
        assertEquals(0f, result.bestScore, 0.0001f)
    }

    @Test
    fun `face scorer ranks larger face above smaller face at same angle`() {
        val small = FaceScorer.scoreSingleFace(
            DetectedFaceMetrics(widthPx = 60f, heightPx = 60f),
            imageWidth = 640,
            imageHeight = 480
        )
        val large = FaceScorer.scoreSingleFace(
            DetectedFaceMetrics(widthPx = 180f, heightPx = 180f),
            imageWidth = 640,
            imageHeight = 480
        )
        assertTrue("Expected large ($large) > small ($small)", large > small)
    }

    @Test
    fun `face scorer ranks frontal face above turned yaw roll and pitch faces`() {
        val frontal = FaceScorer.scoreSingleFace(
            DetectedFaceMetrics(widthPx = 140f, heightPx = 140f, 0f, 0f, 0f),
            640, 480
        )
        val turnedYaw = FaceScorer.scoreSingleFace(
            DetectedFaceMetrics(widthPx = 140f, heightPx = 140f, 0f, 45f, 0f),
            640, 480
        )
        val tiltedRoll = FaceScorer.scoreSingleFace(
            DetectedFaceMetrics(widthPx = 140f, heightPx = 140f, 0f, 0f, 45f),
            640, 480
        )
        val pitched = FaceScorer.scoreSingleFace(
            DetectedFaceMetrics(widthPx = 140f, heightPx = 140f, 45f, 0f, 0f),
            640, 480
        )
        assertTrue("frontal ($frontal) > yaw ($turnedYaw)", frontal > turnedYaw)
        assertTrue("frontal ($frontal) > roll ($tiltedRoll)", frontal > tiltedRoll)
        assertTrue("frontal ($frontal) > pitch ($pitched)", frontal > pitched)
        assertTrue("even turned face ($turnedYaw) > 0", turnedYaw > 0f)
    }

    // --- 2. CameraPriorityMatcher.selectCover with face preference ---

    @Test
    fun `selectCover only compares winning camera pictures and never borrows higher face from lower camera`() {
        val priorities = CameraPriorityMatcher.defaultEntities()
        val events = listOf(
            CameraEventEntity(
                id = "doorbell_no_face",
                bundleId = "b1",
                cameraZone = "Doorbell",
                caption = "Person",
                imageRef = "file:///doorbell_1.jpg",
                capturedAtMillis = 1_000L,
                faceScanStatus = FaceScanStatus.SCANNED.name,
                faceFound = false,
                faceScore = 0f
            ),
            CameraEventEntity(
                id = "patio_huge_face",
                bundleId = "b1",
                cameraZone = "Patio",
                caption = "Person",
                imageRef = "file:///patio_1.jpg",
                capturedAtMillis = 2_000L,
                faceScanStatus = FaceScanStatus.SCANNED.name,
                faceFound = true,
                faceScore = 0.99f
            )
        )
        val result = CameraPriorityMatcher.selectCover(
            events = events,
            orderedPriorities = priorities,
            mode = ThumbnailPriority.PRIORITY_ORDER,
            preferFacesForCover = true
        )
        assertEquals("doorbell_no_face", result.bestEventId)
        assertTrue(result.eventReasons["patio_huge_face"].orEmpty().contains("camera", ignoreCase = true))
    }

    @Test
    fun `selectCover skips higher priority camera with no picture and applies face scoring to next camera`() {
        val priorities = CameraPriorityMatcher.defaultEntities()
        val events = listOf(
            CameraEventEntity(
                id = "doorbell_no_pic",
                bundleId = "b1",
                cameraZone = "Doorbell",
                caption = "Motion",
                imageRef = "",
                capturedAtMillis = 1_000L
            ),
            CameraEventEntity(
                id = "walkway_1",
                bundleId = "b1",
                cameraZone = "Walkway",
                caption = "Person",
                imageRef = "file:///w1.jpg",
                capturedAtMillis = 2_000L,
                faceScanStatus = FaceScanStatus.SCANNED.name,
                faceFound = true,
                faceScore = 0.40f
            ),
            CameraEventEntity(
                id = "walkway_2",
                bundleId = "b1",
                cameraZone = "Walkway",
                caption = "Person",
                imageRef = "file:///w2.jpg",
                capturedAtMillis = 3_000L,
                faceScanStatus = FaceScanStatus.SCANNED.name,
                faceFound = true,
                faceScore = 0.78f
            )
        )
        val result = CameraPriorityMatcher.selectCover(
            events = events,
            orderedPriorities = priorities,
            mode = ThumbnailPriority.PRIORITY_ORDER,
            preferFacesForCover = true
        )
        assertEquals("walkway_2", result.bestEventId)
    }

    @Test
    fun `selectCover keeps first photo on tie and when no faces found and replaces only when strictly higher`() {
        val priorities = CameraPriorityMatcher.defaultEntities()
        val noFaceEvents = listOf(
            CameraEventEntity(
                id = "d1", bundleId = "b1", cameraZone = "Doorbell", caption = "1",
                imageRef = "file:///d1.jpg", capturedAtMillis = 1_000L,
                faceScanStatus = FaceScanStatus.SCANNED.name, faceFound = false, faceScore = 0f
            ),
            CameraEventEntity(
                id = "d2", bundleId = "b1", cameraZone = "Doorbell", caption = "2",
                imageRef = "file:///d2.jpg", capturedAtMillis = 2_000L,
                faceScanStatus = FaceScanStatus.SCANNED.name, faceFound = false, faceScore = 0f
            )
        )
        assertEquals(
            "d1",
            CameraPriorityMatcher.selectCover(noFaceEvents, priorities, ThumbnailPriority.PRIORITY_ORDER, preferFacesForCover = true).bestEventId
        )

        val tieEvents = listOf(
            noFaceEvents[0].copy(faceFound = true, faceScore = 0.65f, faceCount = 1),
            noFaceEvents[1].copy(faceFound = true, faceScore = 0.65f, faceCount = 1)
        )
        assertEquals(
            "d1",
            CameraPriorityMatcher.selectCover(tieEvents, priorities, ThumbnailPriority.PRIORITY_ORDER, preferFacesForCover = true).bestEventId
        )

        val higherLaterEvents = listOf(
            noFaceEvents[0].copy(faceFound = true, faceScore = 0.55f, faceCount = 1),
            noFaceEvents[1].copy(faceFound = true, faceScore = 0.80f, faceCount = 1)
        )
        val resOn = CameraPriorityMatcher.selectCover(higherLaterEvents, priorities, ThumbnailPriority.PRIORITY_ORDER, preferFacesForCover = true)
        assertEquals("d2", resOn.bestEventId)
        assertTrue(resOn.eventReasons["d2"].orEmpty().contains("Highest face score", ignoreCase = true))

        val resOff = CameraPriorityMatcher.selectCover(higherLaterEvents, priorities, ThumbnailPriority.PRIORITY_ORDER, preferFacesForCover = false)
        assertEquals("d2", resOff.bestEventId) // off mode preserves existing newest-first behavior
    }

    @Test
    fun `selectCover keeps ringing doorbell first and only compares ringing events of that camera`() {
        val priorities = CameraPriorityMatcher.defaultEntities()
        val events = listOf(
            CameraEventEntity(
                id = "ring_1", bundleId = "b1", cameraZone = "Doorbell", caption = "Someone is ringing",
                imageRef = "file:///r1.jpg", capturedAtMillis = 1_000L,
                faceScanStatus = FaceScanStatus.SCANNED.name, faceFound = true, faceScore = 0.45f
            ),
            CameraEventEntity(
                id = "ring_2", bundleId = "b1", cameraZone = "Doorbell", caption = "Someone is ringing",
                imageRef = "file:///r2.jpg", capturedAtMillis = 2_000L,
                faceScanStatus = FaceScanStatus.SCANNED.name, faceFound = true, faceScore = 0.85f
            ),
            CameraEventEntity(
                id = "non_ring_best_face", bundleId = "b1", cameraZone = "Doorbell", caption = "Person detected",
                imageRef = "file:///p1.jpg", capturedAtMillis = 3_000L,
                faceScanStatus = FaceScanStatus.SCANNED.name, faceFound = true, faceScore = 0.99f
            )
        )
        val result = CameraPriorityMatcher.selectCover(
            events = events,
            orderedPriorities = priorities,
            mode = ThumbnailPriority.PRIORITY_ORDER,
            preferFacesForCover = true
        )
        assertEquals("ring_2", result.bestEventId)
    }

    // --- 3. Manual pin & same-alert image preservation ---

    @Test
    fun `manual pinned cover always wins even when another photo scores higher`() = runBlocking {
        val rule = repository.getRule("rule_eufy")!!
        val bundle = repository.createBundleFromImages(
            rule = rule,
            title = "Doorbell",
            frames = listOf(
                Triple("Doorbell", "Photo #1", "file:///p1.jpg"),
                Triple("Doorbell", "Photo #2", "file:///p2.jpg")
            ),
            faceResults = listOf(
                FaceScanResult.noFace(),
                FaceScanResult(FaceScanStatus.SCANNED, faceFound = true, faceCount = 1, bestScore = 0.92f)
            ),
            preferFacesForCover = true
        )
        val firstEvent = bundle.sortedEvents.first()
        repository.setManualCover(bundle.bundle.id, firstEvent.id)
        repository.recordFaceScanResult(
            eventId = bundle.sortedEvents.last().id,
            scanResult = FaceScanResult(FaceScanStatus.SCANNED, faceFound = true, faceCount = 1, bestScore = 0.99f),
            preferFacesForCover = true
        )
        val after = repository.getBundleWithEvents(bundle.bundle.id)!!
        assertEquals(firstEvent.id, after.bundle.bestEventId)
        assertTrue(after.bundle.isManualCover)
    }

    @Test
    fun `recordLiveNotification preserves every picture when same alert sends updated image`() = runBlocking {
        val rule = repository.getRule("rule_eufy")!!
        val img1 = createTempImageFile("same_alert_1.jpg")
        val img2 = createTempImageFile("same_alert_2.jpg")

        val cap1 = repository.recordLiveNotification(
            rule = rule,
            title = "Doorbell",
            caption = "Person detected",
            imageRef = img1,
            postedAtMillis = 10_000L,
            sourceKey = "0|com.oceanwing.battery.cam|101|null|1000",
            searchText = "Doorbell Person detected",
            preferFacesForCover = true
        )
        val cap2 = repository.recordLiveNotification(
            rule = rule,
            title = "Doorbell",
            caption = "Person detected",
            imageRef = img2,
            postedAtMillis = 12_000L,
            sourceKey = "0|com.oceanwing.battery.cam|101|null|1000",
            searchText = "Doorbell Person detected",
            preferFacesForCover = true
        )

        val stored = repository.getBundleWithEvents(cap1.bundle.bundle.id)!!
        assertEquals(2, stored.events.size)
        val refs = stored.events.map { it.imageRef }.toSet()
        assertTrue("Expected first image preserved", img1 in refs)
        assertTrue("Expected updated image preserved", img2 in refs)
        assertTrue(File(Uri.parse(img1).path!!).exists())
        assertTrue(File(Uri.parse(img2).path!!).exists())
        assertTrue(cap2.isUpdate)
    }

    // --- 4. Async scan & silent active-only notification updates ---

    @Test
    fun `async scan updates active notification silently never reposts removed and keeps cover on failure`() = runBlocking {
        val rule = repository.getRule("rule_eufy")!!
        val img1 = createTempImageFile("async_1.jpg")
        val img2 = createTempImageFile("async_2.jpg")

        val cap1 = repository.recordLiveNotification(
            rule = rule, title = "Doorbell", caption = "Person", imageRef = img1,
            postedAtMillis = 1_000L, sourceKey = "src_1", searchText = "Doorbell Person",
            preferFacesForCover = true
        )
        val cap2 = repository.recordLiveNotification(
            rule = rule, title = "Doorbell", caption = "Person", imageRef = img2,
            postedAtMillis = 2_000L, sourceKey = "src_2", searchText = "Doorbell Person",
            preferFacesForCover = true
        )
        val publisher = LocalNotificationPublisher(context)
        val listener = Robolectric.buildService(AlertFoldNotificationListener::class.java).create().get()

        // Mark img1 as having a higher face score than img2.
        FaceDetectorProvider.engine = object : FaceDetectorEngine {
            override suspend fun scanImageRef(context: Context, imageRef: String): FaceScanResult =
                when (imageRef) {
                    img1 -> FaceScanResult(FaceScanStatus.SCANNED, faceFound = true, faceCount = 1, bestScore = 0.88f)
                    img2 -> FaceScanResult(FaceScanStatus.SCANNED, faceFound = true, faceCount = 1, bestScore = 0.30f)
                    else -> FaceScanResult.failed("boom")
                }
        }

        // Case A: Notification is NOT showing -> must NOT repost.
        notifManager.cancelAll()
        val updatedWhenRemoved = listener.scanAndUpdateCoverAsync(cap1.eventId, img1)
        assertFalse(updatedWhenRemoved)
        assertEquals(0, notifManager.activeNotifications.size)

        // Case B: Notification IS showing and a new picture scores strictly higher -> updates cover silently.
        FaceDetectorProvider.engine = object : FaceDetectorEngine {
            override suspend fun scanImageRef(context: Context, imageRef: String): FaceScanResult =
                when (imageRef) {
                    img2 -> FaceScanResult(FaceScanStatus.SCANNED, faceFound = true, faceCount = 1, bestScore = 0.95f)
                    else -> FaceScanResult.failed("boom")
                }
        }
        assertTrue(publisher.publishBundleNotification(cap2.bundle))
        val notifId = LocalNotificationPublisher.safeNotificationId(cap2.bundle.bundle.notificationId)
        assertTrue(notifManager.activeNotifications.any { it.id == notifId })

        val updatedWhenActive = listener.scanAndUpdateCoverAsync(cap2.eventId, img2)
        // img2 has 0.95 vs img1 0.88 so cover switches to cap2.eventId silently.
        assertTrue(updatedWhenActive)
        val afterActive = repository.getBundleWithEvents(cap1.bundle.bundle.id)!!
        assertEquals(cap2.eventId, afterActive.bundle.bestEventId)

        // Case C: Detector throws -> keeps current cover unchanged.
        FaceDetectorProvider.engine = object : FaceDetectorEngine {
            override suspend fun scanImageRef(context: Context, imageRef: String): FaceScanResult {
                throw IllegalStateException("Detector crashed")
            }
        }
        val afterFailure = listener.scanAndUpdateCoverAsync(cap1.eventId, img1)
        assertFalse(afterFailure)
        assertEquals(cap2.eventId, repository.getBundleWithEvents(cap1.bundle.bundle.id)!!.bundle.bestEventId)
    }

    // --- 5. Preferences default & backup round-trip ---

    @Test
    fun `preferFacesForCover defaults to true persists toggle and round trips in backup`() = runBlocking {
        val freshPrefs = UserPreferences()
        assertTrue(freshPrefs.preferFacesForCover)

        prefsRepository.setPreferFacesForCover(false)
        assertFalse(prefsRepository.preferences.first().preferFacesForCover)

        val falsePayload = AppBackupPayload(
            devices = CameraPriorityMatcher.defaultEntities(),
            preferences = UserPreferences(preferFacesForCover = false)
        )
        val encoded = DeviceBackupManager.encodeBackupJson(falsePayload)
        assertFalse(DeviceBackupManager.decodeBackupJson(encoded).preferences!!.preferFacesForCover)

        val truePayload = AppBackupPayload(
            devices = CameraPriorityMatcher.defaultEntities(),
            preferences = UserPreferences(preferFacesForCover = true)
        )
        val encodedTrue = DeviceBackupManager.encodeBackupJson(truePayload)
        assertTrue(DeviceBackupManager.decodeBackupJson(encodedTrue).preferences!!.preferFacesForCover)
    }

    // --- 6. Settings UI switch ---

    @Test
    fun `settings screen shows Prefer pictures with faces switch under Appearance defaulting on`() {
        var toggledTo: Boolean? = null
        composeRule.setContent {
            EufyAlertTheme {
                SettingsScreen(
                    hasNotificationPermission = true,
                    hasNotificationAccess = true,
                    preferences = UserPreferences(preferFacesForCover = true),
                    dismissedCount = 0,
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
                    onTogglePreferFaces = { toggledTo = it },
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
        composeRule.onNodeWithTag("settings_section_header_appearance").performClick()
        composeRule.onNodeWithTag("settings_prefer_faces_switch").performScrollTo()
        composeRule.onNodeWithText("Prefer pictures with faces").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_prefer_faces_switch").assertIsOn().performClick()
        assertEquals(false, toggledTo)
    }

    // --- 7. Simulate tab & Bundles simulated badge / clear-only-simulated ---

    @Test
    fun `runCustomPhotoBurst posts simulated drawer notification and updates cover silently when faces scanned`() = runBlocking {
        prefsRepository.setPreferFacesForCover(true)
        prefsRepository.setAutoNotifyEnabled(true)
        val img1 = createTempImageFile("sim_burst_1.jpg", width = 120, height = 90)
        val img2 = createTempImageFile("sim_burst_2.jpg", width = 240, height = 180)
        val uri1 = Uri.parse(img1)
        val uri2 = Uri.parse(img2)

        val scanGate = java.util.concurrent.CountDownLatch(1)
        val targetImageRef = java.util.concurrent.atomic.AtomicReference<String?>(null)
        FaceDetectorProvider.engine = object : FaceDetectorEngine {
            override suspend fun scanImageRef(context: Context, imageRef: String): FaceScanResult {
                scanGate.await(3, java.util.concurrent.TimeUnit.SECONDS)
                return if (imageRef == targetImageRef.get()) {
                    FaceScanResult(FaceScanStatus.SCANNED, faceFound = true, faceCount = 1, bestScore = 0.91f)
                } else {
                    FaceScanResult.noFace()
                }
            }
        }

        val vm = createViewModel()
        vm.runCustomPhotoBurst(listOf(uri1 to "Doorbell", uri2 to "Doorbell"))
        waitUntil {
            notifManager.activeNotifications.isNotEmpty() &&
                repository.getAllBundlesWithEventsSnapshot().any { it.isSimulated }
        }

        val simBundle = repository.getAllBundlesWithEventsSnapshot().first { it.isSimulated }
        assertTrue("Expected simulated bundle flag", simBundle.isSimulated)
        val notifId = LocalNotificationPublisher.safeNotificationId(simBundle.bundle.notificationId)
        assertTrue("Expected drawer notification posted immediately", notifManager.activeNotifications.any { it.id == notifId })

        val ordered = simBundle.events.sortedBy { it.capturedAtMillis }
        val firstEvent = ordered[0]
        val secondEvent = ordered[1]

        // Release detector so background scan completes with second image scoring higher.
        targetImageRef.set(secondEvent.imageRef)
        scanGate.countDown()

        waitUntil {
            repository.getBundleWithEvents(simBundle.bundle.id)?.bundle?.bestEventId == secondEvent.id
        }
        val updated = repository.getBundleWithEvents(simBundle.bundle.id)!!
        assertEquals(secondEvent.id, updated.bundle.bestEventId)
        assertTrue(notifManager.activeNotifications.any { it.id == notifId })
        assertEquals(firstEvent.id, updated.events.minByOrNull { it.capturedAtMillis }!!.id)
    }

    @Test
    fun `scanEventsAndUpdateCoverSilently updates active notification only and never reposts removed`() = runBlocking {
        val rule = repository.getRule("rule_eufy")!!
        val img1 = createTempImageFile("vm_scan_1.jpg")
        val img2 = createTempImageFile("vm_scan_2.jpg")
        val bundle = repository.createBundleFromImages(
            rule = rule,
            title = "Custom Camera Burst",
            frames = listOf(
                Triple("Doorbell", "Snapshot #1", img1),
                Triple("Doorbell", "Snapshot #2", img2)
            ),
            preferFacesForCover = true
        )
        val firstEvent = bundle.events.minByOrNull { it.capturedAtMillis }!!
        val secondEvent = bundle.events.maxByOrNull { it.capturedAtMillis }!!
        val vm = createViewModel()
        val publisher = LocalNotificationPublisher(context)

        // When notification is NOT active, cover updates in DB but notification is NOT reposted.
        notifManager.cancelAll()
        FaceDetectorProvider.engine = object : FaceDetectorEngine {
            override suspend fun scanImageRef(context: Context, imageRef: String): FaceScanResult =
                if (imageRef == firstEvent.imageRef) {
                    FaceScanResult(FaceScanStatus.SCANNED, faceFound = true, faceCount = 1, bestScore = 0.50f)
                } else {
                    FaceScanResult.noFace()
                }
        }
        vm.scanEventsAndUpdateCoverSilently(listOf(firstEvent))
        assertEquals(0, notifManager.activeNotifications.size)

        // Now post notification and scan second image with strictly higher score -> updates silently.
        assertTrue(publisher.publishBundleNotification(repository.getBundleWithEvents(bundle.bundle.id)!!))
        val notifId = LocalNotificationPublisher.safeNotificationId(bundle.bundle.notificationId)
        assertTrue(notifManager.activeNotifications.any { it.id == notifId })

        FaceDetectorProvider.engine = object : FaceDetectorEngine {
            override suspend fun scanImageRef(context: Context, imageRef: String): FaceScanResult =
                if (imageRef == secondEvent.imageRef) {
                    FaceScanResult(FaceScanStatus.SCANNED, faceFound = true, faceCount = 1, bestScore = 0.92f)
                } else {
                    FaceScanResult.noFace()
                }
        }
        val changed = vm.scanEventsAndUpdateCoverSilently(listOf(secondEvent))
        assertTrue(changed)
        assertEquals(secondEvent.id, repository.getBundleWithEvents(bundle.bundle.id)!!.bundle.bestEventId)
        assertTrue(notifManager.activeNotifications.any { it.id == notifId })
    }

    @Test
    fun `clearSimulatedBundlesOnly removes only simulated bundles and leaves real bundles intact`() = runBlocking {
        val rule = repository.getRule("rule_eufy")!!
        val realImg = createTempImageFile("real_bundle.jpg")
        val simImg = createTempImageFile("sim_bundle.jpg")

        val realCap = repository.recordLiveNotification(
            rule = rule, title = "Doorbell", caption = "Person", imageRef = realImg,
            postedAtMillis = 1_000L, sourceKey = "real_source_key_1",
            searchText = "Doorbell Person"
        )
        val simBundle = repository.createBundleFromImages(
            rule = rule,
            title = "Simulated · Doorbell",
            frames = listOf(Triple("Doorbell", "Photo #1", simImg))
        )

        val vm = createViewModel()
        vm.clearSimulatedBundlesOnly()
        waitUntil {
            repository.getBundleWithEvents(simBundle.bundle.id) == null &&
                !File(Uri.parse(simImg).path!!).exists()
        }

        assertNotNull("Real bundle must remain", repository.getBundleWithEvents(realCap.bundle.bundle.id))
        assertTrue(File(Uri.parse(realImg).path!!).exists())
        assertFalse(File(Uri.parse(simImg).path!!).exists())
    }

    @Test
    fun `simulate screen shows custom photo burst picker without face detection controls`() {
        composeRule.setContent {
            EufyAlertTheme {
                SimulateScreen(
                    rules = emptyList(),
                    cameraPriorities = CameraPriorityMatcher.defaultEntities(),
                    selectedRuleId = "rule_eufy",
                    isSimulationRunning = false,
                    onSelectRule = {},
                    onCustomBurstSubmitted = {}
                )
            }
        }
        composeRule.onNodeWithText("Custom Notification Burst").assertIsDisplayed()
        composeRule.onNodeWithText("Pick 1 or more photos via the private Android Photo Picker", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Pick 2–4 photos", substring = true).assertDoesNotExist()
        composeRule.onNodeWithTag("pick_custom_photos_button").assertIsDisplayed()
        composeRule.onNodeWithTag("simulate_compare_prefer_faces_switch").assertDoesNotExist()
        composeRule.onNodeWithText("Prefer pictures with faces").assertDoesNotExist()
    }

    @Test
    fun `bundles screen shows Simulated badge only on simulated bundle and shows Clear simulated button`() = runBlocking {
        val rule = repository.getRule("rule_eufy")!!
        val realBundle = repository.recordLiveNotification(
            rule = rule, title = "Doorbell", caption = "Person", imageRef = "",
            postedAtMillis = System.currentTimeMillis(), sourceKey = "real_key_badge",
            searchText = "Doorbell Person"
        ).bundle
        val simBundle = repository.createBundleFromImages(
            rule = rule,
            title = "Simulated · Doorbell",
            frames = listOf(Triple("Doorbell", "Photo #1", "")),
            nowMillis = System.currentTimeMillis()
        )

        var clearSimClicked = false
        composeRule.setContent {
            EufyAlertTheme {
                BundlesScreen(
                    bundles = listOf(simBundle, realBundle),
                    activeRulesCount = 1,
                    totalAlertsFolded = 2,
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
                    onClearAllBundles = {},
                    onClearSimulatedBundles = { clearSimClicked = true }
                )
            }
        }
        composeRule.onNodeWithTag("bundle_simulated_badge_${simBundle.bundle.id}", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("bundle_simulated_badge_${realBundle.bundle.id}", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("Folded Alerts").assertDoesNotExist()
        composeRule.onNodeWithText("Clutter Saved").assertDoesNotExist()
        composeRule.onNodeWithTag("header_clear_simulated_button").assertIsDisplayed().performClick()
        assertTrue(clearSimClicked)
    }

    private fun createTempImageFile(name: String, width: Int = 120, height: Int = 90): String {
        val file = File(thumbsDir, name)
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        bmp.recycle()
        return Uri.fromFile(file).toString()
    }

    private suspend fun waitUntil(timeoutMs: Long = 5_000L, condition: suspend () -> Boolean) {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            kotlinx.coroutines.delay(25L)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }
}
