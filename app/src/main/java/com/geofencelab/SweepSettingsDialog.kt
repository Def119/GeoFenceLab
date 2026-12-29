package com.geofencelab

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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

@Composable
internal fun SweepSettingsDialog(onClose: () -> Unit, start: (String, String, String, String) -> Unit) {
    var speeds by rememberSaveable { mutableStateOf("20, 50") }
    var radii by rememberSaveable { mutableStateOf("150, 300") }
    var repetitions by rememberSaveable { mutableStateOf("1") }
    var hold by rememberSaveable { mutableStateOf("30") }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Run sweep") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Each speed and radius combination uses the current route and is saved as a separate trial.")
                OutlinedTextField(speeds, { speeds = it }, label = { Text("Speeds (km/h), comma-separated") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(radii, { radii = it }, label = { Text("Radii (m), comma-separated") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(repetitions, { repetitions = it }, label = { Text("Repetitions") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(hold, { hold = it }, label = { Text("Observation hold (s)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Keep GeoFenceLab open between trials.")
            }
        },
        confirmButton = { Button(onClick = { start(speeds, radii, repetitions, hold) }) { Text("Start sweep") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}
