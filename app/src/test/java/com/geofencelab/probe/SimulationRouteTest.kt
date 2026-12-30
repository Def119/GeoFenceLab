package com.geofencelab.probe

import org.junit.Assert.assertEquals
import org.junit.Test

class SimulationRouteTest {
    @Test
    fun totalsSegmentSpeedAndWaypointWaits() {
        val start = MockCoordinates(0.0, 0.0)
        val middle = start.offset(300.0, 0.0)
        val end = middle.offset(100.0, 0.0)
        val preview = previewRoute(listOf(
            RouteWaypoint(start, 50.0, 2),
            RouteWaypoint(middle, 36.0, 5),
            RouteWaypoint(end, waitSeconds = 3),
        ))
        assertEquals(400.0, preview.meters, 0.01)
        assertEquals(41.6, preview.seconds, 0.01)
    }
}
