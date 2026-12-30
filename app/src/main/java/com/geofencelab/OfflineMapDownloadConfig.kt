package com.geofencelab

/** Edit these values in a local checkout, then rebuild to customize map downloads. */
internal object OfflineMapDownloadConfig {
    const val DEFAULT_RADIUS_KM = 2
    val radiusOptionsKm = listOf(1, DEFAULT_RADIUS_KM).distinct().sorted()
    const val MIN_ZOOM = 13
    const val MAX_ZOOM = 16

    init {
        require(radiusOptionsKm.all { it > 0 })
        require(MIN_ZOOM in 0..22 && MAX_ZOOM in MIN_ZOOM..22)
    }
}
