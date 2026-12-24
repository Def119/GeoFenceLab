package com.geofencelab

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun MockDirectionPad(enabled: Boolean, onMove: (Double, Double) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        DirectionButton("Move north 25 metres", 0f, enabled) { onMove(0.0, 25.0) }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            DirectionButton("Move west 25 metres", 270f, enabled) { onMove(-25.0, 0.0) }
            Spacer(Modifier.size(48.dp))
            DirectionButton("Move east 25 metres", 90f, enabled) { onMove(25.0, 0.0) }
        }
        DirectionButton("Move south 25 metres", 180f, enabled) { onMove(0.0, -25.0) }
    }
}

@Composable
private fun DirectionButton(label: String, rotation: Float, enabled: Boolean, onClick: () -> Unit) {
    OutlinedIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp).semantics { contentDescription = label },
    ) {
        val color = LocalContentColor.current
        Canvas(Modifier.size(21.dp)) {
            rotate(rotation) {
                val tip = Offset(center.x, size.height * 0.18f)
                val stroke = 1.8.dp.toPx()
                drawLine(color, tip, Offset(center.x, size.height * 0.82f), stroke, StrokeCap.Round)
                drawLine(color, tip, Offset(size.width * 0.24f, size.height * 0.44f), stroke, StrokeCap.Round)
                drawLine(color, tip, Offset(size.width * 0.76f, size.height * 0.44f), stroke, StrokeCap.Round)
            }
        }
    }
}
