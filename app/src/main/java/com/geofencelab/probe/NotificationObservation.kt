package com.geofencelab.probe

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(indices = [Index("sessionId")])
data class NotificationObservation(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val packageName: String,
    val notificationId: Int,
    val kind: String,
    val postTimeMillis: Long,
    val observedAtMillis: Long,
    val observedElapsedMillis: Long,
)
