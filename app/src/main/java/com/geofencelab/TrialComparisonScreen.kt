package com.geofencelab

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.geofencelab.analysis.CallbackDisposition
import com.geofencelab.analysis.TrialComparison
import kotlinx.coroutines.CancellationException

@Composable
internal fun TrialComparisonScreen(id: String, model: ExperimentViewModel, onBack: () -> Unit) {
    var mock by rememberSaveable { mutableStateOf(true) }
    val report by produceState<Result<TrialComparison>?>(null, id, mock) {
        value = null
        value = try {
            Result.success(model.compareClosedTrial(id, mock))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
    BackHandler(onBack = onBack)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onBack) { Text("Back to trial") }
        Text("Fence comparison", style = MaterialTheme.typography.headlineMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = mock, onClick = { mock = true }, label = { Text("Mock samples") })
            FilterChip(selected = !mock, onClick = { mock = false }, label = { Text("Real samples") })
        }
        val result = report
        if (result == null) {
            Text("Reading trial evidence…")
            return@Column
        }
        val comparison = result.getOrNull()
        if (comparison == null) {
            Text("Could not read the saved evidence.", color = MaterialTheme.colorScheme.error)
            return@Column
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                ReportExportActions(listOf(com.geofencelab.analysis.ReportRun(comparison, mock)), id, model)
                Text("${comparison.sampleCount} samples · 15 s maximum evidence gap")
                Text("Android window 6 min · Alert window 30 s. A nearby alert is a possible match.",
                    style = MaterialTheme.typography.bodySmall)
                comparison.issue?.let { Text(it) }
            }
            items(comparison.fences) { fence ->
                Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(fence.label, style = MaterialTheme.typography.titleLarge)
                    Text(fence.setup)
                    val matched = fence.rows.count { it.reference != null }
                    val eligible = fence.rows.count { it.reference != null || it.referenceStatus == "No Android callback observed in window" }
                    Text(if (eligible > 0) "$matched of $eligible evaluable Android transitions matched"
                        else "No evaluable Android transitions")
                    if (fence.rows.isEmpty() && fence.setup == "Registered") Text("No crossing could be estimated from these samples.")
                    if (fence.coverageBreaks > 0) Text("${fence.coverageBreaks} gaps in location evidence")
                    if (fence.errors > 0) Text("${fence.errors} Android callback errors")
                    val unmatched = fence.callbacks.filter { it.disposition != CallbackDisposition.MATCHED }
                    if (unmatched.isNotEmpty()) Text(unmatched.groupingBy { it.disposition }.eachCount().entries.joinToString(" · ") {
                        val label = if (it.key == CallbackDisposition.INITIAL) "possible initial" else it.key.name.lowercase()
                        "${it.value} $label"
                    })
                    for (row in fence.rows) {
                        HorizontalDivider()
                        Text("${row.crossing.transition.name.lowercase().replaceFirstChar { it.uppercase() }} · Visit ${row.crossing.visit}",
                            style = MaterialTheme.typography.titleSmall)
                        val delay = row.reference?.latencyMillis?.let { " · ${secondsText(it.first)}–${secondsText(it.last)} delay" }.orEmpty()
                        Text("Estimated ${secondsText(row.estimatedWindowMillis.first)}–${secondsText(row.estimatedWindowMillis.last)} into trial")
                        Text(row.referenceStatus + delay)
                        Text(row.targetStatus)
                    }
                }
            }
        }
    }
}
