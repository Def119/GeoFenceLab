package com.geofencelab

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
    referenceTrialId: String?,
    onLoad: (List<RouteWaypoint>) -> Unit,
    visible: Boolean,
    sweeping: Boolean,
    onOpenFences: () -> Unit,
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
    if (visible) Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!status.inProgress) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Button(onClick = {
                    try {
                        val options = options()
                        issue = null
                        probe.playRoute(points, options, referenceTrialId)
                    } catch (invalid: IllegalArgumentException) {
                        issue = if (invalid is NumberFormatException) "Check the playback settings." else invalid.message
                    }
                }, enabled = points.size >= 2 && !busy) {
                    TransportButtonLabel(R.drawable.ic_play, "Play route")
                }
                Text(
                    if (referenceTrialId != null) "Fence trial active" else "No active fence trial",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (referenceTrialId != null) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (referenceTrialId == null) {
                    TextButton(onClick = onOpenFences, enabled = !busy) { Text("Register fences") }
                }
                IconButton(onClick = { settings = true }, enabled = !busy) {
                    Icon(
                        painterResource(R.drawable.ic_settings),
                        contentDescription = "Playback settings",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { showScenarios = true; updateScenarios() }, enabled = !busy) {
                    Text("Scenarios")
                }
            }
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val paused = status.phase == PlaybackPhase.PAUSED
                OutlinedButton(
                    onClick = probe::toggleRoutePause,
                    enabled = paused || status.phase == PlaybackPhase.PLAYING,
                ) {
                    TransportButtonLabel(
                        if (paused) R.drawable.ic_play else R.drawable.ic_pause,
                        if (paused) "Resume" else "Pause",
                    )
                }
                Button(onClick = probe::stop, enabled = status.phase != PlaybackPhase.STOPPING) {
                    TransportButtonLabel(R.drawable.ic_stop, if (sweeping) "Stop sweep" else "Stop playback")
                }
            }
        }
        issue?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        status.message?.let { Text(it) }
        if (status.phase != PlaybackPhase.IDLE) {
            val phase = status.phase.name.lowercase().replaceFirstChar { it.uppercase() }
            Text("$phase · ${secondsText(status.elapsedMillis)} of ${secondsText(status.durationMillis)} · Pass ${status.cycle}")
            if (status.missed > 0) Text("${status.missed} late ticks skipped")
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
                        IconButton(
                            onClick = { deleteName = scenario.name },
                            enabled = !saving,
                            modifier = Modifier.semantics { contentDescription = "Delete scenario ${scenario.name}" },
                        ) { TrashIcon() }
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = repeat, onCheckedChange = { repeat = it })
                    Text("Repeat")
                    Checkbox(checked = reverse, onCheckedChange = { reverse = it })
                    Text("Reverse")
                }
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
internal fun TransportButtonLabel(@DrawableRes icon: Int, label: String) {
    Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(18.dp))
    Text(label, Modifier.padding(start = 6.dp))
}

@Composable
private fun PlaybackField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
}
