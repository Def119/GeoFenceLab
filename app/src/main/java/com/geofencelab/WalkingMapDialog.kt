package com.geofencelab

import android.Manifest
import android.annotation.SuppressLint
import android.net.ConnectivityManager
import android.os.Bundle
import android.view.MotionEvent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Switch
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.geofencelab.experiment.TrailPoint
import com.geofencelab.experiment.hasFineLocation
import com.geofencelab.probe.MockCoordinates
import com.geofencelab.probe.MockFenceOverlay
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

internal class MapFocus(val point: MockCoordinates)

@Composable
internal fun WalkingMapDialog(
    fences: List<MockFenceOverlay>,
    position: MockCoordinates? = null,
    trail: List<TrailPoint> = emptyList(),
    waypoints: List<MockCoordinates> = emptyList(),
    onPlace: ((Double, Double) -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    focus: MapFocus? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val packs = remember(context) { WalkingMapPacks.get(context) }
    val pack by packs.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val view = remember(context) {
        object : MapView(context) {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                val handled = super.dispatchTouchEvent(event)
                if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
                return handled
            }
        }.apply { onCreate(Bundle()) }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var styled by remember { mutableStateOf(false) }
    var baseLayers by remember { mutableStateOf<List<String>>(emptyList()) }
    var fallback by remember { mutableStateOf(false) }
    var outsideOfflineArea by remember { mutableStateOf(false) }
    var localZoom by remember { mutableStateOf(false) }
    var initialCameraSet by remember { mutableStateOf(false) }
    var radiusKm by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(OfflineMapDownloadConfig.DEFAULT_RADIUS_KM) }
    var fix by remember { mutableStateOf<MockCoordinates?>(null) }
    var locating by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    var showBasemap by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(true) }
    val place by rememberUpdatedState(onPlace)
    val basemapVisible by rememberUpdatedState(showBasemap)
    val offlineBounds by rememberUpdatedState(pack.bounds.takeIf { pack.complete })

    @SuppressLint("MissingPermission")
    fun locate() {
        if (!hasFineLocation(context) || locating) return
        locating = true
        note = null
        scope.launch {
            val token = CancellationTokenSource()
            try {
                val request = CurrentLocationRequest.Builder().setPriority(Priority.PRIORITY_HIGH_ACCURACY)
                    .setMaxUpdateAgeMillis(0).setDurationMillis(12_000).build()
                val found = LocationServices.getFusedLocationProviderClient(context).getCurrentLocation(request, token.token).await()
                if (found == null) {
                    note = "No fresh location fix. Pan the map or try again outdoors."
                } else {
                    fix = MockCoordinates(found.latitude, found.longitude)
                    note = if (found.hasAccuracy()) "Location accuracy ±${found.accuracy.toInt()} m" else "Location accuracy unavailable"
                    map?.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(found.latitude, found.longitude), 15.0))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                note = "Could not get current location."
            } finally {
                token.cancel()
                locating = false
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasFineLocation(context)) locate() else note = "Allow precise location to center the map."
    }
    DisposableEffect(view, lifecycle) {
        var started = false
        var resumed = false
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> { view.onStart(); started = true }
                Lifecycle.Event.ON_RESUME -> { view.onResume(); resumed = true }
                Lifecycle.Event.ON_PAUSE -> { view.onPause(); resumed = false }
                Lifecycle.Event.ON_STOP -> { view.onStop(); started = false }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        view.getMapAsync { loaded ->
            map = loaded
            loaded.addOnCameraIdleListener {
                localZoom = loaded.cameraPosition.zoom >= 12.0
                val connectivity = context.getSystemService(ConnectivityManager::class.java)
                val target = loaded.cameraPosition.target
                outsideOfflineArea = connectivity.activeNetwork == null && target != null &&
                    offlineBounds?.contains(target) == false
                if (!basemapVisible || fallback || outsideOfflineArea) updateWalkingGrid(loaded)
            }
            loaded.addOnMapClickListener {
                place?.invoke(it.latitude, it.longitude)
                place != null
            }
            fun configure(style: Style) {
                baseLayers = style.layers.filter { it.visibility.value != "none" }.map { it.id }
                style.addLayer(BackgroundLayer("walking-grid-background")
                    .withProperties(backgroundColor("#F3EFF5"), visibility("none")))
                style.addSource(GeoJsonSource("walking-grid"))
                style.addLayer(LineLayer("walking-grid-lines", "walking-grid")
                    .withProperties(lineColor("#D9D2DF"), lineWidth(1f), visibility("none")))
                style.addSource(GeoJsonSource("walking-fences"))
                style.addSource(GeoJsonSource("walking-fence-centers"))
                style.addSource(GeoJsonSource("walking-position"))
                style.addSource(GeoJsonSource("walking-selection"))
                style.addSource(GeoJsonSource("walking-trail"))
                style.addSource(GeoJsonSource("walking-waypoints"))
                style.addLayer(FillLayer("walking-fence-fill", "walking-fences")
                    .withProperties(fillColor("#7056A8"), fillOpacity(0.20f), fillOutlineColor("#503288")))
                style.addLayer(CircleLayer("walking-fence-center-dot", "walking-fence-centers")
                    .withProperties(circleRadius(4f), circleColor("#503288"), circleStrokeColor("#FFFFFF"), circleStrokeWidth(1.5f)))
                style.addLayer(LineLayer("walking-trail-line", "walking-trail")
                    .withProperties(lineColor("#503288"), lineWidth(3f)))
                style.addLayer(CircleLayer("walking-waypoint-dot", "walking-waypoints")
                    .withProperties(circleRadius(3f), circleColor("#503288"), circleStrokeColor("#FFFFFF"), circleStrokeWidth(1f)))
                style.addLayer(CircleLayer("walking-selection-ring", "walking-selection")
                    .withProperties(circleRadius(9f), circleColor("#7056A8"), circleStrokeColor("#FFFFFF"), circleStrokeWidth(3f)))
                style.addLayer(CircleLayer("walking-position-dot", "walking-position")
                    .withProperties(circleRadius(6f), circleColor("#503288"), circleStrokeColor("#FFFFFF"), circleStrokeWidth(2f)))
                styled = true
            }
            view.addOnDidFailLoadingMapListener {
                if (!styled && !fallback) {
                    fallback = true
                    loaded.setStyle(Style.Builder().fromJson(
                        """{"version":8,"sources":{},"layers":[{"id":"background","type":"background","paint":{"background-color":"#f3eff5"}}]}"""
                    ), ::configure)
                }
            }
            loaded.setStyle(Style.Builder().fromUri(WALKING_MAP_STYLE), ::configure)
        }
        onDispose {
            lifecycle.removeObserver(observer)
            if (resumed) view.onPause()
            if (started) view.onStop()
            view.onDestroy()
        }
    }
    LaunchedEffect(map, pack.loading) {
        val loaded = map ?: return@LaunchedEffect
        if (pack.loading || initialCameraSet) return@LaunchedEffect
        initialCameraSet = true
        if (focus != null) return@LaunchedEffect
        val initial = pack.bounds?.center ?: fences.firstOrNull()?.center?.let { LatLng(it.latitude, it.longitude) }
            ?: waypoints.firstOrNull()?.let { LatLng(it.latitude, it.longitude) }
            ?: position?.let { LatLng(it.latitude, it.longitude) } ?: LatLng(0.0, 0.0)
        val zoom = if (pack.bounds != null || fences.isNotEmpty() || waypoints.isNotEmpty() || position != null) 15.0 else 2.0
        loaded.moveCamera(CameraUpdateFactory.newLatLngZoom(initial, zoom))
    }
    LaunchedEffect(map, focus) {
        val loaded = map ?: return@LaunchedEffect
        val point = focus?.point ?: return@LaunchedEffect
        val zoom = loaded.cameraPosition.zoom.coerceIn(15.0, 17.0)
        loaded.animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(point.latitude, point.longitude), zoom))
    }
    LaunchedEffect(styled, focus) {
        if (!styled) return@LaunchedEffect
        val selected = focus?.point?.let { Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude)) }
        map?.style?.getSourceAs<GeoJsonSource>("walking-selection")?.setGeoJson(
            FeatureCollection.fromFeatures(listOfNotNull(selected)),
        )
    }
    LaunchedEffect(styled, fences, position, fix, trail, waypoints) {
        if (!styled) return@LaunchedEffect
        val style = map?.style ?: return@LaunchedEffect
        val circles = fences.map { fence ->
            val ring = (0..64).map { index ->
                val angle = index * 2 * Math.PI / 64
                val coordinate = fence.center.offset(fence.radiusMeters * kotlin.math.cos(angle),
                    fence.radiusMeters * kotlin.math.sin(angle))
                Point.fromLngLat(coordinate.longitude, coordinate.latitude)
            }.toMutableList()
            ring[ring.lastIndex] = ring.first()
            Feature.fromGeometry(Polygon.fromLngLats(listOf(ring)))
        }
        style.getSourceAs<GeoJsonSource>("walking-fences")?.setGeoJson(FeatureCollection.fromFeatures(circles))
        style.getSourceAs<GeoJsonSource>("walking-fence-centers")?.setGeoJson(FeatureCollection.fromFeatures(
            fences.map { Feature.fromGeometry(Point.fromLngLat(it.center.longitude, it.center.latitude)) },
        ))
        val waypointPoints = waypoints.map { Point.fromLngLat(it.longitude, it.latitude) }
        style.getSourceAs<GeoJsonSource>("walking-waypoints")?.setGeoJson(FeatureCollection.fromFeatures(
            waypointPoints.map { Feature.fromGeometry(it) },
        ))
        val line = waypointPoints.ifEmpty { trail.map { Point.fromLngLat(it.longitude, it.latitude) } }
        style.getSourceAs<GeoJsonSource>("walking-trail")?.setGeoJson(FeatureCollection.fromFeatures(
            if (line.size >= 2) listOf(Feature.fromGeometry(LineString.fromLngLats(line))) else emptyList(),
        ))
        val point = (position ?: fix)?.let { LatLng(it.latitude, it.longitude) }
        style.getSourceAs<GeoJsonSource>("walking-position")?.setGeoJson(FeatureCollection.fromFeatures(
            point?.let { listOf(Feature.fromGeometry(Point.fromLngLat(it.longitude, it.latitude))) }.orEmpty(),
        ))
    }

    LaunchedEffect(styled, showBasemap, fallback, outsideOfflineArea) {
        if (!styled) return@LaunchedEffect
        val loaded = map ?: return@LaunchedEffect
        val style = loaded.style ?: return@LaunchedEffect
        val showTiles = showBasemap && !fallback && !outsideOfflineArea
        style.layers.filter { it.id in baseLayers }.forEach {
            it.setProperties(visibility(if (showTiles) "visible" else "none"))
        }
        listOf("walking-grid-background", "walking-grid-lines").forEach {
            style.getLayer(it)?.setProperties(visibility(if (showTiles) "none" else "visible"))
        }
        if (!showTiles) updateWalkingGrid(loaded)
    }
    val content: @Composable () -> Unit = {
        Column(
            if (onClose == null) Modifier.fillMaxWidth() else Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                onClose?.let { TextButton(onClick = it) { Text("Back") } }
                Text("Basemap")
                Switch(checked = showBasemap, onCheckedChange = { showBasemap = it },
                    modifier = Modifier.semantics { contentDescription = "Show basemap" })
            }
            Box(modifier.then(if (onClose == null) Modifier.fillMaxWidth().height(300.dp) else Modifier.fillMaxWidth().weight(1f))) {
                AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
                FloatingActionButton(
                    onClick = {
                        if (hasFineLocation(context)) locate()
                        else permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                    },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp)
                        .semantics { contentDescription = "Current location" },
                ) {
                    MapTargetIcon(24.dp)
                }
            }
                Text("OpenFreeMap • © OpenMapTiles • © OpenStreetMap contributors", style = MaterialTheme.typography.bodySmall)
                if (fallback) Text("Basemap unavailable. You can still place and view fences.")
                if (outsideOfflineArea) Text("Outside the saved map area. Showing the grid.")
                if (fences.isNotEmpty()) Text(fences.take(3).joinToString(" · ") { "${it.label} ${it.radiusMeters} m" })
                note?.let { Text(it) }
                val status = when {
                    pack.loading -> "Reading saved map"
                    pack.complete -> "Ready offline"
                    pack.running -> "Downloading walking area"
                    pack.bounds != null -> "Download incomplete"
                    else -> "Area: $radiusKm km radius · zoom ${OfflineMapDownloadConfig.MIN_ZOOM}–${OfflineMapDownloadConfig.MAX_ZOOM}"
                }
                Text(if (pack.bounds == null) status else
                    "$status · ${pack.tiles} tiles · ${"%.2f".format(java.util.Locale.ROOT, pack.bytes / 1_000_000.0)} MB")
                pack.message?.let { Text(it) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (pack.bounds == null) {
                        OfflineMapDownloadConfig.radiusOptionsKm.forEach { radius ->
                            FilterChip(selected = radiusKm == radius, onClick = { radiusKm = radius },
                                label = { Text("$radius km") })
                        }
                        Button(onClick = { map?.cameraPosition?.target?.let { packs.download(it, radiusKm) } },
                            enabled = !pack.loading && styled && !fallback && localZoom) {
                            Text("Download local area")
                        }
                    } else if (pack.running) {
                        OutlinedButton(onClick = packs::pause) { Text("Pause download") }
                    } else {
                        if (!pack.complete) OutlinedButton(onClick = packs::resume, enabled = !pack.loading && !OfflineDownloadBudget.reached(pack.tiles, pack.bytes)) { Text("Resume download") }
                        val savedBounds = pack.bounds
                        if (pack.complete && savedBounds != null) TextButton(onClick = {
                            map?.moveCamera(CameraUpdateFactory.newLatLngBounds(savedBounds, 32))
                        }) { Text("Fit offline area") }
                        TextButton(onClick = packs::remove, enabled = !pack.loading) { Text("Remove offline area") }
                    }
                }
        }
    }
    if (onClose == null) content() else Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) { Surface { content() } }
}

