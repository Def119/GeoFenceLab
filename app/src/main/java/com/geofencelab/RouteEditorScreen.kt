package com.geofencelab

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Tab
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.geofencelab.experiment.SessionState
import com.geofencelab.probe.MAX_ROUTE_POINTS
import com.geofencelab.probe.MockCoordinates
import com.geofencelab.probe.MockReadiness
import com.geofencelab.probe.RouteWaypoint
import com.geofencelab.probe.previewRoute
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RouteEditorScreen(
    model: ExperimentViewModel,
    onBack: () -> Unit,
    onOpenFences: () -> Unit,
) {
    val points by model.route.collectAsStateWithLifecycle()
    val trial by model.trial.collectAsStateWithLifecycle()
    val draftFences by model.fences.collectAsStateWithLifecycle()
    val error by model.error.collectAsStateWithLifecycle()
    val writing by model.busy.collectAsStateWithLifecycle()
    val sweep by model.sweep.collectAsStateWithLifecycle()
    var sweepSettings by rememberSaveable { mutableStateOf(false) }
    val playback by model.mockProbe.playback.collectAsStateWithLifecycle()
    val mock by model.mockProbe.status.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val busy = writing || playback.inProgress
    val activeTrial = trial?.trial?.takeIf { it.state == SessionState.ACTIVE }
    val started = playback.startedElapsedMillis
    val referenceTrial = trial?.takeIf { playback.referenceTrialId != null && it.trial?.id == playback.referenceTrialId }
    val callbacks = remember(referenceTrial?.callbacks, started) {
        if (started == null) emptyList()
        else referenceTrial?.callbacks.orEmpty().filter { it.receivedElapsedMillis >= started }
    }
    val labels = remember(referenceTrial?.attempts) {
        referenceTrial?.attempts.orEmpty().associate { it.requestId to it.label }
    }
    val exit = {
        if (playback.inProgress || mock.active) model.mockProbe.stop()
        onBack()
    }
    val tabs = listOf("Map", "Logs", "Manual")
    var selectedTab by rememberSaveable { mutableStateOf("Map") }
    val tab = selectedTab.takeIf { it in tabs } ?: "Map"
    var logSource by rememberSaveable { mutableStateOf("Fences") }
    val tabState = rememberSaveableStateHolder()
    var editing by rememberSaveable { mutableStateOf<Int?>(null) }
    var clear by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(model::importSimulationRoute)
    }
    val summary = remember(points) { previewRoute(points) }
    var focusedWaypoint by remember(points) { mutableStateOf<Pair<Int, MapFocus>?>(null) }
    val scope = rememberCoroutineScope()
    val mapPoints = remember(points) { points.map { it.point } }
    val overlays = remember(trial?.trial, trial?.attempts, draftFences) { fenceMapOverlays(trial, draftFences) }
    val canAdd = !busy && points.size < MAX_ROUTE_POINTS
    val openDeveloperOptions = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) }

    BackHandler(onBack = exit)
    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = exit) { Text("Back") }
                    Text("Route simulation", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    IconButton(
                        onClick = model.mockProbe::checkReadiness,
                        enabled = !mock.busy,
                        modifier = Modifier.semantics { contentDescription = "Check mock readiness" },
                    ) { ReadinessIcon() }
                    val needsMockSelection = mock.readiness == MockReadiness.MOCK_APP_NOT_SELECTED
                    val devColors = if (needsMockSelection) IconButtonDefaults.iconButtonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    ) else IconButtonDefaults.iconButtonColors()
                    IconButton(
                        onClick = openDeveloperOptions,
                        enabled = !mock.active && !mock.busy && !playback.inProgress,
                        modifier = Modifier.semantics { contentDescription = "Open developer options" },
                        colors = devColors,
                    ) { DeveloperOptionsIcon() }
                }
                mock.readiness?.let { readiness ->
                    Text(
                        if (readiness == MockReadiness.READY) "Mock location ready" else readiness.message,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        color = if (readiness == MockReadiness.READY) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                RoutePlaybackControls(
                    points, playback, model.mockProbe,
                    writing || mock.active || mock.busy, activeTrial?.id, model::loadScenario,
                    visible = tab != "Manual", sweeping = sweep?.running == true,
                    onOpenFences = onOpenFences,
                )
                if (tab != "Manual" && !playback.inProgress) {
                    if (mock.active) Button(onClick = model.mockProbe::stop, modifier = Modifier.padding(horizontal = 20.dp)) {
                        TransportButtonLabel(R.drawable.ic_stop, "Retry stopping mock location")
                    }
                }
                PrimaryTabRow(selectedTabIndex = tabs.indexOf(tab)) {
                    tabs.forEach { name ->
                        Tab(
                            selected = tab == name,
                            enabled = name != "Manual" || !playback.inProgress,
                            onClick = {
                                if (tab == "Manual" && name != "Manual" && (mock.active || mock.busy)) model.mockProbe.stop()
                                selectedTab = name
                            },
                            text = { Text(name) },
                        )
                    }
                }
                tabState.SaveableStateProvider(tab) {
                    val listState = rememberLazyListState()
                    LazyColumn(
                        Modifier.fillMaxSize().padding(horizontal = 20.dp),
                        state = listState,
                        contentPadding = PaddingValues(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (sweep != null && tab != "Manual") item { sweep?.message?.let { Text(it) } }
                        if (writing && sweep?.running != true) item { Text("Working…") }
                        error?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
                        when (tab) {
                            "Map" -> {
                                item {
                                    Text(
                                        "${points.size} waypoints · ${decimal(summary.meters)} m · ${secondsText((summary.seconds * 1_000).toLong())}",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                    if (started != null) TextButton(onClick = { logSource = "Fences"; selectedTab = "Logs" }) {
                                        Text("${callbacks.size} fence callbacks · ${playback.accepted} fixes accepted")
                                    }
                                }
                                item {
                                    if (overlays.circles.isNotEmpty()) Text(overlays.label, style = MaterialTheme.typography.titleSmall)
                                    WalkingMapDialog(
                                        fences = overlays.circles,
                                        position = playback.point.takeIf { playback.inProgress },
                                        waypoints = mapPoints,
                                        focus = focusedWaypoint?.second,
                                        onPlace = if (canAdd) ({ lat, lon ->
                                            model.editWaypoint(null, RouteWaypoint(MockCoordinates(lat, lon)))
                                        }) else null,
                                    )
                                    if (canAdd) Text("Tap the map to add a waypoint.", style = MaterialTheme.typography.bodyMedium)
                                }
                                item {
                                    WaypointActions(canAdd, !busy, { editing = -1 }, { picker.launch(arrayOf("*/*")) })
                                    OutlinedButton(onClick = { sweepSettings = true }, enabled = !busy && !mock.active && points.size >= 2) {
                                        Text("Run sweep")
                                    }
                                    if (points.isNotEmpty()) Text("Waypoints", style = MaterialTheme.typography.titleSmall)
                                }
                                itemsIndexed(points) { index, waypoint ->
                                    val selectedWaypoint = focusedWaypoint?.first == index
                                    ListItem(
                                        modifier = Modifier.semantics { selected = selectedWaypoint }
                                            .clickable(role = Role.Button, onClickLabel = "Show on map") {
                                                focusedWaypoint = index to MapFocus(waypoint.point)
                                                val mapIndex = (if (sweep != null) 1 else 0) +
                                                    (if (writing && sweep?.running != true) 1 else 0) +
                                                    (if (error != null) 1 else 0) + 1
                                                scope.launch { listState.scrollToItem(mapIndex) }
                                            },
                                        supportingContent = {
                                            val speed = if (index < points.lastIndex) "${decimal(waypoint.speedKmh)} km/h · " else ""
                                            Column {
                                                Text(String.format(Locale.ROOT, "%.6f, %.6f", waypoint.point.latitude, waypoint.point.longitude))
                                                Text("${speed}Wait ${waypoint.waitSeconds} s")
                                            }
                                        },
                                        trailingContent = { TextButton(onClick = { editing = index }, enabled = !busy) { Text("Edit") } },
                                    ) { Text("Waypoint ${index + 1}") }
                                    HorizontalDivider()
                                }
                                if (points.isNotEmpty()) item {
                                    TextButton(onClick = { clear = true }, enabled = !busy) { Text("Clear route") }
                                }
                            }
                            "Logs" -> {
                                item {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FilterChip(
                                            selected = logSource == "Fences", onClick = { logSource = "Fences" },
                                            label = { Text("Fences (${callbacks.size})") },
                                        )
                                        FilterChip(
                                            selected = logSource == "Injections", onClick = { logSource = "Injections" },
                                            label = { Text("Injections (${playback.events.size})") },
                                        )
                                    }
                                }
                                if (logSource == "Fences") {
                                    item {
                                        Text("Shows callbacks received since playback started for the trial that was active at the start. Main Logs shows all callbacks in the current trial.", style = MaterialTheme.typography.bodyMedium)
                                    }
                                    if (callbacks.isEmpty()) item {
                                        Text(when {
                                            started == null -> "Play a route during an active fence trial to see callbacks here."
                                            playback.referenceTrialId == null -> "No fence trial was active when playback started."
                                            referenceTrial == null -> "Open trial history to see callbacks from this run’s reference trial."
                                            else -> "No fence callbacks received since playback started."
                                        })
                                    }
                                    if (callbacks.isNotEmpty()) item {
                                        Text("Received since playback started", style = MaterialTheme.typography.titleSmall)
                                    }
                                    items(callbacks, key = { "callback-${it.id}" }) { batch ->
                                        CallbackItem(batch, labels, checkNotNull(started))
                                    }
                                } else {
                                    if (playback.events.isEmpty()) item { Text("Play a route to see mock fixes here.") }
                                    else item {
                                        Text("${playback.accepted} fixes accepted · Latest ${playback.events.size} entries")
                                    }
                                    items(playback.events.asReversed(), key = { "injection-${it.index}" }) { event ->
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
                            }
                            "Manual" -> item {
                                MockPointControls(mock, model.mockProbe, overlays.circles, overlays.label)
                            }
                        }
                    }
                }
            }
        }
        if (sweepSettings) SweepSettingsDialog(onClose = { sweepSettings = false }) { speeds, radii, repeats, hold ->
            sweepSettings = false
            model.startSweep(speeds, radii, repeats, hold)
        }
        editing?.let { index ->
            val initial = points.getOrNull(index) ?: points.lastOrNull()?.copy(waitSeconds = 0)
            WaypointDialog(
                initial, onClose = { editing = null },
                moveUp = if (index > 0) ({ model.moveWaypoint(index, -1); editing = null }) else null,
                moveDown = if (index in 0 until points.lastIndex) ({ model.moveWaypoint(index, 1); editing = null }) else null,
                remove = if (index in points.indices) ({ model.removeWaypoint(index); editing = null }) else null,
            ) {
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

@Composable
private fun ReadinessIcon() {
    val color = LocalContentColor.current
    Canvas(Modifier.size(20.dp)) {
        val stroke = 1.6.dp.toPx()
        drawCircle(color, radius = (size.minDimension - stroke) / 2, style = Stroke(stroke))
        val elbow = Offset(size.width * 0.44f, size.height * 0.63f)
        drawLine(color, Offset(size.width * 0.29f, size.height * 0.48f), elbow, stroke, StrokeCap.Round)
        drawLine(color, elbow, Offset(size.width * 0.72f, size.height * 0.36f), stroke, StrokeCap.Round)
    }
}

@Composable
private fun WaypointActions(canAdd: Boolean, canImport: Boolean, add: () -> Unit, onImport: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = add, enabled = canAdd) { Text("Add waypoint") }
        TextButton(onClick = onImport, enabled = canImport) { Text("Import GPX/KML") }
    }
}

private fun decimal(value: Double): String =
    NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(value)

@Composable
private fun WaypointDialog(
    initial: RouteWaypoint?,
    onClose: () -> Unit,
    moveUp: (() -> Unit)?,
    moveDown: (() -> Unit)?,
    remove: (() -> Unit)?,
    onSave: (RouteWaypoint) -> Unit,
) {
    var lat by rememberSaveable { mutableStateOf(initial?.point?.latitude?.toString().orEmpty()) }
    var lon by rememberSaveable { mutableStateOf(initial?.point?.longitude?.toString().orEmpty()) }
    var speed by rememberSaveable { mutableStateOf((initial?.speedKmh ?: 50.0).toString()) }
    var wait by rememberSaveable { mutableStateOf((initial?.waitSeconds ?: 0).toString()) }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (remove == null) "Add waypoint" else "Edit waypoint") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(lat, { lat = it }, label = { Text("Latitude") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(lon, { lon = it }, label = { Text("Longitude") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(speed, { speed = it }, label = { Text("Speed to next (km/h)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(wait, { wait = it }, label = { Text("Wait here (s)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (remove != null) Row {
                    moveUp?.let { TextButton(onClick = it) { Text("Up") } }
                    moveDown?.let { TextButton(onClick = it) { Text("Down") } }
                    TextButton(onClick = remove) { Text("Remove") }
                }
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
