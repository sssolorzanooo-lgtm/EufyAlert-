package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AlertBundleEntity
import com.example.data.AlertBundlerRepository
import com.example.data.AlertFoldDatabase
import com.example.data.AppBackupPayload
import com.example.data.AppIconKey
import com.example.data.AppRuleEntity
import com.example.data.BundleStatus
import com.example.data.CameraEventEntity
import com.example.data.CameraPriorityEntity
import com.example.data.DeviceBackupManager
import com.example.data.ThumbnailPriority
import com.example.data.UserPreferences
import com.example.ui.components.formatExactTime
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TimeAndSettingsBackupTest {

    private lateinit var context: Context
    private lateinit var database: AlertFoldDatabase
    private lateinit var repository: AlertBundlerRepository
    private lateinit var originalLocale: Locale

    @Before
    fun setUp() {
        originalLocale = Locale.getDefault()
        Locale.setDefault(Locale.US)
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AlertFoldDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = AlertBundlerRepository(database)
    }

    @After
    fun tearDown() {
        database.close()
        Locale.setDefault(originalLocale)
    }

    @Test
    fun `formatExactTime formats morning and evening times in 12 hour format`() {
        val morning = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 23, 9, 5, 12)
        }.timeInMillis
        val evening = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 23, 16, 45, 52)
        }.timeInMillis
        val midnight = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 23, 0, 15, 0)
        }.timeInMillis

        assertEquals("9:05 AM", formatExactTime(morning))
        assertEquals("4:45 PM", formatExactTime(evening))
        assertEquals("12:15 AM", formatExactTime(midnight))
    }

    @Test
    fun `formatBackupFileName uses eufyalert-backup timestamp format`() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.DECEMBER, 23, 16, 45, 52)
        }
        assertEquals(
            "eufyalert-backup-20261223-164552.json",
            DeviceBackupManager.formatBackupFileName(cal.timeInMillis)
        )
    }

    @Test
    fun `selectLatestBackupName prefers newest timestamped file then falls back to legacy`() {
        val picked = DeviceBackupManager.selectLatestBackupName(
            listOf(
                "devices_backup.json",
                "eufyalert-backup-20261220-080000.json",
                "eufyalert-backup-20261223-164552.json",
                "eufyalert-backup-20261223-090000.json",
                "unrelated.json"
            )
        )
        assertEquals("eufyalert-backup-20261223-164552.json", picked)

        val fallback = DeviceBackupManager.selectLatestBackupName(
            listOf("devices_backup.json", "unrelated.json")
        )
        assertEquals("devices_backup.json", fallback)
    }

    @Test
    fun `encodeBackupJson omits bundles events and thumbnails while keeping settings`() {
        val payload = AppBackupPayload(
            devices = listOf(CameraPriorityEntity(id = "d1", title = "Walkway", sortOrder = 0, enabled = true)),
            rules = listOf(
                AppRuleEntity(
                    id = "rule_eufy",
                    appName = "Eufy Security",
                    packageName = "com.oceanwing.battery.cam",
                    iconKey = AppIconKey.EUFY,
                    accentHex = 0xFF14C8F8,
                    enabled = true,
                    windowSeconds = 45,
                    minEventsToBundle = 2,
                    thumbnailPriority = ThumbnailPriority.PRIORITY_ORDER,
                    autoNotify = true,
                    showFullCollapsedImage = false
                )
            ),
            bundles = listOf(
                AlertBundleEntity(
                    id = "b1",
                    ruleId = "rule_eufy",
                    appName = "Eufy Security",
                    packageName = "com.oceanwing.battery.cam",
                    title = "Walkway",
                    movementSummary = "",
                    selectionRationale = "",
                    status = BundleStatus.READY,
                    startedAtMillis = 1000L,
                    updatedAtMillis = 2000L,
                    notificationId = 1001
                )
            ),
            events = listOf(
                CameraEventEntity(
                    id = "e1",
                    bundleId = "b1",
                    cameraZone = "Walkway",
                    caption = "Motion",
                    imageRef = "file:///thumbs/a.jpg",
                    capturedAtMillis = 1500L
                )
            ),
            preferences = UserPreferences(compactGridLargeBundles = true),
            thumbnailsBase64 = mapOf("a.jpg" to "ZmFrZQ==")
        )

        val encoded = DeviceBackupManager.encodeBackupJson(payload, exportedAtMillis = 12345L)
        val root = JSONObject(encoded)

        assertFalse(root.has("bundles"))
        assertFalse(root.has("events"))
        assertFalse(root.has("thumbnails"))
        assertTrue(root.has("devices"))
        assertTrue(root.has("rules"))
        assertTrue(root.has("preferences"))
        assertTrue(root.getJSONObject("preferences").getBoolean("compactGridLargeBundles"))
        assertFalse(root.getJSONArray("rules").getJSONObject(0).getBoolean("showFullCollapsedImage"))
    }

    @Test
    fun `decodeBackupJson ignores legacy bundles events and thumbnails`() {
        val legacyJson = """
            {
              "app": "EufyAlert",
              "version": 2,
              "devices": [{"id": "d1", "title": "Doorbell", "sortOrder": 0, "enabled": true}],
              "rules": [{"id": "r1", "appName": "Eufy Security", "packageName": "com.oceanwing.battery.cam", "enabled": true, "windowSeconds": 30, "minEventsToBundle": 2}],
              "bundles": [{"id": "b1", "ruleId": "r1", "title": "Old Bundle", "status": "READY"}],
              "events": [{"id": "e1", "bundleId": "b1", "cameraZone": "Doorbell", "caption": "Old Event"}],
              "thumbnails": {"old.jpg": "ZmFrZQ=="},
              "preferences": {"defaultWindowSeconds": 45, "compactGridLargeBundles": true, "hasCompletedInitialSetup": true}
            }
        """.trimIndent()

        val decoded = DeviceBackupManager.decodeBackupJson(legacyJson)

        assertEquals(1, decoded.devices.size)
        assertEquals("Doorbell", decoded.devices[0].title)
        assertEquals(1, decoded.rules?.size)
        assertEquals(true, decoded.rules?.first()?.showFullCollapsedImage)
        assertNull(decoded.bundles)
        assertNull(decoded.events)
        assertTrue(decoded.thumbnailsBase64.isEmpty())
        assertEquals(45, decoded.preferences?.defaultWindowSeconds)
        assertEquals(true, decoded.preferences?.compactGridLargeBundles)
        assertEquals(true, decoded.preferences?.hasCompletedInitialSetup)
        assertTrue(decoded.isFullBackup)
    }

    @Test
    fun `createBackupSnapshot omits bundles and settings-only restore keeps existing bundles`() = runBlocking {
        repository.ensureSeeded()
        val rule = repository.getRule("rule_eufy")!!
        val created = repository.createBundleFromImages(
            rule = rule,
            title = "Keep Me",
            frames = listOf(Triple("Walkway", "Motion", ""))
        )

        val snapshot = repository.createBackupSnapshot(UserPreferences())
        assertNull(snapshot.bundles)
        assertNull(snapshot.events)

        val cancelledIds = repository.restoreFullBackup(
            AppBackupPayload(
                devices = emptyList(),
                rules = listOf(rule.copy(windowSeconds = 90)),
                bundles = null,
                events = null,
                preferences = UserPreferences(defaultWindowSeconds = 90)
            )
        )

        assertTrue(cancelledIds.isEmpty())
        assertEquals(created.bundle.title, repository.getBundleWithEvents(created.bundle.id)?.bundle?.title)
        assertEquals(90, repository.getRule("rule_eufy")?.windowSeconds)
    }

    @Test
    fun `bundles header subtitle matches requested wording`() {
        assertEquals(
            "Bundles camera alerts together.",
            context.getString(R.string.bundles_header_subtitle)
        )
    }
}
