package com.geofencelab

import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.tan

internal object OfflineDownloadBudget {
    const val SAFE_TILE_COUNT = 2_500
    const val SAFE_RESOURCE_BYTES = 40_000_000L

    // Liberty currently provides one vector source through native zoom 14.
    fun estimatedTiles(south: Double, west: Double, north: Double, east: Double, minZoom: Int, maxZoom: Int): Long {
        val sourceMax = 14
        return (minZoom.coerceAtMost(sourceMax)..maxZoom.coerceAtMost(sourceMax)).sumOf { zoom ->
            val scale = 2.0.pow(zoom)
            fun x(lon: Double) = floor((lon + 180) / 360 * scale).toLong()
            fun y(lat: Double) = floor((1 - asinh(tan(Math.toRadians(lat))) / PI) / 2 * scale).toLong()
            (x(east) - x(west) + 1) * (y(south) - y(north) + 1)
        }
    }

    fun reached(tiles: Long, bytes: Long) = tiles >= SAFE_TILE_COUNT || bytes >= SAFE_RESOURCE_BYTES
}
