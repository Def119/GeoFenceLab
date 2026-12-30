package com.geofencelab

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.geofencelab.experiment.FenceAttempt
import com.geofencelab.experiment.TimelineEvent
import com.geofencelab.experiment.TrailPoint
import kotlin.math.cos
import kotlin.math.min

private data class PlotPoint(val east: Double, val north: Double)
private data class PlotFence(val id: String, val point: PlotPoint, val radius: Int)
private data class PlotEvent(val event: TimelineEvent, val point: PlotPoint)
private data class MapGeometry(
    val fences: List<PlotFence>,
    val trail: List<PlotPoint>,
    val events: List<PlotEvent>,
    val center: PlotPoint,
    val width: Double,
    val height: Double,
) {
    fun scale(w: Float, h: Float) = min(w * 0.85 / width, h * 0.85 / height)

    fun pixel(point: PlotPoint, w: Float, h: Float): Offset {
        val scale = scale(w, h)
        return Offset(
            w / 2 + ((point.east - center.east) * scale).toFloat(),
            h / 2 - ((point.north - center.north) * scale).toFloat(),
        )
    }
}

private fun geometry(fences: List<FenceAttempt>, trail: List<TrailPoint>, events: List<TimelineEvent>): MapGeometry {
    val anchor = trail.firstOrNull() ?: fences.firstOrNull()?.let { TrailPoint(it.latitude, it.longitude) }
        ?: events.firstNotNullOfOrNull {
            if (it.latitude != null && it.longitude != null) TrailPoint(it.latitude, it.longitude) else null
        } ?: TrailPoint(0.0, 0.0)
    val meters = 111_195.0
    val eastScale = meters * cos(Math.toRadians(anchor.latitude)).coerceAtLeast(0.001)
    fun project(lat: Double, lon: Double) = PlotPoint(
        ((lon - anchor.longitude + 540) % 360 - 180) * eastScale,
        (lat - anchor.latitude) * meters,
    )
    val circles = fences.map { PlotFence(it.requestId, project(it.latitude, it.longitude), it.radiusMeters) }
    val centers = circles.associate { it.id to it.point }
    val path = trail.map { project(it.latitude, it.longitude) }
    val markers = events.mapNotNull { event ->
        val point = if (event.latitude != null && event.longitude != null) {
            project(event.latitude, event.longitude)
        } else {
            eventFenceIds(event).firstNotNullOfOrNull(centers::get)
        }
        point?.let { PlotEvent(event, it) }
    }
    val points = path + markers.map { it.point } + circles.flatMap {
        listOf(
            PlotPoint(it.point.east - it.radius, it.point.north - it.radius),
            PlotPoint(it.point.east + it.radius, it.point.north + it.radius),
        )
    }
    val left = points.minOfOrNull { it.east } ?: 0.0
    val right = points.maxOfOrNull { it.east } ?: 0.0
    val bottom = points.minOfOrNull { it.north } ?: 0.0
    val top = points.maxOfOrNull { it.north } ?: 0.0
    return MapGeometry(
        circles, path, markers, PlotPoint((left + right) / 2, (bottom + top) / 2),
        (right - left).coerceAtLeast(50.0), (top - bottom).coerceAtLeast(50.0),
    )
}

@Composable
internal fun TrialHistoryMap(
    fences: List<FenceAttempt>,
    trail: List<TrailPoint>,
    events: List<TimelineEvent>,
    focused: String?,
    onSelect: (TimelineEvent) -> Unit,
) {
    val map = remember(fences, trail, events) { geometry(fences, trail, events) }
    val selection by rememberUpdatedState(onSelect)
    val background = MaterialTheme.colorScheme.surfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant
    val fenceColor = MaterialTheme.colorScheme.primary
    val trailColor = MaterialTheme.colorScheme.tertiary
    val focus = MaterialTheme.colorScheme.onSurface
    val selectedFences = remember(events, focused) { events.find { it.key == focused }?.let(::eventFenceIds).orEmpty() }
    Canvas(
        Modifier.fillMaxWidth().height(164.dp)
            .semantics { contentDescription = "Offline trial map showing fence circles, a sampled trail and events on this page" }
            .pointerInput(map) {
                detectTapGestures { point ->
                    fun distance(marker: PlotEvent) =
                        (map.pixel(marker.point, size.width.toFloat(), size.height.toFloat()) - point).getDistance()
                    val closest = map.events.minByOrNull(::distance)
                    if (closest != null && distance(closest) <= 24.dp.toPx()) selection(closest.event)
                }
            },
    ) {
        drawRect(background)
        for (i in 1..4) {
            val x = size.width * i / 5
            val y = size.height * i / 5
            drawLine(grid, Offset(x, 0f), Offset(x, size.height))
            drawLine(grid, Offset(0f, y), Offset(size.width, y))
        }
        val scale = map.scale(size.width, size.height)
        map.fences.forEach { fence ->
            val point = map.pixel(fence.point, size.width, size.height)
            val radius = (fence.radius * scale).toFloat()
            val color = if (fence.id in selectedFences) focus else fenceColor
            drawCircle(color.copy(alpha = 0.12f), radius, point)
            drawCircle(color, radius, point, style = Stroke(2.dp.toPx()))
        }
        if (map.trail.size > 1) {
            val path = Path()
            map.trail.forEachIndexed { i, point ->
                val pixel = map.pixel(point, size.width, size.height)
                if (i == 0) path.moveTo(pixel.x, pixel.y) else path.lineTo(pixel.x, pixel.y)
            }
            drawPath(path, trailColor, style = Stroke(2.dp.toPx()))
        }
        map.events.forEach { marker ->
            val point = map.pixel(marker.point, size.width, size.height)
            drawCircle(if (marker.event.source == "fix") trailColor else fenceColor, 3.dp.toPx(), point)
            if (marker.event.key == focused) drawCircle(focus, 8.dp.toPx(), point, style = Stroke(2.dp.toPx()))
        }
    }
}
