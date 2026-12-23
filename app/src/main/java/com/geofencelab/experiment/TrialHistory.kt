package com.geofencelab.experiment

internal data class TrialCounts(
    val enter: Int,
    val exit: Int,
    val dwell: Int,
    val errors: Int,
    val unknown: Int,
    val fixes: Int,
    val notifications: Int,
) {
    val total: Int get() = enter + exit + dwell + errors + unknown + fixes + notifications
}

internal data class TimelineEvent(
    val source: String,
    val eventId: Long,
    val wallMillis: Long,
    val elapsedMillis: Long,
    val latitude: Double?,
    val longitude: Double?,
    val accuracy: Float?,
    val transition: Int?,
    val errorCode: Int?,
    val requestIds: String?,
    val fixWallMillis: Long?,
    val mock: Boolean?,
    val packageName: String?,
    val kind: String?,
    val notificationId: Int?,
) {
    val key: String get() = "$source-$eventId"
}

internal data class TrailPoint(val latitude: Double, val longitude: Double)
