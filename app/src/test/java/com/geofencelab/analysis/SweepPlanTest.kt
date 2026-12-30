package com.geofencelab.analysis

import com.geofencelab.experiment.FenceDefinition
import com.geofencelab.probe.MockCoordinates
import com.geofencelab.probe.RouteWaypoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SweepPlanTest {
    private val center = MockCoordinates(0.0, 0.0)
    private val fence = FenceDefinition("Fixture", 0.0, 0.0)
    private val route = listOf(RouteWaypoint(center.offset(-450.0, 0.0), waitSeconds = 2), RouteWaypoint(center, waitSeconds = 3))

    @Test fun buildsEveryCombinationAndAddsObservationOnlyAtTheEnd() {
        val cases = planSweep(route, listOf(fence), listOf(20.0, 50.0, 50.0), listOf(100, 150), 2, 10)
        assertEquals(8, cases.size)
        assertEquals(listOf(100, 150), cases.map { it.radius }.distinct())
        assertEquals(listOf(20.0, 50.0), cases.map { it.speed }.distinct())
        assertEquals(listOf(1, 2), cases.map { it.repetition }.distinct())
        assertEquals(listOf(2, 13), cases.last().points.map { it.waitSeconds })
        assertEquals(listOf(50.0, 50.0), cases.last().points.map { it.speedKmh })
        assertEquals(3, route.last().waitSeconds)
    }

    @Test fun refusesUncertainStartsAndOversizedSweeps() {
        assertThrows(IllegalArgumentException::class.java) {
            planSweep(route, listOf(fence), listOf(50.0), listOf(446), 1, 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            planSweep(route, listOf(fence), listOf(20.0, 50.0), listOf(100, 150), 7, 0)
        }
    }
}
