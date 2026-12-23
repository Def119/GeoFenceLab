package com.geofencelab

import org.junit.Assert.assertEquals
import org.junit.Test

class BuildConfigTest {
    @Test
    fun applicationUsesItsOwnPackageId() {
        assertEquals("com.geofencelab", BuildConfig.APPLICATION_ID)
    }
}
