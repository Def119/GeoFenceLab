package com.geofencelab.experiment

import android.os.SystemClock

internal data class RecorderTime(val wallMillis: Long, val elapsedMillis: Long)

internal fun interface RecorderClock {
    fun now(): RecorderTime
}

internal object AndroidRecorderClock : RecorderClock {
    override fun now() = RecorderTime(System.currentTimeMillis(), SystemClock.elapsedRealtime())
}

internal const val RETENTION_DAYS = 30
internal const val RETENTION_MILLIS = RETENTION_DAYS * 24 * 60 * 60 * 1_000L
