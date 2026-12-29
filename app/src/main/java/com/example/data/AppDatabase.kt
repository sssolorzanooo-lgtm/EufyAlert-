package com.example.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Update
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

class AlertFoldConverters {
    @TypeConverter
    fun fromPriority(value: ThumbnailPriority): String = value.name

    @TypeConverter
    fun toPriority(value: String): ThumbnailPriority =
        runCatching { ThumbnailPriority.valueOf(value) }.getOrDefault(ThumbnailPriority.PRIORITY_ORDER)

    @TypeConverter
    fun fromStatus(value: BundleStatus): String = value.name

    @TypeConverter
    fun toStatus(value: String): BundleStatus =
        runCatching { BundleStatus.valueOf(value) }.getOrDefault(BundleStatus.READY)

    @TypeConverter
    fun fromIconKey(value: AppIconKey): String = value.name

    @TypeConverter
    fun toIconKey(value: String): AppIconKey =
        runCatching { AppIconKey.valueOf(value) }.getOrDefault(AppIconKey.EUFY)
}

@Dao
interface CameraPriorityDao {
    @Query("SELECT * FROM camera_priorities ORDER BY sortOrder ASC")
    fun observePriorities(): Flow<List<CameraPriorityEntity>>

    @Query("SELECT * FROM camera_priorities ORDER BY sortOrder ASC")
    suspend fun getPrioritiesSnapshot(): List<CameraPriorityEntity>

    @Query("SELECT COUNT(*) FROM camera_priorities")
    suspend fun countPriorities(): Int

    @Upsert
    suspend fun upsertPriority(item: CameraPriorityEntity)

    @Upsert
    suspend fun upsertPriorities(items: List<CameraPriorityEntity>)

    @Query("DELETE FROM camera_priorities WHERE id = :id")
    suspend fun deletePriority(id: String)

    @Query("DELETE FROM camera_priorities")
    suspend fun clearAll()
}

@Dao
interface AppRuleDao {
    @Query("SELECT * FROM app_rules ORDER BY enabled DESC, appName ASC")
    fun observeRules(): Flow<List<AppRuleEntity>>

    @Query("SELECT * FROM app_rules WHERE id = :id LIMIT 1")
    suspend fun getRuleById(id: String): AppRuleEntity?

    @Query("SELECT COUNT(*) FROM app_rules")
    suspend fun countRules(): Int

    @Upsert
    suspend fun upsertRule(rule: AppRuleEntity)

    @Upsert
    suspend fun upsertRules(rules: List<AppRuleEntity>)

    @Query("SELECT * FROM app_rules ORDER BY enabled DESC, appName ASC")
    suspend fun getRulesSnapshot(): List<AppRuleEntity>

    @Query("DELETE FROM app_rules WHERE id = :id")
    suspend fun deleteRule(id: String)

    @Query("DELETE FROM app_rules")
    suspend fun clearAll()
}

@Dao
interface AlertBundleDao {
    @Transaction
    @Query("SELECT * FROM alert_bundles WHERE status != 'DISMISSED' ORDER BY updatedAtMillis DESC")
    fun observeActiveBundles(): Flow<List<BundleWithEvents>>

    @Transaction
    @Query("SELECT * FROM alert_bundles WHERE status != 'DISMISSED' ORDER BY updatedAtMillis DESC")
    suspend fun getActiveBundlesSnapshot(): List<BundleWithEvents>

    @Transaction
    @Query("SELECT * FROM alert_bundles WHERE status = 'DISMISSED' ORDER BY updatedAtMillis DESC")
    fun observeDismissedBundles(): Flow<List<BundleWithEvents>>

    @Transaction
    @Query("SELECT * FROM alert_bundles WHERE id = :bundleId LIMIT 1")
    suspend fun getBundleWithEvents(bundleId: String): BundleWithEvents?

    @Query("SELECT * FROM alert_bundles WHERE ruleId = :ruleId AND status = 'COLLECTING' AND windowEndsAtMillis > :nowMillis ORDER BY updatedAtMillis DESC LIMIT 1")
    suspend fun findOpenCollectingBundle(ruleId: String, nowMillis: Long): AlertBundleEntity?

