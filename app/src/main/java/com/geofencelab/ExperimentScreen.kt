package com.geofencelab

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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.geofencelab.experiment.CallbackBatch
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
    mockStatus: MockPointStatus,
    mockProbe: MockPointProbe,
    notificationStatus: NotificationProbeStatus,
    observations: List<NotificationObservation>,
    openDeveloperOptions: () -> Unit,
    openNotificationAccess: () -> Unit,
    busy: Boolean,
    error: String?,
    precise: Boolean,
    background: Boolean,
    onGrantLocation: () -> Unit,
    onStart: (String, String) -> Unit,
    onStop: () -> Unit,
) {
    var latitude by rememberSaveable { mutableStateOf("") }
    var longitude by rememberSaveable { mutableStateOf("") }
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
                    Text("Three fences, 600 m apart eastward. Each has a 150 m radius, a 60 s dwell, and a 30 min expiry.")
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
                                enabled = trial != null && precise && background && !busy,
                            ) { Text("Register three fences") }
                        }
                    }
                } else {
                    item {
                        Button(onClick = onStop, enabled = !busy) { Text("Stop trial") }
                    }
                }
                if (busy) item { Text("Updating geofences…") }
                if (error != null) item { Text(error, color = MaterialTheme.colorScheme.error) }
                if (currentTrial != null) {
                    item {
                        Text("Latest trial", style = MaterialTheme.typography.titleLarge)
                        Text("Started ${formatTime(currentTrial.startedAtMillis)}")
                        currentTrial.stoppedAtMillis?.let { Text("Stopped ${formatTime(it)}") }
                        currentTrial.cleanupError?.let {
                            Text("Removal failed: $it. Use Stop trial to retry.", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    items(trial.attempts, key = { it.requestId }) { attempt ->
                        Text("${attempt.label}: ${attempt.result ?: "No registration result recorded"}")
                        attempt.completedAtMillis?.let { Text(formatTime(it)) }
                    }
                    item {
                        Text("Callbacks", style = MaterialTheme.typography.titleLarge)
                        if (trial.callbacks.isEmpty()) Text("No callbacks recorded.")
                    }
                    items(trial.callbacks, key = { it.id }) { batch ->
                        CallbackItem(batch, trial.attempts.associate { it.requestId to it.label })
                    }
                }
                item { MockPointControls(mockStatus, mockProbe, openDeveloperOptions) }
                item { NotificationControls(notificationStatus, openNotificationAccess) }
                items(
                    observations.filter { notificationStatus.sessionId == null || it.sessionId == notificationStatus.sessionId },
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
