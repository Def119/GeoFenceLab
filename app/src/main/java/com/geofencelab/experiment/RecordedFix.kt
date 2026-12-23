package com.geofencelab.experiment

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

internal enum class RecordingProfile(val label: String) {
    PASSIVE("Passive"), HIGH_ACCURACY("High accuracy"),
}

@Entity(
    foreignKeys = [ForeignKey(
        entity = Trial::class, parentColumns = ["id"], childColumns = ["trialId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index(value = ["trialId", "fixElapsedNanos"], unique = true)],
)
data class RecordedFix(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trialId: String,
    val fixElapsedNanos: Long,
    val fixAtMillis: Long,
    val receivedElapsedMillis: Long,
    val receivedAtMillis: Long,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float?,
    val mock: Boolean,
)
