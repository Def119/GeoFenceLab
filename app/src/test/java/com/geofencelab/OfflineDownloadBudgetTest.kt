package com.geofencelab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineDownloadBudgetTest {
    @Test fun zoomAboveNativeSourceDoesNotMultiplyEstimatedTiles() {
        val expected = OfflineDownloadBudget.estimatedTiles(0.0, 0.0, 0.036, 0.036, 13, 14)
        assertEquals(expected, OfflineDownloadBudget.estimatedTiles(0.0, 0.0, 0.036, 0.036, 13, 16))
        assertTrue(expected > 0)
    }

    @Test fun rejectsOversizedAreaAndStopsRetriesAtBudget() {
        val oversized = OfflineDownloadBudget.estimatedTiles(-5.0, -5.0, 5.0, 5.0, 13, 16)
        assertTrue(OfflineDownloadBudget.reached(oversized, 0))
        assertFalse(OfflineDownloadBudget.reached(2_499, 39_999_999))
        assertTrue(OfflineDownloadBudget.reached(2_500, 0))
        assertTrue(OfflineDownloadBudget.reached(8, 40_000_000))
    }
}
