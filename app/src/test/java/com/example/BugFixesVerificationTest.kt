package com.example

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AlertBundlerRepository
import com.example.data.AlertFoldDatabase
import com.example.data.BundleStatus
import com.example.data.CameraEventEntity
import com.example.data.CameraPriorityEntity
import com.example.data.CameraPriorityMatcher
import com.example.notifications.CaptureLifecycleState
import com.example.notifications.CapturePhase
import com.example.notifications.EventActionVault
import com.example.notifications.PendingCaptureCoordinator
import com.example.notifications.buildDismissTargets
import com.example.notifications.shouldDismissActiveNotification
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BugFixesVerificationTest {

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
        EventActionVault.pruneTo(emptySet(), emptySet())
    }

    // --- Bug 1: Safe dismissal + max postTime on same-alert update + Room MIGRATION_8_9 ---

    @Test
    fun `bug1 shouldDismissActiveNotification cancels only on exact positive postTime match`() {
        // Exact match with no pending capture -> safe to cancel
        assertTrue(
            shouldDismissActiveNotification(
                activePostTime = 1_000L,
                capturedPostTime = 1_000L,
                hasPendingCaptureForKey = false
            )
        )
        // Reused key with newer alarm/siren/smoke postTime -> MUST NOT cancel
        assertFalse(
            shouldDismissActiveNotification(
                activePostTime = 2_000L,
                capturedPostTime = 1_000L,
                hasPendingCaptureForKey = false
            )
        )
        // Missing active notification or unknown postTimes -> MUST NOT cancel
        assertFalse(shouldDismissActiveNotification(null, 1_000L, false))
        assertFalse(shouldDismissActiveNotification(0L, 1_000L, false))
        assertFalse(shouldDismissActiveNotification(1_000L, 0L, false))
        // Pending capture on the same key -> MUST NOT cancel
        assertFalse(shouldDismissActiveNotification(1_000L, 1_000L, true))
    }

    @Test
    fun `bug1 buildDismissTargets keeps max postTime per non-blank sourceKey`() {
        val targets = buildDismissTargets(
            listOf(
                CameraEventEntity("e1", "b1", "Doorbell", "A", "", 100L, sourceKey = "k1", lastPostTimeMillis = 1_500L),
                CameraEventEntity("e2", "b1", "Doorbell", "B", "", 200L, sourceKey = "k1", lastPostTimeMillis = 2_500L),
                CameraEventEntity("e3", "b1", "Doorbell", "C", "", 300L, sourceKey = "k1", lastPostTimeMillis = 1_800L),
                CameraEventEntity("e4", "b1", "Patio", "D", "", 400L, sourceKey = "", lastPostTimeMillis = 9_999L),
                CameraEventEntity("e5", "b1", "Walkway", "E", "", 500L, sourceKey = "k2", lastPostTimeMillis = 0L)
            )
        )
        assertEquals(mapOf("k1" to 2_500L, "k2" to 0L), targets)
    }

    @Test
    fun `bug1 same-alert update keeps larger lastPostTimeMillis and preserves capturedAtMillis`() = runBlocking {
        repository.ensureSeeded()
        val rule = repository.getRule("rule_eufy")!!
        val initialTime = System.currentTimeMillis() - 1_000L

        val first = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|100",
            title = "Doorbell",
            caption = "Someone spotted",
            searchText = "Doorbell Someone spotted",
            imageRef = "",
            postedAtMillis = initialTime,
            sameAlertWindowMs = 10_000L,
            lastPostTimeMillis = 5_000L
        )

        // Newer update on the same alert advances lastPostTimeMillis to 7_000L
        val newerUpdate = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|100",
            title = "Doorbell",
            caption = "Someone spotted",
            searchText = "Doorbell Someone spotted",
            imageRef = "file:///thumb.jpg",
            postedAtMillis = initialTime + 500L,
            sameAlertWindowMs = 10_000L,
            lastPostTimeMillis = 7_000L
        )
        assertTrue(newerUpdate.isUpdate)
        assertEquals(first.eventId, newerUpdate.eventId)

        // Slower, older update (6_000L < 7_000L) must NOT overwrite lastPostTimeMillis back to 6_000L
        val olderUpdate = repository.recordLiveNotification(
            rule = rule,
            sourceKey = "eufy|100",
            title = "Doorbell",
            caption = "Someone spotted",
            searchText = "Doorbell Someone spotted",
            imageRef = "",
            postedAtMillis = initialTime + 200L,
            sameAlertWindowMs = 10_000L,
            lastPostTimeMillis = 6_000L
        )
        assertTrue(olderUpdate.isUpdate)

        val storedEvent = repository.getBundleWithEvents(first.bundle.bundle.id)!!.events.single()
        assertEquals(7_000L, storedEvent.lastPostTimeMillis)
        assertEquals(initialTime, storedEvent.capturedAtMillis)
    }

    @Test
    fun `bug1 MIGRATION_8_9 preserves existing data and defaults lastPostTimeMillis to 0`() = runBlocking {
        val dbFile = File(context.cacheDir, "migration_8_9_test.db")
        if (dbFile.exists()) dbFile.delete()
        File(dbFile.path + "-wal").delete()
        File(dbFile.path + "-shm").delete()

        // Create a real version-8 SQLite database matching the exact v8 schema (exportSchema = false).
        val rawDb = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            rawDb.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `camera_priorities` (
                    `id` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `sortOrder` INTEGER NOT NULL,
                    `enabled` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            rawDb.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `app_rules` (
                    `id` TEXT NOT NULL,
                    `appName` TEXT NOT NULL,
                    `packageName` TEXT NOT NULL,
                    `iconKey` TEXT NOT NULL,
                    `accentHex` INTEGER NOT NULL,
                    `enabled` INTEGER NOT NULL,
                    `windowSeconds` INTEGER NOT NULL,
                    `minEventsToBundle` INTEGER NOT NULL,
                    `thumbnailPriority` TEXT NOT NULL,
                    `autoNotify` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            rawDb.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `alert_bundles` (
                    `id` TEXT NOT NULL,
                    `ruleId` TEXT NOT NULL,
                    `appName` TEXT NOT NULL,
                    `packageName` TEXT NOT NULL,
                    `iconKey` TEXT NOT NULL,
                    `accentHex` INTEGER NOT NULL,
                    `title` TEXT NOT NULL,
                    `movementSummary` TEXT NOT NULL,
                    `selectionRationale` TEXT NOT NULL,
                    `status` TEXT NOT NULL,
                    `windowSeconds` INTEGER NOT NULL,
                    `windowEndsAtMillis` INTEGER NOT NULL,
                    `startedAtMillis` INTEGER NOT NULL,
                    `updatedAtMillis` INTEGER NOT NULL,
                    `bestEventId` TEXT,
                    `isManualCover` INTEGER NOT NULL,
                    `isExpanded` INTEGER NOT NULL,
                    `isShadeExpanded` INTEGER NOT NULL,
                    `notificationId` INTEGER NOT NULL,
                    `extendUntilMillis` INTEGER NOT NULL,
                    PRIMARY KEY(`id`)
                )
                """.trimIndent()
            )
            rawDb.execSQL("CREATE INDEX IF NOT EXISTS `index_alert_bundles_ruleId` ON `alert_bundles` (`ruleId`)")
            rawDb.execSQL("CREATE INDEX IF NOT EXISTS `index_alert_bundles_status` ON `alert_bundles` (`status`)")
            rawDb.execSQL("CREATE INDEX IF NOT EXISTS `index_alert_bundles_updatedAtMillis` ON `alert_bundles` (`updatedAtMillis`)")
            rawDb.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `camera_events` (
                    `id` TEXT NOT NULL,
                    `bundleId` TEXT NOT NULL,
                    `cameraZone` TEXT NOT NULL,
                    `caption` TEXT NOT NULL,
                    `imageRef` TEXT NOT NULL,
                    `capturedAtMillis` INTEGER NOT NULL,
                    `priorityRank` INTEGER NOT NULL,
                    `matchLabel` TEXT NOT NULL,
                    `sourceKey` TEXT NOT NULL,
                    `searchText` TEXT NOT NULL,
                    `waveNumber` INTEGER NOT NULL,
                    PRIMARY KEY(`id`),
                    FOREIGN KEY(`bundleId`) REFERENCES `alert_bundles`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent()
            )
            rawDb.execSQL("CREATE INDEX IF NOT EXISTS `index_camera_events_bundleId` ON `camera_events` (`bundleId`)")
            rawDb.execSQL("CREATE INDEX IF NOT EXISTS `index_camera_events_capturedAtMillis` ON `camera_events` (`capturedAtMillis`)")

            rawDb.execSQL(
                """
                INSERT INTO `alert_bundles` VALUES (
                    'b_legacy', 'rule_eufy', 'Eufy Security', 'com.oceanwing.battery.cam', 'EUFY',
                    4279552248, 'Doorbell', 'Summary', 'Rationale', 'READY', 60, 0,
                    1000, 2000, 'ev_legacy', 0, 0, 0, 4444, 0
                )
                """.trimIndent()
            )
            rawDb.execSQL(
                """
                INSERT INTO `camera_events` VALUES (
                    'ev_legacy', 'b_legacy', 'Doorbell', 'Motion', '', 1500, 1, 'Doorbell',
                    'eufy|legacy', 'Doorbell Motion', 0
                )
                """.trimIndent()
            )
            rawDb.version = 8
        } finally {
            rawDb.close()
        }

        // Reopen with Room v11 + MIGRATION_8_9 + MIGRATION_9_10 + MIGRATION_10_11 — Room validates the entire migrated schema.
        val migratedDb = Room.databaseBuilder(context, AlertFoldDatabase::class.java, dbFile.absolutePath)
            .addMigrations(
                AlertFoldDatabase.MIGRATION_7_8,
                AlertFoldDatabase.MIGRATION_8_9,
                AlertFoldDatabase.MIGRATION_9_10,
                AlertFoldDatabase.MIGRATION_10_11,
                AlertFoldDatabase.MIGRATION_11_12,
                AlertFoldDatabase.MIGRATION_12_13
            )
            .allowMainThreadQueries()
            .build()
        try {
            val loaded = migratedDb.alertBundleDao().getBundleWithEvents("b_legacy")
            assertNotNull("Legacy bundle must survive migration", loaded)
            assertEquals(1, loaded!!.events.size)
            assertEquals("ev_legacy", loaded.events[0].id)
            assertEquals(0L, loaded.events[0].lastPostTimeMillis)

            // Confirm new writes store lastPostTimeMillis properly after migration.
            migratedDb.cameraEventDao().insertEvent(
                CameraEventEntity(
                    id = "ev_new",
                    bundleId = "b_legacy",
                    cameraZone = "Walkway",
                    caption = "Human spotted",
                    imageRef = "",
                    capturedAtMillis = 2_500L,
                    sourceKey = "eufy|new",
                    lastPostTimeMillis = 99_123L
                )
            )
            val afterInsert = migratedDb.alertBundleDao().getBundleWithEvents("b_legacy")!!
            assertEquals(2, afterInsert.events.size)
            assertEquals(99_123L, afterInsert.events.first { it.id == "ev_new" }.lastPostTimeMillis)
        } finally {
            migratedDb.close()
            dbFile.delete()
            File(dbFile.path + "-wal").delete()
            File(dbFile.path + "-shm").delete()
        }
    }

    // --- Bug 2: rerankAllActiveBundles keeps COLLECTING status ---

    @Test
    fun `bug2 rerankAllActiveBundles keeps COLLECTING bundles in COLLECTING status`() = runBlocking {
        repository.ensureSeeded()
        val rule = repository.getRule("rule_eufy")!!
        val collecting = repository.addEventToBundleWindow(
            rule = rule,
            titleHint = "Patio",
            cameraZone = "Patio",
            caption = "Motion",
            imageRef = ""
        )
        assertEquals(BundleStatus.COLLECTING, collecting.bundle.status)

        repository.rerankAllActiveBundles()

        val afterRerank = repository.getBundleWithEvents(collecting.bundle.id)!!
        assertEquals(BundleStatus.COLLECTING, afterRerank.bundle.status)
    }

    // --- Bug 3: Atomic SETTLING -> COMMITTING, abandon on remove/supersede, uncancelled displaced saves ---

    @Test
    fun `bug3 CaptureLifecycleState transition from SETTLING is atomic`() {
        val state = CaptureLifecycleState()
        val start = CountDownLatch(1)
        val wins = AtomicInteger(0)
        val t1 = Thread {
            start.await()
            if (state.tryCancelSettle()) wins.incrementAndGet()
        }
        val t2 = Thread {
            start.await()
            if (state.tryBeginCommit()) wins.incrementAndGet()
        }
        t1.start()
        t2.start()
        start.countDown()
        t1.join()
        t2.join()
        assertEquals("Exactly one of cancel or commit may succeed", 1, wins.get())
    }

    @Test
    fun `bug3 removal during settling abandons capture and never saves`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val saved = Collections.synchronizedList(mutableListOf<String>())
            val enteredWait = CompletableDeferred<Unit>()
            val coordinator = PendingCaptureCoordinator<String>(
                scope = scope,
                isSameAlert = { _, _ -> false },
                mergeSameAlert = { _, inc -> inc },
                prepareAndWait = {
                    enteredWait.complete(Unit)
                    delay(5_000L)
                    true
                },
                commitSlot = { payload, _ -> saved.add(payload) },
                commitDisplaced = { payload -> saved.add(payload) }
            )

            coordinator.submit("k1", "alert1", nowMillis = 100L)
            withTimeout(2_000L) { enteredWait.await() }

            val cancelled = coordinator.cancelIfSettling("k1")
            assertTrue(cancelled)
            delay(150L)
            assertTrue("Removed capture must never be saved", saved.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `bug3 same-alert supersede during settling saves only merged alert once`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val saved = Collections.synchronizedList(mutableListOf<String>())
            val firstWaiting = CompletableDeferred<Unit>()
            val allDone = CompletableDeferred<Unit>()
            val coordinator = PendingCaptureCoordinator<String>(
                scope = scope,
                isSameAlert = { _, _ -> true },
                mergeSameAlert = { prev, inc -> "${prev.payload}+$inc" },
                prepareAndWait = { slot ->
                    if (slot.payload == "a1") {
                        firstWaiting.complete(Unit)
                        delay(5_000L)
                    }
                    true
                },
                commitSlot = { payload, _ ->
                    saved.add(payload)
                    allDone.complete(Unit)
                },
                commitDisplaced = { payload -> saved.add("DISPLACED:$payload") }
            )

            coordinator.submit("k1", "a1", nowMillis = 100L)
            withTimeout(2_000L) { firstWaiting.await() }
            coordinator.submit("k1", "a2", nowMillis = 200L)

            withTimeout(2_000L) { allDone.await() }
            delay(100L)
            assertEquals(listOf("a1+a2"), saved.toList())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `bug3 third notification during displaced save cannot cancel displaced alert and saves each once`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val saved = Collections.synchronizedList(mutableListOf<String>())
            val alert1Waiting = CompletableDeferred<Unit>()
            val alert2Waiting = CompletableDeferred<Unit>()
            val alert1SaveStarted = CompletableDeferred<Unit>()
            val releaseAlert1Save = CompletableDeferred<Unit>()
            val allThreeSaved = CompletableDeferred<Unit>()

            fun recordSaved(item: String) {
                saved.add(item)
                if (saved.size >= 3) allThreeSaved.complete(Unit)
            }

            val coordinator = PendingCaptureCoordinator<String>(
                scope = scope,
                isSameAlert = { _, _ -> false },
                mergeSameAlert = { _, inc -> inc },
                prepareAndWait = { slot ->
                    when (slot.payload) {
                        "alert1" -> {
                            alert1Waiting.complete(Unit)
                            delay(5_000L)
                        }
                        "alert2" -> {
                            alert2Waiting.complete(Unit)
                            delay(5_000L)
                        }
                        "alert3" -> {
                            // Resolves right away so alert3 commits immediately.
                        }
                    }
                    true
                },
                commitSlot = { payload, _ ->
                    recordSaved(payload)
                },
                commitDisplaced = { payload ->
                    if (payload == "alert1") {
                        alert1SaveStarted.complete(Unit)
                        releaseAlert1Save.await()
                    }
                    recordSaved(payload)
                }
            )

            // 1. Alert 1 enters SETTLING.
            coordinator.submit("k1", "alert1", nowMillis = 100L)
            withTimeout(2_000L) { alert1Waiting.await() }

            // 2. Alert 2 (distinct) displaces Alert 1 -> Alert 1 begins saving in independent job.
            coordinator.submit("k1", "alert2", nowMillis = 200L)
            withTimeout(2_000L) { alert1SaveStarted.await() }
            withTimeout(2_000L) { alert2Waiting.await() }

            // 3. Alert 3 arrives WHILE Alert 1 is actively saving (and displaces Alert 2).
            coordinator.submit("k1", "alert3", nowMillis = 300L)
            delay(100L)

            // Release Alert 1's save; verify it was NOT cancelled and all 3 save exactly once.
            releaseAlert1Save.complete(Unit)
            withTimeout(2_000L) { allThreeSaved.await() }
            delay(100L)

            assertEquals(3, saved.size)
            assertEquals(setOf("alert1", "alert2", "alert3"), saved.toSet())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `bug3 notification arriving during COMMITTING does not cancel commit or duplicate it`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val saved = Collections.synchronizedList(mutableListOf<String>())
            val commitStarted = CompletableDeferred<Unit>()
            val releaseCommit = CompletableDeferred<Unit>()
            val bothSaved = CompletableDeferred<Unit>()

            val coordinator = PendingCaptureCoordinator<String>(
                scope = scope,
                isSameAlert = { _, _ -> false },
                mergeSameAlert = { _, inc -> inc },
                prepareAndWait = { true },
                commitSlot = { payload, _ ->
                    if (payload == "alert1") {
                        commitStarted.complete(Unit)
                        releaseCommit.await()
                    }
                    saved.add(payload)
                    if (saved.size >= 2) bothSaved.complete(Unit)
                },
                commitDisplaced = { payload -> saved.add("DUP:$payload") }
            )

            val slot1 = coordinator.submit("k1", "alert1", nowMillis = 100L)
            withTimeout(2_000L) { commitStarted.await() }
            assertEquals(CapturePhase.COMMITTING, slot1.state.phase)

            // Arrives while alert1 is COMMITTING: must NOT cancel or re-flush alert1.
            assertFalse(coordinator.cancelIfSettling("k1"))
            coordinator.submit("k1", "alert2", nowMillis = 200L)
            releaseCommit.complete(Unit)

            withTimeout(2_000L) { bothSaved.await() }
            delay(100L)
            assertEquals(setOf("alert1", "alert2"), saved.toSet())
            assertEquals(2, saved.size)
        } finally {
            scope.cancel()
        }
    }

    // --- Bug 4: Whole-word / whole-phrase matching in CameraPriorityMatcher.findMatch() ---

    @Test
    fun `bug4 findMatch matches whole words and phrases only`() {
        val priorities = listOf(
            CameraPriorityEntity(id = "p1", title = "Den", sortOrder = 0, enabled = true),
            CameraPriorityEntity(id = "p2", title = "Front Yard", sortOrder = 1, enabled = true),
            CameraPriorityEntity(id = "p3", title = "Yard", sortOrder = 2, enabled = true)
        )

        // Substrings inside other words must NOT match
        assertNull(CameraPriorityMatcher.findMatch("Garden", "Motion detected in Garden", priorities))
        assertNull(CameraPriorityMatcher.findMatch("Backyard", "Someone in Backyard", priorities))
        assertNull(CameraPriorityMatcher.findMatch("Wooden Gate", "Front Yardage alert", priorities))

        // Whole word and phrase matches (with punctuation / whitespace variations) DO match
        assertEquals("Den", CameraPriorityMatcher.findMatch("Den Camera", "Motion", priorities)?.second?.title)
        assertEquals("Den", CameraPriorityMatcher.findMatch("Alert", "[Den] human spotted", priorities)?.second?.title)
        assertEquals("Front Yard", CameraPriorityMatcher.findMatch("Alert", "Person at Front  Yard!", priorities)?.second?.title)
    }

    // --- Bug 5: EventActionVault has no sourceKey fallback ---

    @Test
    fun `bug5 EventActionVault never falls back to sourceKey action`() {
        val intentOld = Intent("action.OLD")
        val intentNew = Intent("action.NEW")
        val piOld = PendingIntent.getBroadcast(context, 1, intentOld, PendingIntent.FLAG_IMMUTABLE)
        val piNew = PendingIntent.getBroadcast(context, 2, intentNew, PendingIntent.FLAG_IMMUTABLE)

        EventActionVault.bindToEventId("ev_old", "shared_key", piOld, "com.oceanwing.battery.cam")
        EventActionVault.bindToEventId("ev_new", "shared_key", piNew, "com.oceanwing.battery.cam")
        // Event with no contentIntent on the same sourceKey must NOT inherit piNew.
        EventActionVault.bindToEventId("ev_missing", "shared_key", null, "com.oceanwing.battery.cam")

        assertSame(piOld, EventActionVault.getPendingIntent("ev_old", "shared_key"))
        assertSame(piNew, EventActionVault.getPendingIntent("ev_new", "shared_key"))
        assertNull(EventActionVault.getPendingIntent("ev_missing", "shared_key"))
        assertFalse(EventActionVault.hasAction("ev_missing", "shared_key"))
        assertTrue(EventActionVault.hasAction("ev_old", "shared_key"))
    }
}