    @Query(
        """
        SELECT * FROM alert_bundles
        WHERE ruleId = :ruleId
          AND status = 'COLLECTING'
          AND windowEndsAtMillis > :nowMillis
          AND EXISTS (SELECT 1 FROM camera_events e WHERE e.bundleId = alert_bundles.id AND e.sourceKey != '')
        ORDER BY updatedAtMillis DESC
        LIMIT 1
        """
    )
    suspend fun findOpenCollectingRealBundle(ruleId: String, nowMillis: Long): AlertBundleEntity?

    @Query(
        """
        SELECT * FROM alert_bundles
        WHERE ruleId = :ruleId
          AND status = 'COLLECTING'
          AND windowEndsAtMillis > :nowMillis
          AND EXISTS (SELECT 1 FROM camera_events e WHERE e.bundleId = alert_bundles.id)
          AND NOT EXISTS (SELECT 1 FROM camera_events e WHERE e.bundleId = alert_bundles.id AND e.sourceKey != '')
        ORDER BY updatedAtMillis DESC
        LIMIT 1
        """
    )
    suspend fun findOpenCollectingSimulatedBundle(ruleId: String, nowMillis: Long): AlertBundleEntity?

    @Query(
        """
        SELECT * FROM alert_bundles
        WHERE ruleId = :ruleId
          AND status = 'COLLECTING'
          AND windowEndsAtMillis <= :refTimeMillis
          AND EXISTS (SELECT 1 FROM camera_events e WHERE e.bundleId = alert_bundles.id AND e.sourceKey != '')
        ORDER BY updatedAtMillis DESC
        LIMIT 1
        """
    )
    suspend fun findExpiredCollectingRealBundle(ruleId: String, refTimeMillis: Long): AlertBundleEntity?

    @Query(
        """
        SELECT * FROM alert_bundles
        WHERE ruleId = :ruleId
          AND status = 'COLLECTING'
          AND windowEndsAtMillis <= :refTimeMillis
          AND EXISTS (SELECT 1 FROM camera_events e WHERE e.bundleId = alert_bundles.id)
          AND NOT EXISTS (SELECT 1 FROM camera_events e WHERE e.bundleId = alert_bundles.id AND e.sourceKey != '')
        ORDER BY updatedAtMillis DESC
        LIMIT 1
        """
    )
    suspend fun findExpiredCollectingSimulatedBundle(ruleId: String, refTimeMillis: Long): AlertBundleEntity?

    @Query("SELECT * FROM alert_bundles WHERE ruleId = :ruleId AND status = 'READY' AND extendUntilMillis > :nowMillis ORDER BY updatedAtMillis DESC LIMIT 1")
    suspend fun findExtendableBundle(ruleId: String, nowMillis: Long): AlertBundleEntity?

    @Query(
        """
        SELECT * FROM alert_bundles
        WHERE ruleId = :ruleId
          AND status = 'READY'
          AND extendUntilMillis > :nowMillis
          AND EXISTS (SELECT 1 FROM camera_events e WHERE e.bundleId = alert_bundles.id AND e.sourceKey != '')
        ORDER BY updatedAtMillis DESC
        LIMIT 1
        """
    )
    suspend fun findExtendableRealBundle(ruleId: String, nowMillis: Long): AlertBundleEntity?

    @Query(
        """
        SELECT * FROM alert_bundles
        WHERE ruleId = :ruleId
          AND status = 'READY'
          AND extendUntilMillis > :nowMillis
          AND EXISTS (SELECT 1 FROM camera_events e WHERE e.bundleId = alert_bundles.id)
          AND NOT EXISTS (SELECT 1 FROM camera_events e WHERE e.bundleId = alert_bundles.id AND e.sourceKey != '')
        ORDER BY updatedAtMillis DESC
        LIMIT 1
        """
    )
    suspend fun findExtendableSimulatedBundle(ruleId: String, nowMillis: Long): AlertBundleEntity?

    @Transaction
    @Query("SELECT * FROM alert_bundles WHERE status = 'COLLECTING' ORDER BY windowEndsAtMillis ASC")
    suspend fun getCollectingBundlesSnapshot(): List<BundleWithEvents>

    @Transaction
    @Query("SELECT * FROM alert_bundles WHERE status = 'READY' AND extendUntilMillis > 0 ORDER BY extendUntilMillis ASC")
    suspend fun getReadyWithExtendWindowBundlesSnapshot(): List<BundleWithEvents>

