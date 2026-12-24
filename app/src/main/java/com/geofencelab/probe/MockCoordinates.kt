package com.geofencelab.probe

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

internal data class MockCoordinates(val latitude: Double, val longitude: Double) {
    companion object {
        fun parse(latitude: String, longitude: String): MockCoordinates? {
            val lat = latitude.trim().toDoubleOrNull() ?: return null
            val lon = longitude.trim().toDoubleOrNull() ?: return null
            return if (lat in -90.0..90.0 && lon in -180.0..180.0) MockCoordinates(lat, lon) else null
        }
    }

    fun offset(eastMeters: Double, northMeters: Double): MockCoordinates {
        val bearing = atan2(eastMeters, northMeters)
        val distance = kotlin.math.hypot(eastMeters, northMeters) / 6_371_000
        val lat = Math.toRadians(latitude)
        val lon = Math.toRadians(longitude)
        val targetLat = asin(
            (sin(lat) * cos(distance) + cos(lat) * sin(distance) * cos(bearing)).coerceIn(-1.0, 1.0),
        )
        val targetLon = lon + atan2(
            sin(bearing) * sin(distance) * cos(lat),
            cos(distance) - sin(lat) * sin(targetLat),
        )
        return MockCoordinates(Math.toDegrees(targetLat), (Math.toDegrees(targetLon) + 540) % 360 - 180)
    }
}
