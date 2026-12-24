package com.geofencelab

import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.geofencelab.probe.MockCoordinates
import com.geofencelab.probe.MockFenceOverlay
import com.geofencelab.probe.fenceProximity
import com.geofencelab.probe.MockPointProbe
import com.geofencelab.probe.MockPointStatus
import com.geofencelab.probe.MockReadiness
import com.geofencelab.probe.NotificationObservation
import com.geofencelab.probe.NotificationProbe
import com.geofencelab.probe.NotificationProbeStatus
import java.util.Locale

@Composable
internal fun MockPointControls(
    status: MockPointStatus,
    probe: MockPointProbe,
    openDeveloperOptions: () -> Unit,
    overlays: List<MockFenceOverlay>,
    overlayLabel: String,
) {
    var latitude by rememberSaveable { mutableStateOf("") }
    var longitude by rememberSaveable { mutableStateOf("") }

    var lastSyncedPoint by rememberSaveable { mutableStateOf<String?>(null) }
    fun updateCoordinates(point: MockCoordinates) {
        latitude = String.format(Locale.ROOT, "%.6f", point.latitude)
        longitude = String.format(Locale.ROOT, "%.6f", point.longitude)
        lastSyncedPoint = point.toString()
    }
    LaunchedEffect(status.point) {
        status.point?.takeIf { it.toString() != lastSyncedPoint }?.let(::updateCoordinates)
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Manual simulation", style = MaterialTheme.typography.titleLarge)
        Text("Select GeoFenceLab as the mock location app. Other apps may receive simulated fixes.")
        val readiness = status.readiness
        val expandDeveloperOptions = readiness != null && readiness != MockReadiness.READY
        val canOpenSettings = !status.active && !status.busy
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(onClick = probe::checkReadiness, modifier = Modifier.weight(1f), enabled = !status.busy) {
                Text("Check readiness")
            }
            if (expandDeveloperOptions) {
                Button(onClick = openDeveloperOptions, modifier = Modifier.weight(1f), enabled = canOpenSettings) {
                    Text("Open dev options")
                }
            } else {
                OutlinedIconButton(
                    onClick = openDeveloperOptions,
                    enabled = canOpenSettings,
                    modifier = Modifier.size(48.dp).semantics { contentDescription = "Open dev options" },
                ) {
                    DeveloperOptionsIcon()
                }
            }
        }
        readiness?.let { Text(it.message, style = MaterialTheme.typography.bodyMedium) }
        val keyboard = KeyboardOptions(autoCorrectEnabled = false)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = latitude, onValueChange = { latitude = it }, label = { Text("Latitude") },
                singleLine = true, modifier = Modifier.weight(1f), keyboardOptions = keyboard,
                enabled = !status.busy,
            )
            OutlinedTextField(
                value = longitude, onValueChange = { longitude = it }, label = { Text("Longitude") },
                singleLine = true, modifier = Modifier.weight(1f), keyboardOptions = keyboard,
                enabled = !status.busy,
            )
        }
        val entered = MockCoordinates.parse(latitude, longitude)
        val point = if (status.active) status.point ?: entered else entered ?: status.point
        val anchor = point ?: overlays.firstOrNull()?.center
        Button(
            onClick = { probe.inject(latitude, longitude) },
            enabled = !status.busy && entered != null,
        ) { Text("Inject mock point") }
        if (status.active && status.point != null) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MockDirectionPad(enabled = !status.busy, onMove = probe::move)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("25 m per step", style = MaterialTheme.typography.bodyMedium)
                    Text("Accepted fixes: ${status.acceptedFixes}", style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick = probe::toggleHold, enabled = !status.busy) {
                        Text(if (status.holding) "End hold" else "Hold position")
                    }
                }
            }
        }
        if (anchor != null) {
            Text("Tap the offline grid to jump · North is up", style = MaterialTheme.typography.bodyMedium)
            MockJumpMap(anchor, point != null, overlays, !status.busy) { destination ->
                updateCoordinates(destination)
                probe.inject(destination)
            }
            if (overlays.isNotEmpty()) {
                Text(overlayLabel, style = MaterialTheme.typography.titleMedium)
                if (point == null) Text("Tap the map or enter a point to check its distance from each fence.")
                val distances = overlays.map { it to point?.let(it::distanceFromEdge) }
                    .sortedBy { (_, edge) -> edge?.let { kotlin.math.abs(it) } ?: 0.0 }
                var showAll by rememberSaveable { mutableStateOf(false) }
                (if (showAll) distances else distances.take(3)).forEach { (fence, edge) ->
                    val statusText = edge?.let {
                        val distance = kotlin.math.abs(it).toInt()
                        val side = if (it < 0) "inside" else "outside"
                        " · ${fenceProximity(it).label} · $distance m $side"
                    }.orEmpty()
                    Text("${fence.label} · ${fence.radiusMeters} m radius$statusText")
                }
                if (distances.size > 3) {
                    OutlinedButton(onClick = { showAll = !showAll }) { Text(if (showAll) "Show nearest fences" else "Show all fences") }
                }
                if (point != null) Text("Near edge means within 25 m. Fence callbacks appear in Logs.", style = MaterialTheme.typography.bodyMedium)
            }
        }
        Text("Mock mode stops after 30 s or when you leave the app.", style = MaterialTheme.typography.bodyMedium)
        if (status.busy) Text("Updating mock mode…")
        status.message?.let { Text(it) }
        OutlinedButton(onClick = probe::checkFix, modifier = Modifier.fillMaxWidth(), enabled = !status.busy) { Text("Check fused fix") }
        status.fix?.let { Text(it) }
    }
}