private fun updateWalkingGrid(map: MapLibreMap) {
    val bounds = map.projection.visibleRegion.latLngBounds
    val west = bounds.longitudeWest
    val east = bounds.longitudeEast
    val south = bounds.latitudeSouth
    val north = bounds.latitudeNorth
    val lines = if (west < east && south < north) buildList {
        for (index in 1..4) {
            val lon = west + (east - west) * index / 5
            val lat = south + (north - south) * index / 5
            add(Feature.fromGeometry(LineString.fromLngLats(listOf(Point.fromLngLat(lon, south), Point.fromLngLat(lon, north)))))
            add(Feature.fromGeometry(LineString.fromLngLats(listOf(Point.fromLngLat(west, lat), Point.fromLngLat(east, lat)))))
        }
    } else emptyList()
    map.style?.getSourceAs<GeoJsonSource>("walking-grid")?.setGeoJson(FeatureCollection.fromFeatures(lines))
}

@Composable
internal fun MapTargetIcon(iconSize: Dp = 20.dp) {
    val color = LocalContentColor.current
    Canvas(Modifier.size(iconSize)) {
        val radius = size.minDimension * 0.30f
        val stroke = 1.8.dp.toPx()
        drawCircle(color, radius, style = Stroke(stroke))
        drawCircle(color, radius * 0.4f)
        listOf(Offset(1f, 0f), Offset(-1f, 0f), Offset(0f, 1f), Offset(0f, -1f)).forEach { direction ->
            drawLine(color, center + direction * radius, center + direction * (size.minDimension * 0.47f), stroke)
        }
    }
}
