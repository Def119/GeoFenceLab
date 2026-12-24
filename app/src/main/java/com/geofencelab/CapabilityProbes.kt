package com.geofencelab

import android.content.Intent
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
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
        Text("Inject one location for up to 30 s. Other apps may receive it.")
        OutlinedButton(onClick = openDeveloperOptions, modifier = Modifier.fillMaxWidth(), enabled = !status.active && !status.busy) {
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
        OutlinedButton(onClick = probe::checkFix, modifier = Modifier.fillMaxWidth(), enabled = !status.busy) { Text("Check fused fix") }
        status.fix?.let { Text(it) }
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
