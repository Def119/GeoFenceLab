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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.geofencelab.probe.MockCoordinates
import com.geofencelab.probe.MockFenceOverlay
import com.geofencelab.probe.MockMapOffset
import com.geofencelab.probe.offsetTo
import kotlin.math.min

private data class PlottedFence(val fence: MockFenceOverlay, val offset: MockMapOffset)

private class MockMapViewport(anchor: MockCoordinates, fences: List<MockFenceOverlay>) {
    val circles = fences.map { PlottedFence(it, anchor.offsetTo(it.center)) }
    private val left = minOf(-200.0, circles.minOfOrNull { it.offset.east - it.fence.radiusMeters } ?: 0.0)
    private val right = maxOf(200.0, circles.maxOfOrNull { it.offset.east + it.fence.radiusMeters } ?: 0.0)
    private val bottom = minOf(-100.0, circles.minOfOrNull { it.offset.north - it.fence.radiusMeters } ?: 0.0)
    private val top = maxOf(100.0, circles.maxOfOrNull { it.offset.north + it.fence.radiusMeters } ?: 0.0)
    private val centerEast = (left + right) / 2
    private val centerNorth = (bottom + top) / 2

    fun scale(width: Float, height: Float) = min(width / (right - left), height / (top - bottom)) * 0.88

    fun pixel(offset: MockMapOffset, width: Float, height: Float): Offset {
        val scale = scale(width, height)
        return Offset(
            width / 2 + ((offset.east - centerEast) * scale).toFloat(),
            height / 2 - ((offset.north - centerNorth) * scale).toFloat(),
        )
    }

    fun mapOffset(pixel: Offset, width: Float, height: Float): MockMapOffset {
        val scale = scale(width, height)
        return MockMapOffset(
            centerEast + (pixel.x - width / 2) / scale,
            centerNorth + (height / 2 - pixel.y) / scale,
        )
    }
}

@Composable
internal fun MockJumpMap(
    anchor: MockCoordinates,
    showPoint: Boolean,
    fences: List<MockFenceOverlay>,
    enabled: Boolean,
    onJump: (MockCoordinates) -> Unit,
) {
    val jump by rememberUpdatedState(onJump)
    val viewport = remember(anchor, fences) { MockMapViewport(anchor, fences) }
    val background = MaterialTheme.colorScheme.surfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant
    val marker = MaterialTheme.colorScheme.primary
    val ring = MaterialTheme.colorScheme.tertiary
    val label = MaterialTheme.colorScheme.onSurfaceVariant
    val measurer = rememberTextMeasurer()
    Canvas(
        Modifier.fillMaxWidth().height(184.dp)
            .semantics { contentDescription = "Offline jump map, ${fences.size} fence circles, north is up" }
            .pointerInput(anchor, viewport, enabled) {
                if (enabled) detectTapGestures { tap ->
                    val destination = viewport.mapOffset(tap, size.width.toFloat(), size.height.toFloat())
                    jump(anchor.offset(destination.east, destination.north))
                }
            },
    ) {
        drawRect(background)
        for (line in 1..7) {
            val x = line * size.width / 8
            drawLine(grid, Offset(x, 0f), Offset(x, size.height))
        }
        for (line in 1..3) {
            val y = line * size.height / 4
            drawLine(grid, Offset(0f, y), Offset(size.width, y))
        }
        val scale = viewport.scale(size.width, size.height)
        val labelAnchors = mutableListOf<Offset>()
        viewport.circles.forEach { plotted ->
            val center = viewport.pixel(plotted.offset, size.width, size.height)
            val radius = (plotted.fence.radiusMeters * scale).toFloat()
            drawCircle(ring.copy(alpha = 0.13f), radius, center)
            drawCircle(ring, radius, center, style = Stroke(1.5.dp.toPx()))
            if (labelAnchors.none { (center - it).getDistance() < 56.dp.toPx() }) {
                labelAnchors += center
                drawText(
                    measurer, plotted.fence.label.take(18),
                    topLeft = center + Offset(5.dp.toPx(), 5.dp.toPx()), style = TextStyle(color = label, fontSize = 11.sp),
                )
            }
        }
        if (showPoint) {
            val point = viewport.pixel(MockMapOffset(0.0, 0.0), size.width, size.height)
            drawCircle(background, 7.dp.toPx(), point)
            drawCircle(marker, 5.dp.toPx(), point)
        }
    }
}