@Composable
private fun DeveloperOptionsIcon() {
    val color = LocalContentColor.current
    Canvas(Modifier.size(20.dp)) {
        val stroke = 1.5.dp.toPx()
        listOf(0.32f to 0.36f, 0.68f to 0.64f).forEach { (yFraction, knobFraction) ->
            val y = size.height * yFraction
            drawLine(color, Offset(size.width * 0.10f, y), Offset(size.width * 0.90f, y), stroke, StrokeCap.Round)
            drawCircle(color, 2.5.dp.toPx(), Offset(size.width * knobFraction, y))
        }
    }
}

@Composable
internal fun NotificationControls(
    status: NotificationProbeStatus,
    activeTrialId: String?,
    openNotificationAccess: () -> Unit,
) {
    var packageName by rememberSaveable { mutableStateOf("") }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var apps by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    val context = LocalContext.current
    LaunchedEffect(choosing) {
        if (choosing && apps == null) {
            apps = withContext(Dispatchers.IO) {
                val manager = context.packageManager
                manager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                    .map { it.activityInfo.packageName to it.loadLabel(manager).toString() }
                    .distinctBy { it.first }
                    .sortedBy { it.second.lowercase() }
            }
        }
    }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text("Choose target app") },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    val entries = apps
                    if (entries == null) item { Text("Loading apps…") }
                    if (entries?.isEmpty() == true) item { Text("No launchable apps found. Enter a package name.") }
                    items(entries.orEmpty(), key = { it.first }) { (id, label) ->
                        TextButton(onClick = { packageName = id; choosing = false }) {
                            Text("$label · $id")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text("Cancel") } },
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Notification metadata", style = MaterialTheme.typography.titleLarge)
        Text("Optional. Capture metadata for one app.")
        Text(if (status.connected) "Listener connected" else "Listener disconnected")
        if (activeTrialId == null && status.target == null) Text("Outside a trial, the standalone probe runs for up to 10 minutes.")
        if (!status.connected) {
            OutlinedButton(onClick = openNotificationAccess, modifier = Modifier.fillMaxWidth()) { Text("Open notification access") }
        }
        val target = status.target
        if (target == null) {
            OutlinedButton(onClick = { choosing = true }, modifier = Modifier.fillMaxWidth(), enabled = !status.starting) { Text("Choose target app") }
            OutlinedTextField(
                value = packageName, onValueChange = { packageName = it },
                label = { Text("Target package") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            )
            Button(
                onClick = { NotificationProbe.start(packageName, activeTrialId) },
                enabled = status.connected && !status.starting && packageName.isNotBlank(),
            ) { Text(if (activeTrialId == null) "Start notification observation" else "Observe for this trial") }
        } else {
            Text(if (status.trialId == null) "Observing $target in standalone probe" else "Observing $target for this trial")
            Button(onClick = { NotificationProbe.stop() }) { Text("Stop notification observation") }
        }
        status.message?.let { Text(it) }
    }
}

@Composable
internal fun NotificationObservationItem(observation: NotificationObservation, started: Long? = null) {
    LogEventRow(
        "${observation.kind} · ${observation.packageName}",
        logTime(observation.observedAtMillis, observation.observedElapsedMillis, started),
        listOf(
            "Observed wall time" to observation.observedAtMillis,
            "Elapsed since boot" to observation.observedElapsedMillis,
            "Notification posted wall time" to observation.postTimeMillis,
        ),
    )
}
