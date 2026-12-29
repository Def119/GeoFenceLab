package com.geofencelab.experiment

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.geofencelab.probe.NotificationObservation
import com.geofencelab.probe.NotificationCoverage
import kotlinx.coroutines.flow.Flow

@Entity
data class Trial(
    @PrimaryKey val id: String,
    val startedAtMillis: Long,
    val startedElapsedMillis: Long,
    val stoppedAtMillis: Long? = null,
    val cleanupError: String? = null,
    @ColumnInfo(defaultValue = "'STARTING'") val state: SessionState = SessionState.STARTING,
    val processId: String? = null,
    val stoppedElapsedMillis: Long? = null,
    val recordingProfile: String? = null,
    @ColumnInfo(defaultValue = "0") val recordingActive: Boolean = false,
    val recordingIssue: String? = null,
    val sweepId: String? = null,
    val sweepLabel: String? = null,
)

@Entity(
    foreignKeys = [ForeignKey(
        entity = Trial::class, parentColumns = ["id"], childColumns = ["trialId"],
    )],
    indices = [Index("trialId")],
)
data class FenceAttempt(
    @PrimaryKey val requestId: String,
    val trialId: String,
    val label: String,
    val latitude: Double,
    val longitude: Double,
    val result: String? = null,
    val completedAtMillis: Long? = null,
    val completedElapsedMillis: Long? = null,
    @ColumnInfo(defaultValue = "150") val radiusMeters: Int = 150,
    @ColumnInfo(defaultValue = "7") val transitions: Int = 7,
    @ColumnInfo(defaultValue = "0") val initialTriggers: Int = 0,
    @ColumnInfo(defaultValue = "60") val dwellSeconds: Int = 60,
    @ColumnInfo(defaultValue = "30") val expiryMinutes: Int = 30,
    @ColumnInfo(defaultValue = "0") val responsivenessSeconds: Int = 0,
)

@Entity(
    foreignKeys = [ForeignKey(
        entity = Trial::class, parentColumns = ["id"], childColumns = ["trialId"],
    )],
    indices = [Index("trialId")],
)
data class CallbackBatch(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trialId: String,
    val receivedAtMillis: Long,
    val receivedElapsedMillis: Long,
    val transition: Int?,
    val errorCode: Int?,
    val requestIdsJson: String,
    val fixElapsedNanos: Long?,
    val fixAtMillis: Long?,
    val fixLatitude: Double?,
    val fixLongitude: Double?,
    val fixAccuracyMeters: Float?,
)

@Dao
abstract class ExperimentDao {
    @Query("SELECT * FROM Trial WHERE stoppedAtMillis IS NULL LIMIT 1")
    abstract suspend fun activeTrial(): Trial?

    @Query("SELECT * FROM Trial ORDER BY rowid DESC LIMIT 1")
    abstract fun latestTrial(): Flow<Trial?>

    @Query("SELECT * FROM FenceAttempt WHERE trialId = :trialId ORDER BY label")
    abstract fun attempts(trialId: String): Flow<List<FenceAttempt>>

    @Query("SELECT * FROM CallbackBatch WHERE trialId = :trialId ORDER BY id DESC")
    abstract fun callbacks(trialId: String): Flow<List<CallbackBatch>>

    @Insert
    abstract suspend fun insertTrial(trial: Trial)

    @Insert
    abstract suspend fun insertAttempts(attempts: List<FenceAttempt>)

    @Insert
    abstract suspend fun insertCallback(batch: CallbackBatch)

    @Insert
    abstract suspend fun insertObservation(observation: NotificationObservation)

    @Insert
    abstract suspend fun insertCoverage(coverage: NotificationCoverage)

    @Query("SELECT * FROM NotificationCoverage WHERE trialId = :trialId ORDER BY startedElapsedMillis DESC")
    abstract fun notificationCoverage(trialId: String): Flow<List<NotificationCoverage>>

    @Query("""
        SELECT n.* FROM NotificationObservation n
        INNER JOIN NotificationCoverage c ON n.sessionId = c.id
        WHERE c.trialId = :trialId ORDER BY n.id DESC
    """)
    abstract fun trialNotifications(trialId: String): Flow<List<NotificationObservation>>

    @Query("""
        UPDATE NotificationCoverage SET endedAtMillis = :wall, endedElapsedMillis = :elapsed, endReason = :reason
        WHERE id = :id AND endReason IS NULL
    """)
    abstract suspend fun endCoverage(id: String, wall: Long, elapsed: Long, reason: String)

