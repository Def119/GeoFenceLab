package com.geofencelab.experiment

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import com.geofencelab.probe.NotificationObservation
import kotlinx.coroutines.flow.Flow

@Entity
data class Trial(
    @PrimaryKey val id: String,
    val startedAtMillis: Long,
    val startedElapsedMillis: Long,
    val stoppedAtMillis: Long? = null,
    val cleanupError: String? = null,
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

    @Query("""
        SELECT * FROM NotificationObservation
        WHERE sessionId = COALESCE(:sessionId, (
            SELECT sessionId FROM NotificationObservation ORDER BY id DESC LIMIT 1
        ))
        ORDER BY id DESC
    """)
    abstract fun notificationObservations(sessionId: String?): Flow<List<NotificationObservation>>

    @Update
    abstract suspend fun updateTrial(trial: Trial)

    @Update
    abstract suspend fun updateAttempt(attempt: FenceAttempt)

    @Transaction
    open suspend fun begin(trial: Trial, attempts: List<FenceAttempt>) {
        check(activeTrial() == null) { "Stop the open trial before starting another." }
        insertTrial(trial)
        insertAttempts(attempts)
    }
}

@Database(
    entities = [Trial::class, FenceAttempt::class, CallbackBatch::class, NotificationObservation::class],
    version = 2,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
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
            ).build().also { instance = it }
        }
    }
}
