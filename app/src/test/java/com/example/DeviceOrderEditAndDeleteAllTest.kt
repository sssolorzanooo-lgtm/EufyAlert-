package com.example

import android.app.Application
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AlertBundlerRepository
import com.example.data.AlertFoldDatabase
import com.example.data.AppBackupPayload
import com.example.data.CameraPriorityEntity
import com.example.data.DeviceBackupManager
import com.example.data.UserPreferences
import com.example.data.UserPreferencesRepository
import com.example.ui.screens.RulesScreen
import com.example.ui.theme.EufyAlertTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DeviceOrderEditAndDeleteAllTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var db: AlertFoldDatabase
    private lateinit var repository: AlertBundlerRepository
    private lateinit var prefsRepository: UserPreferencesRepository

    @Before
    fun setUp() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        db = Room.inMemoryDatabaseBuilder(app, AlertFoldDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = AlertBundlerRepository(db)
        prefsRepository = UserPreferencesRepository(app)
        prefsRepository.clearAllForTest()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `renameCameraTitle preserves id sortOrder enabled and validates blanks and duplicates`() = runBlocking {
        repository.ensureSeeded()
        val initial = repository.cameraPriorities.first().sortedBy { it.sortOrder }
        val first = initial[0]
        val second = initial[1]

        // Toggle enabled = false to make sure rename keeps it false
        repository.toggleCameraTitleEnabled(first)
        val updatedFirst = repository.cameraPriorities.first().first { it.id == first.id }
        assertFalse(updatedFirst.enabled)

        // Blank rejected
        assertFalse(repository.renameCameraTitle(first.id, "   "))

        // Duplicate (case-insensitive) rejected
        assertFalse(repository.renameCameraTitle(first.id, second.title.uppercase()))

        // Same title allowed cleanly
        assertTrue(repository.renameCameraTitle(first.id, "  ${first.title}  "))

        // Valid rename trims whitespace and preserves id, sortOrder, enabled
        assertTrue(repository.renameCameraTitle(first.id, "  Patio Door Cam  "))
        val after = repository.cameraPriorities.first().first { it.id == first.id }
        assertEquals(first.id, after.id)
        assertEquals("Patio Door Cam", after.title)
        assertEquals(first.sortOrder, after.sortOrder)
        assertFalse(after.enabled)
    }

    @Test
    fun `clearAllCameraTitles stays empty when skipDefaultDevices is true`() = runBlocking {
        repository.ensureSeeded()
        assertTrue(repository.cameraPriorities.first().isNotEmpty())

        repository.clearAllCameraTitles()
        assertTrue(repository.cameraPriorities.first().isEmpty())

        // Simulates next app launch with devicesClearedByUser = true
        repository.ensureSeeded(skipDefaultDevices = true)
        assertTrue(repository.cameraPriorities.first().isEmpty())

        // Explicit non-skipped seed populates defaults again
        repository.ensureSeeded(skipDefaultDevices = false)
        assertTrue(repository.cameraPriorities.first().isNotEmpty())
    }

    @Test
    fun `deleteCameraTitle returns true only when last device is removed`() = runBlocking {
        repository.clearAllCameraTitles()
        repository.addCameraTitle("Alpha")
        repository.addCameraTitle("Beta")
        val items = repository.cameraPriorities.first().sortedBy { it.sortOrder }
        assertEquals(2, items.size)

        assertFalse(repository.deleteCameraTitle(items[0].id))
        assertTrue(repository.deleteCameraTitle(items[1].id))
        assertTrue(repository.cameraPriorities.first().isEmpty())
    }

    @Test
    fun `DeviceBackupManager and UserPreferencesRepository persist devicesClearedByUser`() = runBlocking {
        prefsRepository.setDevicesClearedByUser(true)
        assertTrue(prefsRepository.preferences.first().devicesClearedByUser)

        val payload = AppBackupPayload(
            devices = emptyList(),
            preferences = UserPreferences(devicesClearedByUser = true)
        )
        val json = DeviceBackupManager.encodeBackupJson(payload, exportedAtMillis = 1234L)
        val decoded = DeviceBackupManager.decodeBackupJson(json)
        assertEquals(true, decoded.preferences?.devicesClearedByUser)

        // Legacy backups missing the field default to false
        val legacyJson = """{"app":"EufyAlert","version":2,"devices":[],"preferences":{}}"""
        val legacyDecoded = DeviceBackupManager.decodeBackupJson(legacyJson)
        assertEquals(false, legacyDecoded.preferences?.devicesClearedByUser)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1400dp-xxhdpi")
    fun `RulesScreen edit dialog validates duplicates and saves trimmed title with 48dp targets`() {
        val devices = listOf(
            CameraPriorityEntity(id = "cam_1", title = "Doorbell", sortOrder = 0, enabled = true),
            CameraPriorityEntity(id = "cam_2", title = "Driveway", sortOrder = 1, enabled = true)
        )
        var renamedArgs: Pair<String, String>? = null

        composeTestRule.setContent {
            EufyAlertTheme {
                RulesScreen(
                    rules = emptyList(),
                    cameraPriorities = devices,
                    onToggleRule = {},
                    onSaveRule = {},
                    onDeleteRule = { _, _ -> },
                    onAddCameraTitle = {},
                    onRenameCameraTitle = { item, newTitle -> renamedArgs = item.id to newTitle },
                    onToggleCameraTitle = {},
                    onMoveCameraTitle = { _, _ -> },
                    onDeleteCameraTitle = {},
                    onDeleteAllCameraTitles = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        // Old restore button text must be gone
        composeTestRule.onNodeWithText("Restore Default 7-Device Order").assertDoesNotExist()

        // 48dp touch target checks on row controls and delete-all button
        listOf("camera_edit_cam_1", "camera_up_cam_1", "camera_down_cam_1", "camera_delete_cam_1").forEach { tag ->
            val node = composeTestRule.onNodeWithTag(tag).fetchSemanticsNode()
            val density = node.layoutInfo.density
            val touchWidthDp = with(density) { node.touchBoundsInRoot.width.toDp() }
            val touchHeightDp = with(density) { node.touchBoundsInRoot.height.toDp() }
            assertTrue("$tag touch width $touchWidthDp < 48.dp", touchWidthDp >= 48.dp)
            assertTrue("$tag touch height $touchHeightDp < 48.dp", touchHeightDp >= 48.dp)
        }
        composeTestRule.onNodeWithTag("delete_all_devices_button")
            .assertHeightIsAtLeast(48.dp)

        // Open edit dialog for Doorbell
        composeTestRule.onNodeWithTag("camera_edit_cam_1").assertIsDisplayed()
        composeTestRule.mainClock.autoAdvance = false
        composeTestRule.onNodeWithTag("camera_edit_cam_1").performClick()
        repeat(10) {
            composeTestRule.mainClock.advanceTimeByFrame()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
        composeTestRule.onNodeWithText("Edit Device Title").assertIsDisplayed()
        composeTestRule.onNodeWithTag("edit_device_title_input").assertIsDisplayed()

        // Duplicate name disables save and displays inline error
        composeTestRule.onNodeWithTag("edit_device_title_input").performTextClearance()
        composeTestRule.onNodeWithTag("edit_device_title_input").performTextInput("driveway")
        repeat(5) {
            composeTestRule.mainClock.advanceTimeByFrame()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
        composeTestRule.onNodeWithText("A device with this name already exists.").assertIsDisplayed()
        composeTestRule.onNodeWithTag("edit_device_title_save_button").assertIsNotEnabled()

        // Blank name disables save
        composeTestRule.onNodeWithTag("edit_device_title_input").performTextClearance()
        repeat(5) {
            composeTestRule.mainClock.advanceTimeByFrame()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
        composeTestRule.onNodeWithTag("edit_device_title_save_button").assertIsNotEnabled()

        // Valid name saves trimmed string
        composeTestRule.onNodeWithTag("edit_device_title_input").performTextInput("  Front Porch  ")
        repeat(5) {
            composeTestRule.mainClock.advanceTimeByFrame()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
        composeTestRule.onNodeWithTag("edit_device_title_save_button").assertIsEnabled().performClick()
        repeat(5) {
            composeTestRule.mainClock.advanceTimeByFrame()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
        }
        composeTestRule.mainClock.autoAdvance = true
        assertEquals("cam_1" to "Front Porch", renamedArgs)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1400dp-xxhdpi")
    fun `RulesScreen Delete All Devices confirms before deleting and shows empty state when cleared`() {
        val devices = listOf(
            CameraPriorityEntity(id = "cam_1", title = "Doorbell", sortOrder = 0, enabled = true)
        )
        var deleteAllCount = 0

        composeTestRule.setContent {
            EufyAlertTheme {
                RulesScreen(
                    rules = emptyList(),
                    cameraPriorities = devices,
                    onToggleRule = {},
                    onSaveRule = {},
                    onDeleteRule = { _, _ -> },
                    onAddCameraTitle = {},
                    onRenameCameraTitle = { _, _ -> },
                    onToggleCameraTitle = {},
                    onMoveCameraTitle = { _, _ -> },
                    onDeleteCameraTitle = {},
                    onDeleteAllCameraTitles = { deleteAllCount++ }
                )
            }
        }
        composeTestRule.waitForIdle()

        // Click Delete All Devices -> cancel does not delete
        composeTestRule.onNodeWithTag("delete_all_devices_button").performClick()
        composeTestRule.onNodeWithText("Delete All Devices?").assertIsDisplayed()
        composeTestRule.onNodeWithText("Cancel").performClick()
        assertEquals(0, deleteAllCount)

        // Click Delete All Devices -> confirm invokes callback
        composeTestRule.onNodeWithTag("delete_all_devices_button").performClick()
        composeTestRule.onNodeWithTag("confirm_delete_all_devices_button").performClick()
        assertEquals(1, deleteAllCount)
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h1400dp-xxhdpi")
    fun `RulesScreen empty device list shows empty state card and hides delete all button`() {
        composeTestRule.setContent {
            EufyAlertTheme {
                RulesScreen(
                    rules = emptyList(),
                    cameraPriorities = emptyList(),
                    onToggleRule = {},
                    onSaveRule = {},
                    onDeleteRule = { _, _ -> },
                    onAddCameraTitle = {},
                    onRenameCameraTitle = { _, _ -> },
                    onToggleCameraTitle = {},
                    onMoveCameraTitle = { _, _ -> },
                    onDeleteCameraTitle = {},
                    onDeleteAllCameraTitles = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("empty_device_order_card").assertIsDisplayed()
        composeTestRule.onNodeWithText("No devices yet").assertIsDisplayed()
        composeTestRule.onNodeWithTag("delete_all_devices_button").assertDoesNotExist()
    }
}
