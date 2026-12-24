package com.geofencelab

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.geofencelab.probe.MAX_ROUTE_POINTS
import com.geofencelab.probe.MockCoordinates
import com.geofencelab.probe.RouteWaypoint
import com.geofencelab.probe.previewRoute
import java.text.NumberFormat

@Composable
internal fun RouteEditorScreen(model: ExperimentViewModel, onBack: () -> Unit) {
    val points by model.route.collectAsStateWithLifecycle()
    val error by model.error.collectAsStateWithLifecycle()
    val writing by model.busy.collectAsStateWithLifecycle()
    val playback by model.mockProbe.playback.collectAsStateWithLifecycle()
    val mock by model.mockProbe.status.collectAsStateWithLifecycle()
    val busy = writing || playback.inProgress
    val exit = {
        if (playback.inProgress || mock.active) model.mockProbe.stop()
        onBack()
    }
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    var clear by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(model::importSimulationRoute)
    }
    val summary = remember(points) { previewRoute(points) }
    val mapPoints = remember(points) { points.map { it.point } }
    BackHandler(onBack = exit)
    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            LazyColumn(
                Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    OutlinedButton(onClick = exit) { Text("Back to recorder") }
                    Text("Simulation route", style = MaterialTheme.typography.headlineSmall)
                    Text("${points.size} waypoints · ${decimal(summary.meters)} m · Estimated ${decimal(summary.seconds)} s")
                    if (points.isEmpty()) Text("Add the first waypoint or import GPX/KML.")
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { editing = -1 }, enabled = !busy && points.size < MAX_ROUTE_POINTS) {
                            Text("Add waypoint")
                        }
                        OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !busy) {
                            Text("Import GPX/KML")
                        }
                    }
                }
                item {
                    RoutePlaybackControls(points, playback, model.mockProbe, writing || mock.active || mock.busy, model::loadScenario)
                    if (mock.active && !playback.inProgress) {
                        mock.message?.let { Text(it) }
                        Button(onClick = model.mockProbe::stop) { Text("Retry stopping mock location") }
                    }
                }
                if (points.isNotEmpty()) item {
                    Text("Tap the offline map to append a waypoint.", style = MaterialTheme.typography.bodyMedium)
                    MockJumpMap(points.first().point, false, emptyList(), !busy && points.size < MAX_ROUTE_POINTS, route = mapPoints, shownLocation = playback.point) {
                        model.editWaypoint(null, RouteWaypoint(it))
                    }
                }
                if (writing) item { Text("Reading route…") }
                error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
                if (playback.events.isNotEmpty()) {
                    item { Text("Recent injections", style = MaterialTheme.typography.titleMedium) }
                    itemsIndexed(playback.events.asReversed(), key = { _, event -> "injection-${event.index}" }) { _, event ->
                        val submitted = event.submittedMillis?.let { " · Sent ${secondsText(it)}" }.orEmpty()
                        val accepted = event.acceptedMillis?.let { " · Accepted ${secondsText(it)}" }.orEmpty()
                        LogEventRow(
                            event.outcome,
                            "Planned ${secondsText(event.plannedMillis)}$submitted$accepted",
                            listOf("Planned route offset" to event.plannedMillis) +
                                listOfNotNull(event.submittedMillis?.let { "Submitted since start" to it },
                                    event.acceptedMillis?.let { "Accepted since start" to it }),
                        )
                    }
                }
                itemsIndexed(points) { index, waypoint ->
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("Waypoint ${index + 1}", style = MaterialTheme.typography.titleMedium)
                        Text("${waypoint.point.latitude}, ${waypoint.point.longitude}")
                        val outgoing = if (index < points.lastIndex) "${decimal(waypoint.speedKmh)} km/h to next · " else ""
                        Text("${outgoing}Wait ${waypoint.waitSeconds} s")
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            TextButton(onClick = { editing = index }, enabled = !busy) { Text("Edit") }
                            TextButton(onClick = { model.moveWaypoint(index, -1) }, enabled = !busy && index > 0) { Text("Up") }
                            TextButton(onClick = { model.moveWaypoint(index, 1) }, enabled = !busy && index < points.lastIndex) { Text("Down") }
                            TextButton(onClick = { model.removeWaypoint(index) }, enabled = !busy) { Text("Remove") }
                        }
                    }
                }

                if (points.isNotEmpty()) item {
                    OutlinedButton(onClick = { clear = true }, enabled = !busy) { Text("Clear route") }
                }
            }
        }
        editing?.let { index ->
            val initial = points.getOrNull(index) ?: points.lastOrNull()?.copy(waitSeconds = 0)
            WaypointDialog(initial, onClose = { editing = null }) {
                model.editWaypoint(index.takeIf { it >= 0 }, it)
                editing = null
            }
        }
        if (clear) AlertDialog(
            onDismissRequest = { clear = false },
            title = { Text("Clear this route?") },
            confirmButton = { Button(onClick = { model.clearRoute(); clear = false }) { Text("Clear") } },
            dismissButton = { TextButton(onClick = { clear = false }) { Text("Cancel") } },
        )
    }
}

private fun decimal(value: Double): String =
    NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(value)

@Composable
private fun WaypointDialog(initial: RouteWaypoint?, onClose: () -> Unit, onSave: (RouteWaypoint) -> Unit) {
    var lat by rememberSaveable { mutableStateOf(initial?.point?.latitude?.toString().orEmpty()) }
    var lon by rememberSaveable { mutableStateOf(initial?.point?.longitude?.toString().orEmpty()) }
    var speed by rememberSaveable { mutableStateOf((initial?.speedKmh ?: 50.0).toString()) }
    var wait by rememberSaveable { mutableStateOf((initial?.waitSeconds ?: 0).toString()) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Edit waypoint") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(lat, { lat = it }, label = { Text("Latitude") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(lon, { lon = it }, label = { Text("Longitude") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(speed, { speed = it }, label = { Text("Speed to next (km/h)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(wait, { wait = it }, label = { Text("Wait here (s)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(onClick = {
                try {
                    val point = requireNotNull(MockCoordinates.parse(lat, lon)) { "Enter a valid latitude and longitude." }
                    val kmh = requireNotNull(speed.trim().toDoubleOrNull()) { "Enter a valid speed." }
                    val seconds = requireNotNull(wait.trim().toIntOrNull()) { "Enter a whole number of seconds." }
                    onSave(RouteWaypoint(point, kmh, seconds))
                } catch (invalid: IllegalArgumentException) {
                    error = invalid.message
                }
            }) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}
