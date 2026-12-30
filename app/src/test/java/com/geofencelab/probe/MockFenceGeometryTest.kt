package com.geofencelab.probe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MockFenceGeometryTest {
    @Test
    fun classifiesPointsUsingTheFenceRadiusAndBoundaryBuffer() {
        val center = MockCoordinates(0.0, 179.999)
        val fence = MockFenceOverlay("Fixture", center, 150)
        assertEquals(FenceProximity.INSIDE, fenceProximity(fence.distanceFromEdge(center.offset(100.0, 0.0))))
        assertEquals(FenceProximity.NEAR, fenceProximity(fence.distanceFromEdge(center.offset(140.0, 0.0))))
        assertEquals(FenceProximity.NEAR, fenceProximity(fence.distanceFromEdge(center.offset(160.0, 0.0))))
        assertEquals(FenceProximity.OUTSIDE, fenceProximity(fence.distanceFromEdge(center.offset(200.0, 0.0))))
    }

    @Test
    fun mapProjectionAgreesWithTapAcrossAntimeridian() {
        val anchor = MockCoordinates(35.0, 179.999)
        val point = anchor.offset(200.0, -80.0)
        assertTrue(point.longitude < 0)
        val offset = anchor.offsetTo(point)
        assertEquals(200.0, offset.east, 0.001)
        assertEquals(-80.0, offset.north, 0.001)
    }
}