    @Query("""
        UPDATE NotificationCoverage SET endReason = 'App process ended; end time unknown'
        WHERE endReason IS NULL AND processId != :processId
    """)
    abstract suspend fun interruptPreviousCoverage(processId: String)

    @Query("""
        DELETE FROM NotificationObservation WHERE sessionId IN (
            SELECT c.id FROM NotificationCoverage c INNER JOIN Trial t ON t.id = c.trialId
            WHERE t.state = 'STOPPED' AND t.stoppedAtMillis < :cutoff
        )
    """)
    abstract suspend fun pruneTrialNotifications(cutoff: Long)

    @Transaction
    open suspend fun beginCoverage(coverage: NotificationCoverage) {
        check(activeTrial()?.let { it.id == coverage.trialId && it.state == SessionState.ACTIVE } == true) {
            "The selected trial is no longer active."
        }
        insertCoverage(coverage)
    }

    @Query("SELECT * FROM SavedFencePreset ORDER BY name COLLATE NOCASE")
    abstract fun fencePresets(): Flow<List<SavedFencePreset>>

    @Upsert
    abstract suspend fun saveFencePreset(preset: SavedFencePreset)

    @Query("DELETE FROM SavedFencePreset WHERE name = :name")
    abstract suspend fun deleteFencePreset(name: String)

    @Query("""
        SELECT * FROM NotificationObservation
        WHERE sessionId = COALESCE(:sessionId, (
            SELECT n.sessionId FROM NotificationObservation n
            WHERE NOT EXISTS (SELECT 1 FROM NotificationCoverage c WHERE n.sessionId = c.id)
            ORDER BY n.id DESC LIMIT 1
        ))
        ORDER BY id DESC
    """)
    abstract fun notificationObservations(sessionId: String?): Flow<List<NotificationObservation>>

    @Query("SELECT * FROM RecordedFix WHERE trialId = :trialId ORDER BY fixElapsedNanos DESC LIMIT 2")
    abstract fun latestFixes(trialId: String): Flow<List<RecordedFix>>

    @Query("SELECT count(*) FROM RecordedFix WHERE trialId = :trialId")
    abstract fun fixCount(trialId: String): Flow<Int>

    @Query("""
        UPDATE Trial SET recordingProfile = :profile, recordingActive = 1, recordingIssue = NULL
        WHERE id = :id AND state = 'ACTIVE' AND recordingActive = 0
    """)
    abstract suspend fun beginRecording(id: String, profile: String): Int

    @Query("UPDATE Trial SET recordingActive = 0, recordingIssue = COALESCE(:issue, recordingIssue) WHERE id = :id")
    abstract suspend fun endRecording(id: String, issue: String?)

