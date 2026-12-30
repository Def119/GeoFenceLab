package com.geofencelab.probe

import androidx.test.platform.app.InstrumentationRegistry
import com.geofencelab.OpenFreeMapQuota
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class OpenFreeMapQuotaTest {
    @Test fun preservesTileAndByteLimitsAfterPauseAndRecreation() {
        val prefs = InstrumentationRegistry.getInstrumentation().targetContext
            .getSharedPreferences("quota_boundary_test", 0)
        val quota = OpenFreeMapQuota(prefs)
        quota.create(42)
        assertTrue(quota.activate(42))
        val tile = "/planet/20261227_080001_pt/16/32768/32768.pbf"
        assertTrue(OpenFreeMapQuota.isTile(tile))
        assertEquals(42L, quota.claim("/fonts/example/0-255.pbf"))
        assertEquals(0, prefs.getInt("tiles", -1))
        quota.reserve(42, 49_999_999)
        assertTrue(prefs.edit().putInt("tiles", 2_999).commit())
        quota.pause()

        val resumed = OpenFreeMapQuota(prefs)
        assertTrue(resumed.activate(42))
        assertEquals(42L, resumed.claim(tile))
        assertThrows(IOException::class.java) { resumed.claim(tile) }
        assertEquals(1L, resumed.reserve(42, 2))
        assertThrows(IOException::class.java) { resumed.reserve(42, 1) }
        assertEquals(3_000, prefs.getInt("tiles", -1))
        assertEquals(50_000_000L, prefs.getLong("bytes", -1))
        assertFalse(OpenFreeMapQuota(prefs).activate(42))
    }
}
