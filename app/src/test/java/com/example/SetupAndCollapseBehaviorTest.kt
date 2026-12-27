package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AlertBundleEntity
import com.example.data.AlertBundlerRepository
import com.example.data.AlertFoldDatabase
import com.example.data.AppBackupPayload
import com.example.data.BundleStatus
import com.example.data.UserPreferencesRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SetupAndCollapseBehaviorTest {

    private lateinit var context: Context
    private lateinit var database: AlertFoldDatabase
    private lateinit var repository: AlertBundlerRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AlertFoldDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = AlertBundlerRepository(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `hasCompletedInitialSetup defaults to false and persists across reopen`() = runBlocking {
        val repo = UserPreferencesRepository(context)
        assertFalse(repo.preferences.first().hasCompletedInitialSetup)

        repo.setHasCompletedInitialSetup(true)
        assertTrue(UserPreferencesRepository(context).preferences.first().hasCompletedInitialSetup)
    }

    @Test
    fun `new bundles start collapsed and collapseAllBundles collapses expanded ones`() = runBlocking {
        repository.ensureSeeded()
        val rule = repository.getRule("rule_eufy")!!
        val created = repository.createBundleFromImages(
            rule = rule,
            title = "Test Burst",
            frames = listOf(
                Triple("Walkway", "Motion 1", ""),
                Triple("Doorbell", "Motion 2", "")
            )
        )
        assertFalse("Newly created bundle must start collapsed", created.bundle.isExpanded)

        repository.setExpanded(created.bundle.id, true)
        assertTrue(repository.getBundleWithEvents(created.bundle.id)!!.bundle.isExpanded)

        repository.collapseAllBundles()
        assertFalse(repository.getBundleWithEvents(created.bundle.id)!!.bundle.isExpanded)
    }

    @Test
    fun `restoreFullBackup forces restored bundles to collapsed state`() = runBlocking {
        val expandedBundle = AlertBundleEntity(
            id = "bundle_restored",
            ruleId = "rule_eufy",
            appName = "Eufy Security",
            packageName = "com.oceanwing.battery.cam",
            title = "Walkway",
            movementSummary = "Summary",
            selectionRationale = "Rationale",
            status = BundleStatus.READY,
            startedAtMillis = 1_000L,
            updatedAtMillis = 2_000L,
            isExpanded = true,
            notificationId = 7001
        )
        repository.restoreFullBackup(AppBackupPayload(bundles = listOf(expandedBundle), events = emptyList()))

        val loaded = repository.getBundleWithEvents("bundle_restored")
        assertEquals(false, loaded?.bundle?.isExpanded)
    }
}
