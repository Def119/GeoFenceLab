package com.geofencelab

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.geofencelab.probe.MockPointProbe
import com.geofencelab.probe.MockPointStatus
import com.geofencelab.probe.NotificationObservation
import com.geofencelab.probe.NotificationProbe
import com.geofencelab.probe.NotificationProbeStatus

@Composable
internal fun MockPointControls(
    status: MockPointStatus,
    probe: MockPointProbe,
    openDeveloperOptions: () -> Unit,
) {
    var latitude by rememberSaveable { mutableStateOf("") }
    var longitude by rememberSaveable { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Mock point", style = MaterialTheme.typography.titleLarge)
        Text("Select GeoFenceLab as the mock location app. The point can affect other apps using fused location. Mock mode ends after 30 seconds or when this screen goes into the background.")
        TextButton(onClick = openDeveloperOptions, enabled = !status.active && !status.busy) {
            Text("Open Developer options")
        }
        val keyboard = KeyboardOptions(autoCorrectEnabled = false)
        OutlinedTextField(
            value = latitude, onValueChange = { latitude = it }, label = { Text("Mock latitude") },
            singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = keyboard,
            enabled = !status.active && !status.busy,
        )
        OutlinedTextField(
            value = longitude, onValueChange = { longitude = it }, label = { Text("Mock longitude") },
            singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = keyboard,
            enabled = !status.active && !status.busy,
        )
        if (status.active) {
            Button(onClick = probe::stop, enabled = !status.busy) { Text("Stop mock mode") }
        } else {
            Button(onClick = { probe.inject(latitude, longitude) }, enabled = !status.busy) {
                Text("Inject mock point")
            }
        }
        if (status.busy) Text("Updating mock mode…")
        status.message?.let { Text(it) }
        TextButton(onClick = probe::checkFix, enabled = !status.busy) { Text("Check fused fix") }
        status.fix?.let { Text(it) }
    }
}

@Composable
internal fun NotificationControls(
    status: NotificationProbeStatus,
    openNotificationAccess: () -> Unit,
) {
    var packageName by rememberSaveable { mutableStateOf("") }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Notification metadata", style = MaterialTheme.typography.titleLarge)
        Text("Optional. Observe posts, updates and removals for one package for up to 10 minutes. Titles and message text are never saved.")
        if (!status.connected) {
            TextButton(onClick = openNotificationAccess) { Text("Open notification access") }
        }
        val target = status.target
        if (target == null) {
            OutlinedTextField(
                value = packageName, onValueChange = { packageName = it },
                label = { Text("Target package") }, singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            )
            Button(
                onClick = { NotificationProbe.start(packageName) },
                enabled = status.connected && packageName.isNotBlank(),
            ) { Text("Start notification observation") }
        } else {
            Text("Observing $target")
            Button(onClick = { NotificationProbe.stop() }) { Text("Stop notification observation") }
        }
        status.message?.let { Text(it) }
    }
}

@Composable
internal fun NotificationObservationItem(observation: NotificationObservation) {
    Text(
        "${observation.kind} #${observation.notificationId} · ${observation.packageName}",
        style = MaterialTheme.typography.titleMedium,
    )
    Text("Observed ${formatTime(observation.observedAtMillis)} · ${observation.observedElapsedMillis} ms since boot")
}
