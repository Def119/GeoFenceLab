package com.geofencelab

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import org.maplibre.android.MapLibre
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition
import kotlin.math.cos

internal const val WALKING_MAP_STYLE = "https://tiles.openfreemap.org/styles/liberty"


internal data class WalkingPackState(
    val loading: Boolean = true,
    val running: Boolean = false,
    val complete: Boolean = false,
    val bounds: LatLngBounds? = null,
    val tiles: Long = 0,
    val bytes: Long = 0,
    val message: String? = null,
)

/** Owns the MapLibre cache independently of any map view. Call from the main thread. */
internal class WalkingMapPacks private constructor(context: Context) {
    private val app = context.applicationContext
    private val mutableState = MutableStateFlow(WalkingPackState())
    val state = mutableState.asStateFlow()
    private var region: OfflineRegion? = null
    private val manager: OfflineManager
    private val quota = OpenFreeMapQuota(app.getSharedPreferences("walking-map-quota", Context.MODE_PRIVATE))

    init {
        MapLibre.getInstance(app)
        // Preserve the SDK's offline scheduler and bound HTTP concurrency independently.
        HttpRequestUtil.setOkHttpClient(OkHttpClient.Builder()
            .dispatcher(Dispatcher().apply { maxRequests = 4; maxRequestsPerHost = 4 })
            .addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("User-Agent", "GeoFenceLab Android (com.geofencelab)").build())
            }.addNetworkInterceptor(quota).build())
        manager = OfflineManager.getInstance(app)
        manager.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(offlineRegions: Array<OfflineRegion>?) {
                val saved = offlineRegions.orEmpty().firstOrNull { it.metadata.contentEquals(metadata) }
                if (saved == null) mutableState.value = WalkingPackState(loading = false) else attach(saved, false)
            }
            override fun onError(error: String) {
                mutableState.value = WalkingPackState(loading = false, message = "Could not read saved map areas.")
            }
        })
    }

    fun download(center: LatLng, radiusKm: Int) {
        require(radiusKm in OfflineMapDownloadConfig.radiusOptionsKm)
        if (mutableState.value.loading || mutableState.value.running || region != null) return
        val latitudeDelta = radiusKm * 1_000.0 / 111_195.0
        val longitudeDelta = latitudeDelta / cos(Math.toRadians(center.latitude))
        if (kotlin.math.abs(center.latitude) + latitudeDelta > 80 || kotlin.math.abs(center.longitude) + longitudeDelta >= 180) {
            mutableState.value = mutableState.value.copy(message = "Choose an area farther from the poles or the date line.")
            return
        }
        val bounds = LatLngBounds.from(center.latitude + latitudeDelta, center.longitude + longitudeDelta,
            center.latitude - latitudeDelta, center.longitude - longitudeDelta)
        val estimate = OfflineDownloadBudget.estimatedTiles(bounds.latitudeSouth, bounds.longitudeWest,
            bounds.latitudeNorth, bounds.longitudeEast, OfflineMapDownloadConfig.MIN_ZOOM, OfflineMapDownloadConfig.MAX_ZOOM)
        if (OfflineDownloadBudget.reached(estimate, 0)) {
            mutableState.value = mutableState.value.copy(message = "This area is too large for an offline download.")
            return
        }
        mutableState.value = WalkingPackState(loading = false, running = true, bounds = bounds)
        val definition = OfflineTilePyramidRegionDefinition(WALKING_MAP_STYLE, bounds, OfflineMapDownloadConfig.MIN_ZOOM.toDouble(), OfflineMapDownloadConfig.MAX_ZOOM.toDouble(), 1f, false)
        manager.createOfflineRegion(definition, metadata, object : OfflineManager.CreateOfflineRegionCallback {
            override fun onCreate(offlineRegion: OfflineRegion) {
                val trackingReady = runCatching { quota.create(offlineRegion.id) }.isSuccess
                attach(offlineRegion, trackingReady && mutableState.value.running)
            }
            override fun onError(error: String) {
                mutableState.value = WalkingPackState(loading = false, message = "Could not start map download.")
            }
        })
    }

    fun resume() {
        val saved = region ?: return
        val current = mutableState.value
        if (!current.loading && !current.running && !current.complete &&
            !OfflineDownloadBudget.reached(current.tiles, current.bytes)
        ) attach(saved, true)
    }

    private fun attach(saved: OfflineRegion, start: Boolean) {
        region = saved
        val bounds = (saved.definition as OfflineTilePyramidRegionDefinition).bounds
        mutableState.value = mutableState.value.copy(loading = false, running = start, bounds = bounds, message = null)
        fun update(status: OfflineRegionStatus) {
            if (region !== saved) return
            // Leave headroom for requests already in flight and non-tile resources.
            val guardReached = OfflineDownloadBudget.reached(status.completedTileCount, status.completedResourceSize)
            if (status.isComplete || guardReached) {
                saved.setDownloadState(OfflineRegion.STATE_INACTIVE)
                quota.pause()
            }
            mutableState.value = WalkingPackState(loading = false,
                running = start && !status.isComplete && !guardReached && mutableState.value.running,
                complete = status.isComplete && !guardReached, bounds = bounds,
                tiles = status.completedTileCount, bytes = status.completedResourceSize,
                message = if (guardReached) "Download stopped near the provider budget. Remove this area and try another."
                    else mutableState.value.message)
        }
        fun failed() {
            saved.setDownloadState(OfflineRegion.STATE_INACTIVE)
            quota.pause()
            mutableState.value = mutableState.value.copy(running = false,
                message = if (quota.exhausted(saved.id)) "Offline download limit reached. Remove this area and choose a smaller one."
                else "Download paused. Check your connection and retry.")
        }
        saved.setObserver(object : OfflineRegion.OfflineRegionObserver {
            override fun onStatusChanged(status: OfflineRegionStatus) = update(status)
            override fun onError(error: OfflineRegionError) = failed()
            override fun mapboxTileCountLimitExceeded(limit: Long) = failed()
        })
        saved.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
            override fun onStatus(status: OfflineRegionStatus?) {
                if (status == null) { failed(); return }
                update(status)
                if (region === saved && mutableState.value.running) {
                    if (quota.activate(saved.id)) saved.setDownloadState(OfflineRegion.STATE_ACTIVE)
                    else mutableState.value = mutableState.value.copy(running = false,
                        message = "Download cannot resume within the provider budget. Remove this area and try again.")
                }
            }
            override fun onError(error: String?) = failed()
        })
    }

    fun pause() {
        region?.setDownloadState(OfflineRegion.STATE_INACTIVE)
        quota.pause()
        mutableState.value = mutableState.value.copy(running = false)
    }

    fun remove() {
        val saved = region ?: return
        pause()
        mutableState.value = mutableState.value.copy(loading = true)
        saved.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
            override fun onDelete() {
                region = null
                mutableState.value = WalkingPackState(loading = false)
            }
            override fun onError(error: String) {
                mutableState.value = mutableState.value.copy(loading = false, message = "Could not remove the map area.")
            }
        })
    }

    companion object {
        private val metadata = "geofencelab-walking-map-v1".encodeToByteArray()
        private var instance: WalkingMapPacks? = null
        fun get(context: Context) = instance ?: WalkingMapPacks(context).also { instance = it }
    }
}
