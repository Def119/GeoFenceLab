package com.geofencelab

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.geofencelab.experiment.CallbackBatch
import com.geofencelab.experiment.FenceDefinition
import com.geofencelab.experiment.SavedFencePreset
import com.geofencelab.experiment.RecorderCapabilities
import com.geofencelab.experiment.SessionState
import com.geofencelab.experiment.RecordingProfile
import com.geofencelab.probe.MockCoordinates
import com.geofencelab.probe.MockFenceOverlay
import com.geofencelab.probe.MockPointProbe
import com.geofencelab.probe.MockPointStatus
import com.geofencelab.probe.NotificationObservation
import com.geofencelab.probe.NotificationProbeStatus
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import java.text.DateFormat
import java.util.Date
import org.json.JSONArray

@Composable
internal fun ExperimentScreen(
    trial: TrialDisplay?,
    model: ExperimentViewModel,
    onOpenHistory: () -> Unit,
    onOpenRoute: () -> Unit,
    fences: List<FenceDefinition>,
    presets: List<SavedFencePreset>,
    onImport: () -> Unit,
    mockStatus: MockPointStatus,
    mockProbe: MockPointProbe,
    notificationStatus: NotificationProbeStatus,
    observations: List<NotificationObservation>,
    openDeveloperOptions: () -> Unit,
    openNotificationAccess: () -> Unit,
    busy: Boolean,
    error: String?,
    capabilities: RecorderCapabilities,
    openLocationSettings: () -> Unit,
    onGrantLocation: () -> Unit,
    canPostNotifications: Boolean,
    onGrantNotifications: () -> Unit,
    onStart: (String, String) -> Unit,
    onStop: () -> Unit,
) {
    var tab by rememberSaveable { mutableStateOf("Trial") }
    var source by rememberSaveable { mutableStateOf("Fences") }
    val tabState = rememberSaveableStateHolder()
    val tabs = listOf("Trial", "Fences", "Mock", "Alerts", "Logs")
    var latitude by rememberSaveable { mutableStateOf("") }
    var longitude by rememberSaveable { mutableStateOf("") }
    val precise = capabilities.precise
    val background = capabilities.background
    val currentTrial = trial?.trial
    val isOpen = currentTrial != null && currentTrial.stoppedAtMillis == null

    MaterialTheme {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(stringResource(R.string.app_name), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                    if (isOpen) Button(onClick = onStop, enabled = !busy) { Text("Stop trial") }
                }
                if (mockStatus.active || mockStatus.busy) {
                    Button(
                        onClick = mockProbe::stop,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) { Text("Emergency stop mock location") }
                }
                PrimaryTabRow(selectedTabIndex = tabs.indexOf(tab).coerceAtLeast(0)) {
                    tabs.forEach { name ->
                        Tab(selected = tab == name, onClick = { tab = name }, text = { Text(name) })
                    }
                }
                Box(Modifier.weight(1f)) {
                    tabState.SaveableStateProvider(tab) {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 20.dp, top = 16.dp, end = 20.dp, bottom = 92.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (error != null) item { Text(error, color = MaterialTheme.colorScheme.error) }
                            if (busy) item { Text("Updating trial…") }
                            if (tab == "Trial" || tab == "Fences") {
                                if (!capabilities.playServices) item {
                                    Text("Google Play services is unavailable. Install or update it to register fences.")
                                }
                                if (!capabilities.locationEnabled) item {
                                    Text("Device location is off.")
                                    Button(onClick = openLocationSettings) { Text("Open location settings") }
                                }
                                if (!precise || !background) item {
                                    val explanation = if (!precise) {
                                        "Precise location is required to register the fences. If permission is blocked, enable it in app settings."
                                    } else {
                                        "Background location lets the experiment receive transitions after you leave the screen. Choose Allow all the time."
                                    }
                                    Text(explanation)
                                    Button(onClick = onGrantLocation, enabled = !busy) {
                                        Text(if (precise) "Allow background location" else "Allow precise location")
                                    }
                                }
                            }
                            if (tab == "Trial" && !isOpen) {
                                item {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text("Three-fence test", style = MaterialTheme.typography.titleLarge)
                                        Text("150 m radius · 600 m spacing")
                                        val keyboard = KeyboardOptions(autoCorrectEnabled = false)
                                        OutlinedTextField(
                                            value = latitude,
                                            onValueChange = { latitude = it },
                                            label = { Text("Fence A latitude") },
                                            keyboardOptions = keyboard,
                                            modifier = Modifier.fillMaxWidth(),
                                            singleLine = true,
                                        )
                                        OutlinedTextField(
                                            value = longitude,
                                            onValueChange = { longitude = it },
                                            label = { Text("Fence A longitude") },
                                            keyboardOptions = keyboard,
                                            modifier = Modifier.fillMaxWidth(),
                                            singleLine = true,
                                        )
                                        Button(
                                            onClick = { onStart(latitude, longitude) },
                                            enabled = trial != null && capabilities.ready && !busy,
                                        ) { Text("Register three fences") }
                                    }
                                }
                            } else if (tab == "Trial") {
                                item {
                                    if (currentTrial?.state == SessionState.ACTIVE && !currentTrial.recordingActive) {
                                        Text("Location recording", style = MaterialTheme.typography.titleLarge)
                                        Text("Passive listens for fixes. High accuracy requests them.")
                                        if (!canPostNotifications) {
                                            OutlinedButton(onClick = onGrantNotifications) { Text("Allow recording notification") }
                                        }
                                        RecordingProfile.entries.forEach { profile ->
                                            Button(
                                                onClick = { model.startRecording(currentTrial.id, profile) },
                                                enabled = capabilities.ready && !busy,
                                            ) { Text("Start ${profile.label.lowercase()} recording") }
                                        }
                                    }

                                }
                            }
                            if (tab == "Fences" && !isOpen) item {
                                FenceEditor(model, fences, presets, trial != null && capabilities.ready && !busy, busy, onImport)
                            }

                            if (currentTrial != null && (tab == "Trial" || tab == "Logs")) {
                                item {
                                    Text("Latest trial", style = MaterialTheme.typography.titleLarge)
                                    val sessionLabel = when (currentTrial.state) {
                                        SessionState.STARTING -> "Registering fences"
                                        SessionState.ACTIVE -> "Monitoring"
                                        SessionState.STOPPING -> "Removing fences"
                                        SessionState.INTERRUPTED -> "Interrupted. Stop the trial before starting another."
                                        SessionState.STOPPED -> "Stopped"
                                    }
                                    Text(sessionLabel)
                                    currentTrial.recordingProfile?.let { profile ->
                                        val name = RecordingProfile.entries.find { it.name == profile }?.label ?: profile
                                        Text(if (currentTrial.recordingActive) "Recording · $name" else "Location recording ended · $name")
                                        Text("${trial.fixCount} saved fixes")
                                    }
                                    currentTrial.recordingIssue?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                                    if (tab == "Logs" && source == "Fixes") trial.fixes.firstOrNull()?.let { fix ->
                                        val accuracy = fix.accuracyMeters?.let { "${it.toInt()} m accuracy" } ?: "Accuracy unavailable"
                                            LogEventRow(
                                            if (fix.mock) "Location fix · Mock" else "Location fix",
                                            logTime(fix.receivedAtMillis, fix.receivedElapsedMillis, currentTrial.startedElapsedMillis) + " · $accuracy",
                                            listOf("Fix wall time" to fix.fixAtMillis, "Elapsed since boot" to fix.receivedElapsedMillis),
                                        )
                                        trial.fixes.getOrNull(1)?.let { previous ->
                                            val interval = (fix.fixElapsedNanos - previous.fixElapsedNanos) / 1_000_000L
                                            LogEventRow("Fix interval", secondsText(interval), listOf("Interval" to interval))
                                        }
                                    }
                                    Text("Started ${formatTime(currentTrial.startedAtMillis)}")
                                    currentTrial.stoppedAtMillis?.let { Text("Stopped ${formatTime(it)}") }
                                    currentTrial.cleanupError?.let {
                                        Text("Removal failed: $it. Use Stop trial to retry.", color = MaterialTheme.colorScheme.error)
                                    }
                                }
                                if (tab == "Logs") item {
                                    Row(
                                        Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        listOf("Fences", "Fixes", "Notifications").forEach { name ->
                                            FilterChip(selected = name == source, onClick = { source = name }, label = { Text(name) })
                                        }
                                    }
                                }
                                if (tab == "Logs" && source == "Fixes" && trial.fixes.isEmpty()) item { Text("No location fixes recorded.") }
                                if (tab == "Logs" && source == "Fences") {
                                    items(trial.attempts, key = { it.requestId }) { attempt ->
                                        Text("${attempt.label}: ${attempt.result ?: "No registration result recorded"}")
                                        Text("${attempt.radiusMeters} m · ${attempt.expiryMinutes} min expiry")
                                        attempt.completedAtMillis?.let { Text(formatTime(it)) }
                                    }
                                    item {
                                        Text("Fence callbacks", style = MaterialTheme.typography.titleLarge)
                                        if (trial.callbacks.isEmpty()) Text("No callbacks recorded.")
                                    }
                                    items(trial.callbacks, key = { it.id }) { batch ->
                                        CallbackItem(batch, trial.attempts.associate { it.requestId to it.label }, currentTrial.startedElapsedMillis)
                                    }
                                }
                                if (tab == "Logs" && source == "Notifications") {
                                    item {
                                        Text("Trial notifications", style = MaterialTheme.typography.titleLarge)
                                        if (trial.coverage.isEmpty()) Text("No notification coverage was started.")
                                        else if (trial.notifications.isEmpty()) Text("No selected-app notifications recorded.")
                                    }
                                    items(trial.coverage, key = { "coverage-${it.id}" }) { coverage ->
                                        Text("${coverage.packageName} · coverage from ${formatTime(coverage.startedAtMillis)}")
                                        val end = coverage.endedAtMillis?.let { " · ${formatTime(it)}" }.orEmpty()
                                        Text((coverage.endReason ?: "Coverage active") + end)
                                    }
                                    items(trial.notifications, key = { "trial-notification-${it.id}" }) { observation ->
                                        NotificationObservationItem(observation, currentTrial.startedElapsedMillis)
                                    }
                                }
                            }
                            if (tab == "Alerts") item {
                                NotificationControls(
                                    notificationStatus,
                                    currentTrial?.takeIf { it.state == SessionState.ACTIVE }?.id,
                                    openNotificationAccess,
                                )
                            }
                            if (tab == "Mock") item {
                                val useTrial = isOpen || fences.isEmpty()
                                val overlays = if (useTrial) {
                                    trial?.attempts.orEmpty().filter { it.result == "Registered" }.map {
                                        MockFenceOverlay(it.label, MockCoordinates(it.latitude, it.longitude), it.radiusMeters)
                                    }
                                } else {
                                    fences.map {
                                        MockFenceOverlay(it.label, MockCoordinates(it.latitude, it.longitude), it.radiusMeters)
                                    }
                                }
                                val overlayLabel = when {
                                    isOpen -> "Trial fences"
                                    useTrial -> "Last trial fences"
                                    else -> "Draft fences"
                                }
                                OutlinedButton(onClick = onOpenRoute) { Text("Route editor") }
                                MockPointControls(mockStatus, mockProbe, openDeveloperOptions, overlays, overlayLabel)
                            }

                            if (tab == "Alerts") items(
                                observations.filter { notificationStatus.trialId == null && (notificationStatus.sessionId == null || it.sessionId == notificationStatus.sessionId) },
                                key = { "notification-${it.id}" },
                            ) { observation ->
                                NotificationObservationItem(observation)
                            }
                            if (tab == "Logs" && currentTrial == null) item { Text("No trial events yet.") }
                            if (tab == "Fences" && isOpen) item { Text("Stop the current trial before editing fences.") }
                        }
                    }
                    ExtendedFloatingActionButton(
                        onClick = onOpenHistory,
                        icon = { HistoryClockIcon() },
                        text = { Text("History") },
                        modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryClockIcon() {
    val color = LocalContentColor.current
    Canvas(Modifier.size(20.dp)) {
        val stroke = 1.7.dp.toPx()
        drawCircle(color, radius = size.minDimension * 0.40f, style = Stroke(stroke))
        val top = Offset(center.x, center.y - size.height * 0.22f)
        val right = Offset(center.x + size.width * 0.18f, center.y + size.height * 0.10f)
        drawLine(color, top, center, stroke, StrokeCap.Round)
        drawLine(color, center, right, stroke, StrokeCap.Round)
    }
}

@Composable
private fun CallbackItem(batch: CallbackBatch, labels: Map<String, String>, started: Long) {
    val ids = JSONArray(batch.requestIdsJson)
    val fences = List(ids.length()) { ids.getString(it) }.joinToString { labels[it] ?: it }
    val transition = when (batch.transition) {
        Geofence.GEOFENCE_TRANSITION_ENTER -> "Enter"
        Geofence.GEOFENCE_TRANSITION_DWELL -> "Dwell"
        Geofence.GEOFENCE_TRANSITION_EXIT -> "Exit"
        else -> "Unknown transition"
    }
    val title = batch.errorCode?.let { "Error: ${GeofenceStatusCodes.getStatusCodeString(it)} ($it)" }
        ?: "$transition · ${fences.ifEmpty { "No fence IDs" }}"
    LogEventRow(
        title,
        logTime(batch.receivedAtMillis, batch.receivedElapsedMillis, started) +
            if (batch.fixAtMillis == null) " · No triggering fix" else "",
        listOf("Received wall time" to batch.receivedAtMillis, "Elapsed since boot" to batch.receivedElapsedMillis) +
            listOfNotNull(batch.fixAtMillis?.let { "Fix wall time" to it }),
    )
}

internal fun formatTime(millis: Long): String = DateFormat.getDateTimeInstance().format(Date(millis))
