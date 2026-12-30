package com.geofencelab.probe

import androidx.test.platform.app.InstrumentationRegistry
import com.geofencelab.WalkingMapPacks
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.maplibre.android.MapLibre
import org.maplibre.android.geometry.LatLng

class OfflineMapResumeTest {
    @Test fun resumesPausedRegionAfterConnectivityReturns() = runBlocking {
        val instrument = InstrumentationRegistry.getInstrumentation()
        assumeTrue(InstrumentationRegistry.getArguments().getString("testMapResume") == "true")
        check(instrument.targetContext.packageName.endsWith(".phase2observer"))
        lateinit var packs: WalkingMapPacks
        instrument.runOnMainSync { packs = WalkingMapPacks.get(instrument.targetContext) }
        withTimeout(10_000) { packs.state.first { !it.loading } }
        try {
            instrument.runOnMainSync {
                MapLibre.setConnected(false)
                packs.download(LatLng(51.5074, -0.1278), 1)
                packs.pause()
            }
            delay(1_500)
            val paused = packs.state.value
            check(paused.bounds != null && !paused.running && !paused.complete)
            instrument.runOnMainSync {
                MapLibre.setConnected(null)
                packs.resume()
            }
            val complete = withTimeout(100_000) { packs.state.first { it.complete } }
            check(complete.tiles > 0 && complete.bytes > 0)
            println("Offline map resume completed with ${complete.tiles} tiles and ${complete.bytes} bytes")
        } finally {
            instrument.runOnMainSync { MapLibre.setConnected(null); packs.pause() }
        }
    }
}
