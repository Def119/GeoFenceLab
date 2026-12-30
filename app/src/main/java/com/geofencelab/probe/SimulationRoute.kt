package com.geofencelab.probe

internal const val MAX_ROUTE_POINTS = 2_000

internal data class RouteWaypoint(
    val point: MockCoordinates,
    val speedKmh: Double = 50.0,
    val waitSeconds: Int = 0,
) {
    init {
        require(speedKmh in 0.1..300.0) { "Enter speed from 0.1 to 300 km/h." }
        require(waitSeconds in 0..86_400) { "Enter a wait from 0 to 86,400 seconds." }
    }
}

internal data class RoutePreview(val meters: Double, val seconds: Double)

internal fun previewRoute(points: List<RouteWaypoint>): RoutePreview {
    var meters = 0.0
    var seconds = points.sumOf { it.waitSeconds.toDouble() }
    points.zipWithNext().forEach { (from, to) ->
        val distance = from.point.distanceTo(to.point)
        meters += distance
        seconds += distance / (from.speedKmh / 3.6)
    }
    return RoutePreview(meters, seconds)
}
