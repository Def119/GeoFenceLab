package com.geofencelab.analysis

import com.geofencelab.experiment.FenceDefinition
import com.geofencelab.probe.RouteWaypoint
import com.geofencelab.probe.distanceTo
import com.geofencelab.probe.MockCoordinates

internal data class SweepCase(val speed: Double, val radius: Int, val repetition: Int, val points: List<RouteWaypoint>) {
    val label: String get() = "$speed km/h · $radius m · Repeat $repetition"
}

internal fun planSweep(
    points: List<RouteWaypoint>,
    fences: List<FenceDefinition>,
    speeds: List<Double>,
    radii: List<Int>,
    repetitions: Int,
    observationSeconds: Int,
): List<SweepCase> {
    require(points.size >= 2) { "Draw or load a route with at least two waypoints." }
    require(fences.isNotEmpty()) { "Add a fence draft or use the last trial's fences." }
    require(speeds.isNotEmpty() && speeds.all { it in 0.1..300.0 }) { "Enter speeds from 0.1 to 300 km/h." }
    require(radii.isNotEmpty() && radii.all { it in 1..100_000 }) { "Enter radii from 1 to 100,000 m." }
    require(repetitions in 1..10) { "Enter 1 to 10 repetitions." }
    require(observationSeconds in 0..360) { "Enter an observation hold from 0 to 360 seconds." }
    require(points.last().waitSeconds + observationSeconds <= 86_400) { "The final wait and observation hold exceed 24 hours." }
    val uniqueSpeeds = speeds.distinct()
    val uniqueRadii = radii.distinct()
    require(uniqueSpeeds.size.toLong() * uniqueRadii.size * repetitions <= 24) { "Keep the sweep to 24 trials or fewer." }
    require(fences.all { fence ->
        points.first().point.distanceTo(MockCoordinates(fence.latitude, fence.longitude)) - 5 > uniqueRadii.max()
    }) { "Move the first waypoint outside every selected fence radius, with at least 5 m of clearance." }
    return uniqueRadii.flatMap { radius ->
        uniqueSpeeds.flatMap { speed ->
            val route = points.mapIndexed { index, point ->
                point.copy(speedKmh = speed, waitSeconds = point.waitSeconds + if (index == points.lastIndex) observationSeconds else 0)
            }
            (1..repetitions).map { SweepCase(speed, radius, it, route) }
        }
    }
}
