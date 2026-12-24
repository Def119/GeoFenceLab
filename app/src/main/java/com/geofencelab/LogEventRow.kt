package com.geofencelab

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date

internal fun secondsText(millis: Long): String =
    NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(millis / 1000.0) + " s"

internal fun logTime(wall: Long, elapsed: Long, started: Long?): String {
    val time = DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(wall))
    val relative = started?.let { elapsed - it }?.takeIf { it >= 0 }
    return if (relative == null) time else "$time · +${secondsText(relative)}"
}

@Composable
internal fun LogEventRow(
    title: String,
    subtitle: String,
    timing: List<Pair<String, Long>>,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false,
) {
    Row(
        modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                color = if (emphasized) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TimingDetails(timing)
    }
}

@Composable
internal fun TimingDetails(timing: List<Pair<String, Long>>) {
    var open by rememberSaveable { mutableStateOf(false) }
    IconButton(
        onClick = { open = true },
        modifier = Modifier.semantics { contentDescription = "Show exact timing" },
    ) {
        Text("!", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("Exact timing") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    timing.forEach { (label, value) -> Text("$label · $value ms") }
                }
            },
            confirmButton = { TextButton(onClick = { open = false }) { Text("Done") } },
        )
    }
}