    @Query("SELECT * FROM alert_bundles ORDER BY updatedAtMillis DESC")
    suspend fun getAllBundlesSnapshot(): List<AlertBundleEntity>

    @Transaction
    @Query("SELECT * FROM alert_bundles ORDER BY updatedAtMillis DESC")
    suspend fun getAllBundlesWithEventsSnapshot(): List<BundleWithEvents>

    @Query("SELECT COUNT(*) FROM alert_bundles")
    suspend fun countAllBundles(): Int

    @Upsert
    suspend fun upsertBundle(bundle: AlertBundleEntity)

    @Upsert
    suspend fun upsertBundles(bundles: List<AlertBundleEntity>)

    @Update
    suspend fun updateBundle(bundle: AlertBundleEntity)

    @Query("UPDATE alert_bundles SET isExpanded = :expanded WHERE id = :bundleId")
    suspend fun setExpanded(bundleId: String, expanded: Boolean)

    @Query("UPDATE alert_bundles SET isExpanded = 0 WHERE isExpanded = 1")
    suspend fun collapseAllBundles()

    @Query("UPDATE alert_bundles SET isShadeExpanded = :expanded WHERE id = :bundleId")
    suspend fun setShadeExpanded(bundleId: String, expanded: Boolean)

    @Query("UPDATE alert_bundles SET extendUntilMillis = :extendUntilMillis WHERE id = :bundleId")
    suspend fun setExtendUntil(bundleId: String, extendUntilMillis: Long)

    @Query("SELECT id FROM alert_bundles WHERE notificationId = :notificationId AND status != 'DISMISSED'")
    suspend fun getActiveBundleIdsByNotificationId(notificationId: Int): List<String>

    @Query(
        """
        UPDATE alert_bundles
        SET status = CASE WHEN status = 'COLLECTING' THEN 'READY' ELSE status END,
            windowEndsAtMillis = CASE WHEN status = 'COLLECTING' THEN 0 ELSE windowEndsAtMillis END,
            extendUntilMillis = 0
        WHERE notificationId = :notificationId AND status != 'DISMISSED'
        """
    )
    suspend fun closeExtendWindowByNotificationId(notificationId: Int)

    @Query(
        """
        UPDATE alert_bundles
        SET isSwiped = 1,
            statusReason = :reason,
            statusReasonAtMillis = :reasonAtMillis
        WHERE notificationId = :notificationId AND status != 'DISMISSED'
        """
    )
    suspend fun markSwipedByNotificationId(
        notificationId: Int,
        reason: String,
        reasonAtMillis: Long
    )

    @Query(
        """
        UPDATE alert_bundles
        SET statusReason = :reason,
            statusReasonAtMillis = :reasonAtMillis
        WHERE notificationId = :notificationId AND status != 'DISMISSED'
        """
    )
    suspend fun setStatusReasonByNotificationId(
        notificationId: Int,
        reason: String,
        reasonAtMillis: Long
    )

    @Query(
        """
        UPDATE alert_bundles
        SET hasPostedNotification = 1,
            statusReason = CASE
                WHEN statusReason LIKE 'Removed by system or another app%' THEN ''
                ELSE statusReason
            END,
            statusReasonAtMillis = CASE
                WHEN statusReason LIKE 'Removed by system or another app%' THEN 0
                ELSE statusReasonAtMillis
            END
        WHERE id = :bundleId
        """
    )
    suspend fun markPosted(bundleId: String)

    @Query(
        """
        SELECT * FROM alert_bundles
        WHERE ruleId = :ruleId
          AND EXISTS (SELECT 1 FROM camera_events e WHERE e.bundleId = alert_bundles.id AND e.sourceKey != '')
        ORDER BY updatedAtMillis DESC
        LIMIT 1
        """
    )
    suspend fun findLatestRealBundle(ruleId: String): AlertBundleEntity?

    @Query(
        """
        SELECT * FROM alert_bundles
        WHERE ruleId = :ruleId
          AND EXISTS (SELECT 1 FROM camera_events e WHERE e.bundleId = alert_bundles.id)
          AND NOT EXISTS (SELECT 1 FROM camera_events e WHERE e.bundleId = alert_bundles.id AND e.sourceKey != '')
        ORDER BY updatedAtMillis DESC
        LIMIT 1
        """
    )
    suspend fun findLatestSimulatedBundle(ruleId: String): AlertBundleEntity?

