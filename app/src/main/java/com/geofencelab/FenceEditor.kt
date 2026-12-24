package com.geofencelab

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.geofencelab.experiment.FenceDefinition
import com.geofencelab.experiment.MAX_FENCES
import com.geofencelab.experiment.SavedFencePreset
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min

private data class FenceEdit(val index: Int?, val fence: FenceDefinition)

@Composable
internal fun FenceEditor(
    model: ExperimentViewModel,
    fences: List<FenceDefinition>,
    presets: List<SavedFencePreset>,
    canRegister: Boolean,
    busy: Boolean,
    onImport: () -> Unit,
) {
    var edit by remember { mutableStateOf<FenceEdit?>(null) }
    var removePreset by remember { mutableStateOf<SavedFencePreset?>(null) }
    var presetName by rememberSaveable { mutableStateOf("") }
    val nextLabel = "Fence ${(1..MAX_FENCES + 1).first { number -> fences.none { it.label == "Fence $number" } }}"
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Fence editor", style = MaterialTheme.typography.titleLarge)
        Text("Tap the offline preview to place a fence, or enter its coordinates.")
        FencePreview(fences) { latitude, longitude ->
            if (!busy && fences.size < MAX_FENCES) edit = FenceEdit(null, FenceDefinition(nextLabel, latitude, longitude))
        }
        fences.forEachIndexed { index, fence ->
            OutlinedButton(onClick = { edit = FenceEdit(index, fence) }, modifier = Modifier.fillMaxWidth(), enabled = !busy) {
                Text("${fence.label} · ${fence.radiusMeters} m")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { edit = FenceEdit(null, FenceDefinition(nextLabel, 0.0, 0.0)) },
                enabled = fences.size < MAX_FENCES && !busy,
            ) { Text("Add fence") }
            OutlinedButton(onClick = onImport, enabled = !busy) { Text("Import JSON") }
        }
        Button(onClick = model::startEdited, enabled = canRegister && fences.isNotEmpty()) {
            Text("Register edited fences")
        }
        OutlinedTextField(
            value = presetName, onValueChange = { presetName = it },
            label = { Text("Preset name") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedButton(onClick = { model.savePreset(presetName) }, enabled = !busy && fences.isNotEmpty() && presetName.isNotBlank()) {
            Text("Save or replace preset")
        }
        if (presets.isNotEmpty()) {
            Text("Saved presets", style = MaterialTheme.typography.titleMedium)
            Column(Modifier.fillMaxWidth()) {
                presets.forEachIndexed { index, preset ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            preset.name,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                .clickable(enabled = !busy, role = Role.Button, onClickLabel = "Load preset") {
                                    model.loadPreset(preset)
                                    presetName = preset.name
                                }
                                .padding(horizontal = 4.dp, vertical = 14.dp),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        IconButton(
                            onClick = { removePreset = preset },
                            enabled = !busy,
                            modifier = Modifier.size(48.dp).semantics {
                                contentDescription = "Delete preset ${preset.name}"
                            },
                        ) { PresetTrashIcon() }
                    }
                    if (index < presets.lastIndex) HorizontalDivider()
                }
            }
        }
    }
    edit?.let { current ->
        FenceEditDialog(
            initial = current.fence,
            canRemove = current.index != null,
            existingLabels = fences.filterIndexed { index, _ -> index != current.index }.map { it.label },
            onDismiss = { edit = null },
            onRemove = { current.index?.let(model::removeFence); edit = null },
            onSave = { model.editFence(current.index, it); edit = null },
        )
    }
    removePreset?.let { preset ->
        AlertDialog(
            onDismissRequest = { removePreset = null },
            title = { Text("Delete ${preset.name}?") },
            confirmButton = {
                Button(onClick = { model.deletePreset(preset); removePreset = null }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { removePreset = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PresetTrashIcon() {
    val color = LocalContentColor.current
    Canvas(Modifier.size(20.dp)) {
        val w = size.width
        val h = size.height
        val stroke = 1.5.dp.toPx()
        val outline = Path().apply {
            moveTo(w * 0.24f, h * 0.32f)
            lineTo(w * 0.29f, h * 0.84f)
            lineTo(w * 0.71f, h * 0.84f)
            lineTo(w * 0.76f, h * 0.32f)
        }
        drawPath(outline, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawLine(color, Offset(w * 0.16f, h * 0.31f), Offset(w * 0.84f, h * 0.31f), stroke, StrokeCap.Round)
        drawLine(color, Offset(w * 0.40f, h * 0.17f), Offset(w * 0.60f, h * 0.17f), stroke, StrokeCap.Round)
    }
}

@Composable
private fun FenceEditDialog(
    initial: FenceDefinition,
    canRemove: Boolean,
    existingLabels: List<String>,
    onDismiss: () -> Unit,
    onRemove: () -> Unit,
    onSave: (FenceDefinition) -> Unit,
) {
    var label by rememberSaveable { mutableStateOf(initial.label) }
    var latitude by rememberSaveable { mutableStateOf(initial.latitude.toString()) }
    var longitude by rememberSaveable { mutableStateOf(initial.longitude.toString()) }
    var radius by rememberSaveable { mutableStateOf(initial.radiusMeters.toString()) }
    var dwell by rememberSaveable { mutableStateOf(initial.dwellSeconds.toString()) }
    var expiry by rememberSaveable { mutableStateOf(initial.expiryMinutes.toString()) }
    var responsiveness by rememberSaveable { mutableStateOf(initial.responsivenessSeconds.toString()) }
    var mask by rememberSaveable { mutableStateOf(initial.transitions) }
    var initialMask by rememberSaveable { mutableStateOf(initial.initialTriggers) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit fence") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FenceField("Label", label) { label = it }
                FenceField("Latitude", latitude) { latitude = it }
                FenceField("Longitude", longitude) { longitude = it }
                FenceField("Radius (m)", radius) { radius = it }
                FenceField("Dwell (s)", dwell) { dwell = it }
                FenceField("Expiry (min)", expiry) { expiry = it }
                FenceField("Responsiveness (s)", responsiveness) { responsiveness = it }
                listOf(1 to "Enter", 2 to "Exit", 4 to "Dwell").forEach { (bit, name) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = mask and bit != 0, onCheckedChange = { enabled ->
                            mask = if (enabled) mask or bit else mask and bit.inv()
                            initialMask = initialMask and mask
                        })
                        Text(name)
                        Checkbox(
                            checked = initialMask and bit != 0, enabled = mask and bit != 0,
                            onCheckedChange = { enabled ->
                                initialMask = if (enabled) initialMask or bit else initialMask and bit.inv()
                            },
                        )
                        Text("Initial $name")
                    }
                }
                if (canRemove) OutlinedButton(onClick = onRemove) { Text("Remove from draft") }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(onClick = {
                try {
                    val fence = FenceDefinition(
                        label.trim(), latitude.trim().toDouble(), longitude.trim().toDouble(), radius.trim().toInt(),
                        mask, initialMask, dwell.trim().toInt(), expiry.trim().toInt(), responsiveness.trim().toInt(),
                    )
                    fence.validate()
                    require(fence.label !in existingLabels) { "Use a unique fence label." }
                    onSave(fence)
                } catch (invalid: NumberFormatException) {
                    error = "Check all numeric fields."
                } catch (invalid: IllegalArgumentException) {
                    error = invalid.message
                }
            }) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun FenceField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun FencePreview(fences: List<FenceDefinition>, onPlace: (Double, Double) -> Unit) {
    val place by rememberUpdatedState(onPlace)
    val anchor = fences.firstOrNull()
    val lat = anchor?.latitude ?: 0.0
    val lon = anchor?.longitude ?: 0.0
    val metersPerDegree = 111_195.0
    val lonScale = metersPerDegree * cos(Math.toRadians(lat)).coerceAtLeast(0.001)
    fun east(longitude: Double) = ((longitude - lon + 540) % 360 - 180) * lonScale
    fun north(latitude: Double) = (latitude - lat) * metersPerDegree
    val extent = fences.maxOfOrNull {
        maxOf(abs(east(it.longitude)), abs(north(it.latitude))) + it.radiusMeters
    }?.coerceAtLeast(500.0) ?: 500.0
    val color = MaterialTheme.colorScheme.primary
    val background = MaterialTheme.colorScheme.surfaceVariant
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(
        Modifier.fillMaxWidth().height(200.dp)
            .semantics { contentDescription = "Offline preview of ${fences.size} fence circles" }
            .pointerInput(lat, lon, extent, fences.size) {
                detectTapGestures { point ->
                    val scale = min(size.width, size.height) * 0.45 / extent
                    val latitude = (lat + (size.height / 2.0 - point.y) / scale / metersPerDegree).coerceIn(-90.0, 90.0)
                    val longitude = lon + (point.x - size.width / 2.0) / scale / lonScale
                    place(latitude, ((longitude + 180) % 360 + 360) % 360 - 180)
                }
            },
    ) {
        drawRect(background)
        for (index in 1..4) {
            val x = size.width * index / 5
            val y = size.height * index / 5
            drawLine(grid, Offset(x, 0f), Offset(x, size.height))
            drawLine(grid, Offset(0f, y), Offset(size.width, y))
        }
        val scale = min(size.width, size.height) * 0.45 / extent
        fences.forEach { fence ->
            val point = Offset(
                center.x + (east(fence.longitude) * scale).toFloat(),
                center.y - (north(fence.latitude) * scale).toFloat(),
            )
            val radius = (fence.radiusMeters * scale).toFloat()
            drawCircle(color.copy(alpha = 0.18f), radius, point)
            drawCircle(color, radius, point, style = Stroke(width = 2.dp.toPx()))
            drawCircle(color, 3.dp.toPx(), point)
        }
    }
}
