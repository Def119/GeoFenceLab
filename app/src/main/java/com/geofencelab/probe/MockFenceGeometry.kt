package com.geofencelab.probe

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

private const val EARTH_RADIUS = 6_371_000.0
private const val NEAR_EDGE_METERS = 25.0

internal data class MockMapOffset(val east: Double, val north: Double)
internal data class MockFenceOverlay(
    val label: String,
    val center: MockCoordinates,
    val radiusMeters: Int,
) {
    fun distanceFromEdge(point: MockCoordinates): Double = center.distanceTo(point) - radiusMeters
}

internal enum class FenceProximity(val label: String) {
    INSIDE("Inside"), NEAR("Near edge"), OUTSIDE("Outside"),
}

internal fun fenceProximity(distanceFromEdge: Double): FenceProximity = when {
    abs(distanceFromEdge) <= NEAR_EDGE_METERS -> FenceProximity.NEAR
    distanceFromEdge < 0 -> FenceProximity.INSIDE
    else -> FenceProximity.OUTSIDE
}

internal fun MockCoordinates.distanceTo(target: MockCoordinates): Double {
    val from = Math.toRadians(latitude)
    val to = Math.toRadians(target.latitude)
    val deltaLon = Math.toRadians(target.longitude - longitude)
    val haversine = sin((to - from) / 2).let { it * it } +
        cos(from) * cos(to) * sin(deltaLon / 2).let { it * it }
    return 2 * EARTH_RADIUS * asin(sqrt(haversine.coerceIn(0.0, 1.0)))
}

internal fun MockCoordinates.offsetTo(target: MockCoordinates): MockMapOffset {
    val from = Math.toRadians(latitude)
    val to = Math.toRadians(target.latitude)
    val deltaLon = Math.toRadians(target.longitude - longitude)
    val bearing = atan2(sin(deltaLon) * cos(to), cos(from) * sin(to) - sin(from) * cos(to) * cos(deltaLon))
    val distance = distanceTo(target)
    return MockMapOffset(distance * sin(bearing), distance * cos(bearing))
}