    @Query(
        """
        UPDATE alert_bundles
        SET status = 'DISMISSED',
            windowEndsAtMillis = 0,
            extendUntilMillis = 0,
            isSwiped = 0,
            statusReason = :reason,
            statusReasonAtMillis = :updatedAtMillis,
            updatedAtMillis = :updatedAtMillis
        WHERE id = :bundleId
        """
    )
    suspend fun dismissBundleAndCloseExtend(
        bundleId: String,
        reason: String = BundleReasons.DISMISSED_IN_APP,
        updatedAtMillis: Long = System.currentTimeMillis()
    )

    @Query("UPDATE alert_bundles SET status = :status, updatedAtMillis = :updatedAtMillis WHERE id = :bundleId")
    suspend fun setStatus(bundleId: String, status: BundleStatus, updatedAtMillis: Long = System.currentTimeMillis())

    @Query(
        """
        UPDATE alert_bundles
        SET status = :status,
            statusReason = '',
            statusReasonAtMillis = 0,
            updatedAtMillis = :updatedAtMillis
        WHERE id = :bundleId
        """
    )
    suspend fun restoreBundleState(
        bundleId: String,
        status: BundleStatus = BundleStatus.READY,
        updatedAtMillis: Long = System.currentTimeMillis()
    )

    @Query("DELETE FROM alert_bundles WHERE status = 'DISMISSED'")
    suspend fun deleteDismissedBundles()

    @Query("DELETE FROM alert_bundles WHERE status != 'DISMISSED'")
    suspend fun deleteAllActiveBundles()

    @Query(
        """
        SELECT * FROM alert_bundles
        WHERE status != 'DISMISSED'
          AND EXISTS (SELECT 1 FROM camera_events e WHERE e.bundleId = alert_bundles.id)
          AND NOT EXISTS (SELECT 1 FROM camera_events e WHERE e.bundleId = alert_bundles.id AND e.sourceKey != '')
        """
    )
    suspend fun getActiveSimulatedBundlesSnapshot(): List<AlertBundleEntity>

    @Query(
        """
        DELETE FROM alert_bundles
        WHERE EXISTS (SELECT 1 FROM camera_events e WHERE e.bundleId = alert_bundles.id)
          AND NOT EXISTS (SELECT 1 FROM camera_events e WHERE e.bundleId = alert_bundles.id AND e.sourceKey != '')
        """
    )
    suspend fun deleteAllSimulatedBundles(): Int

    @Query("DELETE FROM alert_bundles")
    suspend fun clearAll()

    @Query(
        """
        DELETE FROM alert_bundles
        WHERE status != 'COLLECTING'
          AND updatedAtMillis < :cutoffMillis
          AND updatedAtMillis >= :minUpdatedAtMillis
          AND extendUntilMillis <= :nowMillis
        """
    )
    suspend fun deleteBundlesOlderThan(
        cutoffMillis: Long,
        nowMillis: Long,
        minUpdatedAtMillis: Long = 0L
    ): Int

    @Query(
        """
        SELECT notificationId FROM alert_bundles
        WHERE status != 'COLLECTING'
          AND updatedAtMillis < :cutoffMillis
          AND updatedAtMillis >= :minUpdatedAtMillis
          AND extendUntilMillis <= :nowMillis
        """
    )
    suspend fun getNotificationIdsOlderThan(
        cutoffMillis: Long,
        nowMillis: Long,
        minUpdatedAtMillis: Long = 0L
    ): List<Int>
}

