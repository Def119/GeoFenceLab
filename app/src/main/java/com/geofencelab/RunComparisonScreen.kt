package com.geofencelab

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.geofencelab.analysis.ReportFormat
import com.geofencelab.analysis.ReportRun
import com.geofencelab.analysis.counts
import com.geofencelab.analysis.encodeRedactedReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun RunComparisonScreen(ids: List<String>, model: ExperimentViewModel) {
    var mock by rememberSaveable { mutableStateOf(true) }
    val reports by produceState<Result<List<Pair<String, ReportRun>>>?>(null, ids, mock) {
        value = null
        value = try {
            Result.success(ids.map { id ->
                val trial = checkNotNull(model.closedTrial(id).first())
                (trial.sweepLabel ?: formatTime(trial.startedAtMillis)) to ReportRun(model.compareClosedTrial(id, mock), mock)
            })
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text("Compare runs", style = MaterialTheme.typography.headlineMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = mock, onClick = { mock = true }, label = { Text("Mock samples") })
                FilterChip(selected = !mock, onClick = { mock = false }, label = { Text("Real samples") })
            }
        }
        val current = reports
        val results = current?.getOrNull()
        if (results == null) {
            item { Text(if (current == null) "Reading trials…" else "One of the saved trials could not be read.") }
        } else {
            item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    results.forEachIndexed { index, (title, run) ->
                        val totals = run.comparison.counts()
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Run ${index + 1}", style = MaterialTheme.typography.titleLarge)
                            Text(title)
                            Text("${run.comparison.sampleCount} samples")
                            Text(if (totals.eligible == 0) "No evaluable transitions"
                                else "${totals.matched} of ${totals.eligible} matched")
                            Text("${totals.unobserved} unobserved · ${totals.inconclusive} inconclusive")
                            Text("${run.comparison.fences.count { it.setup == "Registered" }} registered fences")
                            val delays = run.comparison.fences.flatMap { fence ->
                                fence.rows.mapNotNull { it.reference?.latencyMillis }
                            }
                            if (delays.isNotEmpty()) {
                                Text("Android delay range ${secondsText(delays.minOf { it.first })}–${secondsText(delays.maxOf { it.last })}")
                            }
                            run.comparison.issue?.let { Text(it) }
                        }
                    }
                }
            }
            item { ReportExportActions(results.map { it.second }, null, model) }
        }
    }
}

@Composable
internal fun ReportExportActions(runs: List<ReportRun>, exactTrialId: String?, model: ExperimentViewModel) {
    var working by rememberSaveable { mutableStateOf(false) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val onDestination: (Uri?) -> Unit = { uri ->
        val contents = model.pendingExport
        model.pendingExport = null
        if (uri == null) {
            working = false
        } else if (contents == null) {
            message = "The export is no longer available. Start it again."
            working = false
        } else {
            scope.launch {
                try {
                    model.writeExport(uri, contents)
                    message = "Export saved."
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    message = "Could not write the export. The chosen file may be incomplete."
                } finally {
                    working = false
                }
            }
        }
    }
    val json = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json"), onDestination)
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv"), onDestination)
    val gpx = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml"), onDestination)
    fun prepare(chooseFile: () -> Unit, build: suspend () -> String) {
        if (working) return
        working = true
        message = null
        scope.launch {
            try {
                model.pendingExport = build()
                chooseFile()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (invalid: IllegalArgumentException) {
                model.pendingExport = null
                message = invalid.message
                working = false
            } catch (error: Exception) {
                model.pendingExport = null
                message = "Could not prepare the export."
                working = false
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                prepare({ json.launch("geofencelab-report.json") }) {
                    withContext(Dispatchers.Default) { encodeRedactedReport(runs, ReportFormat.JSON) }
                }
            }, enabled = !working) { Text("Export JSON") }
            OutlinedButton(onClick = {
                prepare({ csv.launch("geofencelab-report.csv") }) {
                    withContext(Dispatchers.Default) { encodeRedactedReport(runs, ReportFormat.CSV) }
                }
            }, enabled = !working) { Text("Export CSV") }
        }
        if (exactTrialId != null) {
            TextButton(onClick = { confirming = true }, enabled = !working) { Text("Export exact route") }
        }
        if (working) Text("Preparing export…")
        message?.let { Text(it) }
    }
    if (confirming && exactTrialId != null) AlertDialog(
        onDismissRequest = { confirming = false },
        title = { Text("Export exact route?") },
        text = { Text("The GPX file includes the precise locations from the selected sample type.") },
        confirmButton = {
            Button(onClick = {
                confirming = false
                prepare({ gpx.launch("geofencelab-exact-route.gpx") }) {
                    model.exactRouteExport(exactTrialId, runs.single().mock)
                }
            }) { Text("Choose file") }
        },
        dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
    )
}
