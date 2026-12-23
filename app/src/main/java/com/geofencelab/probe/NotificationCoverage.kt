package com.geofencelab.probe

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.geofencelab.experiment.Trial

@Entity(
    foreignKeys = [ForeignKey(
        entity = Trial::class, parentColumns = ["id"], childColumns = ["trialId"], onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("trialId")],
)
data class NotificationCoverage(
    @PrimaryKey val id: String,
    val trialId: String,
    val packageName: String,
    val processId: String,
    val startedAtMillis: Long,
    val startedElapsedMillis: Long,
    val endedAtMillis: Long? = null,
    val endedElapsedMillis: Long? = null,
    val endReason: String? = null,
)
