package com.geofencelab.probe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MockCoordinatesTest {
    @Test
    fun validatesBothCoordinatesBeforeInjection() {
        assertNull(MockCoordinates.parse("NaN", "0"))
        assertNull(MockCoordinates.parse("0", "181"))
        assertNull(MockCoordinates.parse(" ", "-1"))
        assertEquals(MockCoordinates(12.5, -25.5), MockCoordinates.parse(" 12.5 ", "-25.5"))
    }

    @Test
    fun directionalMovementCoversRequestedDistanceAndWrapsAtAntimeridian() {
        val origin = MockCoordinates(0.0, 179.9999)
        val east = origin.offset(25.0, 0.0)
        assertTrue(east.longitude < -179.999)
        assertEquals(0.0, east.latitude, 1e-9)

        val north = MockCoordinates(0.0, 0.0).offset(0.0, 25.0)
        assertEquals(25.0, Math.toRadians(north.latitude) * 6_371_000, 1e-6)
        assertEquals(0.0, north.longitude, 1e-9)
    }
}
