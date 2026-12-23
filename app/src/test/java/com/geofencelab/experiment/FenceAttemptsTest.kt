package com.geofencelab.experiment

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FenceAttemptsTest {
    @Test
    fun producesThreeUniqueIdsAndWrapsAtTheAntimeridian() {
        val attempts = fenceAttempts("trial", 0.0, 179.998)
        assertEquals(listOf("trial-A", "trial-B", "trial-C"), attempts.map { it.requestId })
        assertEquals(179.998, attempts[0].longitude, 0.000001)
        assertTrue(attempts[1].longitude < -179.99)
        assertEquals(600.0, Math.toRadians(attempts[2].longitude - attempts[1].longitude) * 6_371_000.0, 0.01)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonFiniteCoordinates() {
        fenceAttempts("trial", Double.NaN, 0.0)
    }
}
