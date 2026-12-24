package com.geofencelab

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.geofencelab.probe.MockPointProbe
import com.geofencelab.probe.PlaybackOptions
import com.geofencelab.probe.PlaybackPhase
import com.geofencelab.probe.RoutePlaybackStatus
import com.geofencelab.probe.RouteWaypoint
import com.geofencelab.probe.SimulationScenario
import com.geofencelab.probe.SimulationScenarios
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun RoutePlaybackControls(
    points: List<RouteWaypoint>,
    status: RoutePlaybackStatus,
    probe: MockPointProbe,
    busy: Boolean,
    onLoad: (List<RouteWaypoint>) -> Unit,
) {
    var repeat by rememberSaveable { mutableStateOf(false) }
    var reverse by rememberSaveable { mutableStateOf(false) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var accuracy by rememberSaveable { mutableStateOf("5") }
    var drift by rememberSaveable { mutableStateOf("0") }
    var seed by rememberSaveable { mutableStateOf("1") }
    var gap by rememberSaveable { mutableStateOf("0") }
    var issue by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current.applicationContext
    val store = remember(context) { SimulationScenarios(context) }
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf<List<SimulationScenario>>(emptyList()) }
    var showScenarios by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var deleteName by rememberSaveable { mutableStateOf<String?>(null) }
    fun options() = PlaybackOptions(repeat, reverse, accuracy.toFloat(), drift.toDouble(), seed.toLong(), gap.toInt())
    fun updateScenarios(operation: () -> Unit = {}) {
        saving = true
        scope.launch {
            try {
                saved = withContext(Dispatchers.IO) {
                    operation()
                    store.list()
                }
                issue = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                issue = if (error is NumberFormatException) "Check the playback settings."
                    else error.message ?: "Could not open saved scenarios."
            } finally {
                saving = false
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Playback", style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = repeat, onCheckedChange = { repeat = it }, enabled = !status.inProgress)
            Text("Repeat")
            Checkbox(checked = reverse, onCheckedChange = { reverse = it }, enabled = !status.inProgress)
            Text("Reverse")
        }
        if (!status.inProgress) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    try {
                        val options = options()
                        issue = null
                        probe.playRoute(points, options)
                    } catch (invalid: IllegalArgumentException) {
                        issue = if (invalid is NumberFormatException) "Check the playback settings." else invalid.message
                    }
                }, enabled = points.size >= 2 && !busy) { Text("Play route") }
                OutlinedButton(onClick = { settings = true }, enabled = !busy) { Text("Settings") }
            }
            OutlinedButton(onClick = { showScenarios = true; updateScenarios() }, enabled = !busy) {
                Text("Scenarios")
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val paused = status.phase == PlaybackPhase.PAUSED
                OutlinedButton(
                    onClick = probe::toggleRoutePause,
                    enabled = paused || status.phase == PlaybackPhase.PLAYING,
                ) { Text(if (paused) "Resume" else "Pause") }
                Button(onClick = probe::stop, enabled = status.phase != PlaybackPhase.STOPPING) { Text("Stop playback") }
            }
        }
        issue?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        status.message?.let { Text(it) }
        if (status.phase != PlaybackPhase.IDLE) {
            val phase = status.phase.name.lowercase().replaceFirstChar { it.uppercase() }
            Text("$phase · ${secondsText(status.elapsedMillis)} of ${secondsText(status.durationMillis)} · Pass ${status.cycle}")
            Text("${status.accepted} accepted · ${status.missed} late ticks skipped")
        }
    }
    if (showScenarios && !busy && !status.inProgress) AlertDialog(
        onDismissRequest = { if (!saving) showScenarios = false },
        title = { Text("Saved scenarios") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                saved.forEach { scenario ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = {
                                val loaded = scenario.options
                                onLoad(scenario.points)
                                repeat = loaded.repeat
                                reverse = loaded.reverse
                                accuracy = loaded.accuracyMeters.toString()
                                drift = loaded.driftMeters.toString()
                                seed = loaded.seed.toString()
                                gap = loaded.skipEvery.toString()
                                name = scenario.name
                                showScenarios = false
                            },
                            modifier = Modifier.weight(1f), enabled = !saving,
                        ) { Text(scenario.name) }
                        TextButton(onClick = { deleteName = scenario.name }, enabled = !saving) { Text("Delete") }
                    }
                }
                if (points.size >= 2) {
                    PlaybackField("Scenario name", name) { if (it.length <= 60) name = it }
                    val replaces = saved.any { it.name == name.trim() }
                    Button(onClick = {
                        try {
                            val scenario = SimulationScenario(name.trim(), points, options())
                            updateScenarios { store.save(scenario) }
                        } catch (error: IllegalArgumentException) {
                            issue = if (error is NumberFormatException) "Check the playback settings." else error.message
                        }
                    }, enabled = name.isNotBlank() && !saving) {
                        Text(if (replaces) "Replace scenario" else "Save scenario")
                    }
                } else {
                    Text("Add at least two waypoints to save a scenario.")
                }
                issue?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = { showScenarios = false }, enabled = !saving) { Text("Done") } },
    )
    deleteName?.let { selected ->
        AlertDialog(
            onDismissRequest = { deleteName = null },
            title = { Text("Delete scenario?") },
            text = { Text(selected) },
            confirmButton = {
                TextButton(onClick = {
                    deleteName = null
                    updateScenarios { store.delete(selected) }
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleteName = null }) { Text("Cancel") } },
        )
    }
    if (settings) AlertDialog(
        onDismissRequest = { settings = false },
        title = { Text("Playback settings") },
        text = {
            val context = LocalContext.current.applicationContext
    val store = remember(context) { SimulationScenarios(context) }
    val scope = rememberCoroutineScope()
    var saved by remember { mutableStateOf<List<SimulationScenario>>(emptyList()) }
    var showScenarios by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var deleteName by rememberSaveable { mutableStateOf<String?>(null) }
    fun options() = PlaybackOptions(repeat, reverse, accuracy.toFloat(), drift.toDouble(), seed.toLong(), gap.toInt())
    fun updateScenarios(operation: () -> Unit = {}) {
        saving = true
        scope.launch {
            try {
                saved = withContext(Dispatchers.IO) {
                    operation()
                    store.list()
                }
                issue = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                issue = if (error is NumberFormatException) "Check the playback settings."
                    else error.message ?: "Could not open saved scenarios."
            } finally {
                saving = false
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PlaybackField("Reported accuracy (m)", accuracy) { accuracy = it }
                PlaybackField("Maximum drift (m)", drift) { drift = it }
                PlaybackField("Drift seed", seed) { seed = it }
                PlaybackField("Skip every Nth fix (0 for none)", gap) { gap = it }
            }
        },
        confirmButton = { TextButton(onClick = { settings = false }) { Text("Done") } },
    )
}

@Composable
private fun PlaybackField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
}
