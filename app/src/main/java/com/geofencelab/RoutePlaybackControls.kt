package com.geofencelab

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.geofencelab.probe.MockPointProbe
import com.geofencelab.probe.PlaybackOptions
import com.geofencelab.probe.PlaybackPhase
import com.geofencelab.probe.RoutePlaybackStatus
import com.geofencelab.probe.RouteWaypoint

@Composable
internal fun RoutePlaybackControls(
    points: List<RouteWaypoint>,
    status: RoutePlaybackStatus,
    probe: MockPointProbe,
    busy: Boolean,
) {
    var repeat by rememberSaveable { mutableStateOf(false) }
    var reverse by rememberSaveable { mutableStateOf(false) }
    var settings by rememberSaveable { mutableStateOf(false) }
    var accuracy by rememberSaveable { mutableStateOf("5") }
    var drift by rememberSaveable { mutableStateOf("0") }
    var seed by rememberSaveable { mutableStateOf("1") }
    var gap by rememberSaveable { mutableStateOf("0") }
    var issue by rememberSaveable { mutableStateOf<String?>(null) }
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
                        val options = PlaybackOptions(
                            repeat, reverse, accuracy.toFloat(), drift.toDouble(), seed.toLong(), gap.toInt(),
                        )
                        issue = null
                        probe.playRoute(points, options)
                    } catch (invalid: IllegalArgumentException) {
                        issue = if (invalid is NumberFormatException) "Check the playback settings." else invalid.message
                    }
                }, enabled = points.size >= 2 && !busy) { Text("Play route") }
                OutlinedButton(onClick = { settings = true }, enabled = !busy) { Text("Settings") }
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
    if (settings) AlertDialog(
        onDismissRequest = { settings = false },
        title = { Text("Playback settings") },
        text = {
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