@Dao
interface CameraEventDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEvent(event: CameraEventEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEvents(events: List<CameraEventEntity>)

    @Update
    suspend fun updateEvent(event: CameraEventEntity)

    @Update
    suspend fun updateEvents(events: List<CameraEventEntity>)

    @Query("SELECT * FROM camera_events WHERE id = :eventId LIMIT 1")
    suspend fun getEventById(eventId: String): CameraEventEntity?

    @Query(
        """
        UPDATE camera_events
        SET faceScanStatus = :status,
            faceFound = :faceFound,
            faceScore = :faceScore,
            faceCount = :faceCount
        WHERE id = :eventId
        """
    )
    suspend fun updateFaceScanResult(
        eventId: String,
        status: String,
        faceFound: Boolean,
        faceScore: Float,
        faceCount: Int
    )

    @Query("SELECT * FROM camera_events WHERE sourceKey = :sourceKey ORDER BY capturedAtMillis DESC LIMIT 1")
    suspend fun findBySourceKey(sourceKey: String): CameraEventEntity?

    @Query("SELECT * FROM camera_events WHERE sourceKey = :sourceKey ORDER BY capturedAtMillis DESC LIMIT 20")
    suspend fun findEventsBySourceKey(sourceKey: String): List<CameraEventEntity>

    @Query("SELECT EXISTS(SELECT 1 FROM camera_events WHERE sourceKey = :sourceKey AND lastPostTimeMillis = :postTimeMillis)")
    suspend fun existsBySourceKeyAndPostTime(sourceKey: String, postTimeMillis: Long): Boolean

    @Query(
        """
        SELECT e.* FROM camera_events e
        INNER JOIN alert_bundles b ON b.id = e.bundleId
        WHERE e.sourceKey = :sourceKey
          AND b.status != 'DISMISSED'
          AND (
              b.status = 'COLLECTING'
              OR (b.status = 'READY' AND b.extendUntilMillis > :refTimeMillis)
          )
        ORDER BY e.capturedAtMillis DESC
        LIMIT 1
        """
    )
    suspend fun findLatestEventBySourceKeyInOpenBundle(
        sourceKey: String,
        refTimeMillis: Long
    ): CameraEventEntity?

    @Query("SELECT imageRef FROM camera_events")
    suspend fun getAllImageRefs(): List<String>

    @Query("SELECT id FROM camera_events")
    suspend fun getAllEventIds(): List<String>

    @Query("SELECT * FROM camera_events ORDER BY capturedAtMillis ASC")
    suspend fun getAllEventsSnapshot(): List<CameraEventEntity>

    @Query("SELECT sourceKey FROM camera_events WHERE sourceKey != ''")
    suspend fun getAllSourceKeys(): List<String>

    @Query("DELETE FROM camera_events")
    suspend fun clearAll()
}

@Database(
    entities = [
        CameraPriorityEntity::class,
        AppRuleEntity::class,
        AlertBundleEntity::class,
        CameraEventEntity::class
    ],
    version = 13,
    exportSchema = false
)
@TypeConverters(AlertFoldConverters::class)
abstract class AlertFoldDatabase : RoomDatabase() {
    abstract fun cameraPriorityDao(): CameraPriorityDao
    abstract fun appRuleDao(): AppRuleDao
    abstract fun alertBundleDao(): AlertBundleDao
    abstract fun cameraEventDao(): CameraEventDao

    companion object {
        @Volatile
        private var INSTANCE: AlertFoldDatabase? = null

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE camera_events ADD COLUMN waveNumber INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE camera_events ADD COLUMN lastPostTimeMillis INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE app_rules ADD COLUMN showFullCollapsedImage INTEGER NOT NULL DEFAULT 1")
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE alert_bundles ADD COLUMN isSwiped INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE alert_bundles ADD COLUMN statusReason TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE alert_bundles ADD COLUMN statusReasonAtMillis INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE alert_bundles ADD COLUMN hasPostedNotification INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE camera_events ADD COLUMN faceScanStatus TEXT NOT NULL DEFAULT 'UNSCANNED'")
                db.execSQL("ALTER TABLE camera_events ADD COLUMN faceFound INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE camera_events ADD COLUMN faceScore REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE camera_events ADD COLUMN faceCount INTEGER NOT NULL DEFAULT 0")
            }
        }

        fun getInstance(context: Context): AlertFoldDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AlertFoldDatabase::class.java,
                    "alertfold.db"
                )
                    .addMigrations(
                        MIGRATION_7_8,
                        MIGRATION_8_9,
                        MIGRATION_9_10,
                        MIGRATION_10_11,
                        MIGRATION_11_12,
                        MIGRATION_12_13
                    )
                    .fallbackToDestructiveMigrationFrom(dropAllTables = true, 1, 2, 3, 4, 5, 6)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
