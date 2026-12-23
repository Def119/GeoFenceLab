package com.geofencelab

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.geofencelab.experiment.CallbackBatch
import com.geofencelab.experiment.FenceDefinition
import com.geofencelab.experiment.SavedFencePreset
import com.geofencelab.experiment.RecorderCapabilities
import com.geofencelab.experiment.SessionState
import com.geofencelab.experiment.RecordingProfile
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
    var source by rememberSaveable { mutableStateOf("All") }
    var latitude by rememberSaveable { mutableStateOf("") }
    var longitude by rememberSaveable { mutableStateOf("") }
    val precise = capabilities.precise
    val background = capabilities.background
    val currentTrial = trial?.trial
    val isOpen = currentTrial != null && currentTrial.stoppedAtMillis == null

    MaterialTheme {
        Surface(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
                    TextButton(onClick = onOpenHistory) { Text("Trial history") }
                    Text("Three fences, 600 m apart eastward. Each has a 150 m radius, a 60 s dwell, and a 30 min expiry.")
                }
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
                if (!isOpen) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                } else {
                    item {
                        if (currentTrial?.state == SessionState.ACTIVE && !currentTrial.recordingActive) {
                            Text("Location recording", style = MaterialTheme.typography.titleLarge)
                            Text("Passive uses fixes requested by other apps. High accuracy requests a fix about every 2 seconds.")
                            if (!canPostNotifications) {
                                TextButton(onClick = onGrantNotifications) { Text("Allow recording notification") }
                            }
                            RecordingProfile.entries.forEach { profile ->
                                Button(
                                    onClick = { model.startRecording(currentTrial.id, profile) },
                                    enabled = capabilities.ready && !busy,
                                ) { Text("Start ${profile.label.lowercase()} recording") }
                            }
                        }
                        Button(onClick = onStop, enabled = !busy) { Text("Stop trial") }
                    }
                }
                if (!isOpen) item {
                    FenceEditor(model, fences, presets, trial != null && capabilities.ready && !busy, busy, onImport)
                }
                if (busy) item { Text("Updating geofences…") }
                if (error != null) item { Text(error, color = MaterialTheme.colorScheme.error) }
                if (currentTrial != null) {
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
                        if (source == "All" || source == "Fixes") trial.fixes.firstOrNull()?.let { fix ->
                            val accuracy = fix.accuracyMeters?.let { "${it.toInt()} m accuracy" } ?: "Accuracy unavailable"
                            Text("Latest fix ${formatTime(fix.fixAtMillis)} · $accuracy" + if (fix.mock) " · Mock" else "")
                            trial.fixes.getOrNull(1)?.let { previous ->
                                Text("Latest fix interval ${(fix.fixElapsedNanos - previous.fixElapsedNanos) / 1_000_000L} ms")
                            }
                        }
                        Text("Started ${formatTime(currentTrial.startedAtMillis)}")
                        currentTrial.stoppedAtMillis?.let { Text("Stopped ${formatTime(it)}") }
                        currentTrial.cleanupError?.let {
                            Text("Removal failed: $it. Use Stop trial to retry.", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    item {
                        Row(
                            Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf("All", "Fixes", "Fences", "Notifications").forEach { name ->
                                FilterChip(selected = name == source, onClick = { source = name }, label = { Text(name) })
                            }
                        }
                    }
                    if (source == "All" || source == "Fences") {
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
                            CallbackItem(batch, trial.attempts.associate { it.requestId to it.label })
                        }
                    }
                    if (source == "All" || source == "Notifications") {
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
                            NotificationObservationItem(observation)
                        }
                    }
                }
                item {
                    NotificationControls(
                        notificationStatus,
                        currentTrial?.takeIf { it.state == SessionState.ACTIVE }?.id,
                        openNotificationAccess,
                    )
                }
                item { MockPointControls(mockStatus, mockProbe, openDeveloperOptions) }

                items(
                    observations.filter { notificationStatus.trialId == null && (notificationStatus.sessionId == null || it.sessionId == notificationStatus.sessionId) },
                    key = { "notification-${it.id}" },
                ) { observation ->
                    NotificationObservationItem(observation)
                }
            }
        }
    }
}

@Composable
private fun CallbackItem(batch: CallbackBatch, labels: Map<String, String>) {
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
    Column {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text("Received ${formatTime(batch.receivedAtMillis)} · ${batch.receivedElapsedMillis} ms since boot")
        Text(batch.fixAtMillis?.let { "Triggering fix ${formatTime(it)}" } ?: "No triggering location")
    }
}

internal fun formatTime(millis: Long): String = DateFormat.getDateTimeInstance().format(Date(millis))