    @Query("UPDATE Trial SET recordingIssue = :issue WHERE id = :id")
    abstract suspend fun recordingIssue(id: String, issue: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertFixes(fixes: List<RecordedFix>)

    @Transaction
    open suspend fun appendFixes(id: String, fixes: List<RecordedFix>) {
        val trial = activeTrial()
        if (trial?.id == id && trial.recordingActive && trial.state == SessionState.ACTIVE) {
            insertFixes(fixes)
        }
    }

    @Transaction
    open suspend fun appendSimulationFix(fix: RecordedFix) {
        val trial = activeTrial()
        if (trial?.id == fix.trialId && trial.state == SessionState.ACTIVE && !trial.recordingActive) {
            insertFixes(listOf(fix))
        }
    }

    @Update
    abstract suspend fun updateTrial(trial: Trial)

    @Update
    abstract suspend fun updateAttempt(attempt: FenceAttempt)

    @Query("""
        UPDATE Trial SET state = 'INTERRUPTED', recordingActive = 0,
            recordingIssue = CASE WHEN recordingActive = 1 THEN 'Location recording was interrupted.' ELSE recordingIssue END
        WHERE stoppedAtMillis IS NULL AND state IN ('STARTING', 'ACTIVE', 'STOPPING')
            AND (processId IS NULL OR processId != :processId)
    """)
    abstract suspend fun interruptPreviousProcess(processId: String)

    @Query("""
        DELETE FROM CallbackBatch WHERE trialId IN (
            SELECT id FROM Trial WHERE state = 'STOPPED' AND stoppedAtMillis < :cutoff
        )
    """)
    abstract suspend fun pruneCallbacks(cutoff: Long)

    @Query("""
        DELETE FROM FenceAttempt WHERE trialId IN (
            SELECT id FROM Trial WHERE state = 'STOPPED' AND stoppedAtMillis < :cutoff
        )
    """)
    abstract suspend fun pruneAttempts(cutoff: Long)

    @Query("DELETE FROM Trial WHERE state = 'STOPPED' AND stoppedAtMillis < :cutoff")
    abstract suspend fun pruneTrials(cutoff: Long)

    @Query("DELETE FROM NotificationObservation WHERE observedAtMillis < :cutoff")
    abstract suspend fun pruneNotifications(cutoff: Long)

    @Query("SELECT * FROM Trial WHERE state = 'STOPPED' ORDER BY rowid DESC LIMIT :limit")
    internal abstract fun trialHistory(limit: Int): Flow<List<Trial>>

    @Query("SELECT * FROM Trial WHERE id = :id AND state = 'STOPPED'")
    internal abstract fun closedTrial(id: String): Flow<Trial?>

    @Query("""
        SELECT
            COALESCE(SUM(CASE WHEN errorCode IS NULL AND transition = 1 THEN 1 ELSE 0 END), 0) AS enter,
            COALESCE(SUM(CASE WHEN errorCode IS NULL AND transition = 2 THEN 1 ELSE 0 END), 0) AS exit,
            COALESCE(SUM(CASE WHEN errorCode IS NULL AND transition = 4 THEN 1 ELSE 0 END), 0) AS dwell,
            COALESCE(SUM(CASE WHEN errorCode IS NOT NULL THEN 1 ELSE 0 END), 0) AS errors,
            COALESCE(SUM(CASE WHEN errorCode IS NULL AND
                (transition IS NULL OR transition NOT IN (1, 2, 4)) THEN 1 ELSE 0 END), 0) AS unknown,
            (SELECT COUNT(*) FROM RecordedFix WHERE trialId = :id) AS fixes,
            (SELECT COUNT(*) FROM NotificationObservation n JOIN NotificationCoverage c
                ON c.id = n.sessionId WHERE c.trialId = :id) AS notifications
        FROM CallbackBatch WHERE trialId = :id
    """)
    internal abstract fun historyCounts(id: String): Flow<TrialCounts>

    @Query("""
        SELECT * FROM (
            SELECT 'fix' AS source, id AS eventId, receivedAtMillis AS wallMillis,
                receivedElapsedMillis AS elapsedMillis, latitude, longitude, accuracyMeters AS accuracy,
                NULL AS transition, NULL AS errorCode, NULL AS requestIds, fixAtMillis AS fixWallMillis,
                mock, NULL AS packageName, NULL AS kind, NULL AS notificationId
            FROM RecordedFix WHERE trialId = :id
            UNION ALL
            SELECT 'fence', id, receivedAtMillis, receivedElapsedMillis,
                fixLatitude, fixLongitude, fixAccuracyMeters, transition, errorCode, requestIdsJson,
                fixAtMillis, NULL, NULL, NULL, NULL
            FROM CallbackBatch WHERE trialId = :id
            UNION ALL
            SELECT 'notification', n.id, n.observedAtMillis, n.observedElapsedMillis,
                NULL, NULL, NULL, NULL, NULL, NULL, n.postTimeMillis,
                NULL, n.packageName, n.kind, n.notificationId
            FROM NotificationObservation n JOIN NotificationCoverage c ON c.id = n.sessionId
            WHERE c.trialId = :id
        )
        WHERE (:source IS NULL OR source = :source)
        ORDER BY elapsedMillis DESC, source, eventId DESC LIMIT :limit OFFSET :offset
    """)
    internal abstract fun historyTimeline(id: String, limit: Int, offset: Int, source: String? = null): Flow<List<TimelineEvent>>

    @Query("""
        SELECT latitude, longitude FROM RecordedFix WHERE trialId = :id
        AND (id % :stride = 0
            OR id = (SELECT MIN(id) FROM RecordedFix WHERE trialId = :id)
            OR id = (SELECT MAX(id) FROM RecordedFix WHERE trialId = :id))
        ORDER BY fixElapsedNanos, id
    """)
    internal abstract fun historyTrail(id: String, stride: Int): Flow<List<TrailPoint>>

    @Query("""
        SELECT f.* FROM RecordedFix f JOIN Trial t ON t.id = f.trialId
        WHERE f.trialId = :id AND t.state = 'STOPPED'
        ORDER BY f.fixElapsedNanos, f.id LIMIT :limit
    """)
    internal abstract suspend fun recordedRoute(id: String, limit: Int): List<RecordedFix>

    @Query("""
        SELECT f.* FROM RecordedFix f JOIN Trial t ON t.id = f.trialId
        WHERE f.trialId = :id AND t.state = 'STOPPED' AND f.mock = :mock
        ORDER BY f.fixElapsedNanos, f.id LIMIT :limit
    """)
    internal abstract suspend fun exactRoute(id: String, mock: Boolean, limit: Int): List<RecordedFix>

    @Query("SELECT EXISTS(SELECT 1 FROM Trial WHERE id = :id AND state = 'STOPPED')")
    internal abstract suspend fun isClosed(id: String): Boolean

    @Query("DELETE FROM NotificationObservation WHERE sessionId IN (SELECT id FROM NotificationCoverage WHERE trialId = :id)")
    internal abstract suspend fun deleteTrialNotifications(id: String)

    @Query("DELETE FROM CallbackBatch WHERE trialId = :id")
    internal abstract suspend fun deleteTrialCallbacks(id: String)

    @Query("DELETE FROM FenceAttempt WHERE trialId = :id")
    internal abstract suspend fun deleteTrialAttempts(id: String)

    @Query("DELETE FROM Trial WHERE id = :id AND state = 'STOPPED'")
    internal abstract suspend fun deleteClosedTrialRow(id: String): Int

    @Transaction
    internal open suspend fun deleteClosedTrial(id: String): Boolean {
        if (!isClosed(id)) return false
        deleteTrialNotifications(id)
        deleteTrialCallbacks(id)
        deleteTrialAttempts(id)
        return deleteClosedTrialRow(id) == 1
    }

    @Query("SELECT EXISTS(SELECT 1 FROM NotificationCoverage WHERE id = :id)")
    internal abstract suspend fun coverageExists(id: String): Boolean

    @Transaction
    internal open suspend fun appendObservation(observation: NotificationObservation, trialScoped: Boolean) {
        if (!trialScoped || coverageExists(observation.sessionId)) insertObservation(observation)
    }

    @Transaction
    open suspend fun maintain(processId: String, cutoff: Long) {
        interruptPreviousProcess(processId)
        interruptPreviousCoverage(processId)
        pruneCallbacks(cutoff)
        pruneAttempts(cutoff)
        pruneTrialNotifications(cutoff)
        pruneTrials(cutoff)
        pruneNotifications(cutoff)
    }

    @Transaction
    open suspend fun begin(trial: Trial, attempts: List<FenceAttempt>) {
        check(activeTrial() == null) { "Stop the open trial before starting another." }
        insertTrial(trial)
        insertAttempts(attempts)
    }
}

@Database(
    entities = [Trial::class, FenceAttempt::class, CallbackBatch::class, NotificationObservation::class, SavedFencePreset::class, RecordedFix::class, NotificationCoverage::class],
    version = 7,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6), AutoMigration(from = 6, to = 7)],
    exportSchema = true,
)
abstract class ExperimentStore : RoomDatabase() {
    abstract fun experiment(): ExperimentDao

    companion object {
        @Volatile private var instance: ExperimentStore? = null

        fun open(context: Context): ExperimentStore = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                ExperimentStore::class.java,
                "geofence-experiment.db",
            ).addMigrations(SESSION_MIGRATION).build().also { instance = it }
        }
    }
}

internal val SESSION_MIGRATION = object : Migration(2, 3) {
    override fun migrate(connection: SQLiteConnection) {
        connection.execSQL("ALTER TABLE Trial ADD COLUMN state TEXT NOT NULL DEFAULT 'STARTING'")
        connection.execSQL("ALTER TABLE Trial ADD COLUMN processId TEXT")
        connection.execSQL("ALTER TABLE Trial ADD COLUMN stoppedElapsedMillis INTEGER")
        connection.execSQL("""
            UPDATE Trial SET state = CASE
                WHEN stoppedAtMillis IS NULL THEN 'INTERRUPTED'
                ELSE 'STOPPED'
            END
        """.trimIndent())
    }
}
