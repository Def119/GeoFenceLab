package com.geofencelab

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.geofencelab.experiment.TimelineEvent
import com.google.android.gms.location.GeofenceStatusCodes
import org.json.JSONArray

private const val HISTORY_PAGE_SIZE = 30
private const val TIMELINE_PAGE_SIZE = 50
private const val TRAIL_POINT_TARGET = 500

@Composable
internal fun TrialHistoryScreen(model: ExperimentViewModel, exit: () -> Unit, openRoute: () -> Unit) {
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectingRuns by rememberSaveable { mutableStateOf(false) }
    var compareIds by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var reviewingRuns by rememberSaveable { mutableStateOf(false) }
    var visibleLimit by rememberSaveable { mutableIntStateOf(HISTORY_PAGE_SIZE) }
    val id = selectedId
    val back = {
        when {
            reviewingRuns -> reviewingRuns = false
            selectingRuns -> { selectingRuns = false; compareIds = arrayListOf() }
            selectedId != null -> selectedId = null
            else -> exit()
        }
    }
    BackHandler(onBack = back)

    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
                OutlinedButton(onClick = back) {
                    Text(if (id == null && !selectingRuns) "Back to recorder" else "Back to history")
                }
                if (reviewingRuns) {
                    RunComparisonScreen(compareIds, model)
                } else if (id == null) {
                    val history by remember(visibleLimit) { model.history(visibleLimit) }
                        .collectAsStateWithLifecycle(initialValue = null)
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        item {
                            Text("Trial history", style = MaterialTheme.typography.headlineMedium)
                            if (history?.isEmpty() == true) Text("No stopped trials yet.")
                            if (selectingRuns) {
                                Text("Choose two trials to compare.")
                                Button(onClick = { reviewingRuns = true }, enabled = compareIds.size == 2) {
                                    Text("Compare selected runs")
                                }
                            } else if ((history?.size ?: 0) >= 2) {
                                OutlinedButton(onClick = { selectingRuns = true }) { Text("Compare runs") }
                            }
                        }
                        items(history.orEmpty().take(visibleLimit), key = { it.id }) { trial ->
                            Column(
                                Modifier.fillMaxWidth()
                                    .semantics { if (selectingRuns) selected = trial.id in compareIds }
                                    .clickable(
                                        enabled = !selectingRuns || trial.id in compareIds || compareIds.size < 2,
                                        role = Role.Button,
                                        onClickLabel = if (selectingRuns) "Toggle trial selection" else "Open trial",
                                    ) {
                                    if (selectingRuns) {
                                        compareIds = ArrayList(if (trial.id in compareIds) compareIds - trial.id else compareIds + trial.id)
                                    } else {
                                        selectedId = trial.id
                                    }
                                }.padding(vertical = 8.dp),
                            ) {
                                Text(formatTime(trial.startedAtMillis), style = MaterialTheme.typography.titleMedium)
                                Text(trial.sweepLabel ?: trial.recordingProfile?.replace('_', ' ')?.lowercase() ?: "Fence monitoring")
                                if (selectingRuns && trial.id in compareIds) {
                                    Text("Selected as run ${compareIds.indexOf(trial.id) + 1}", color = MaterialTheme.colorScheme.primary)
                                }
                            }
                            HorizontalDivider()
                        }
                        if ((history?.size ?: 0) > visibleLimit) item {
                            OutlinedButton(onClick = { visibleLimit += HISTORY_PAGE_SIZE }) { Text("Show older trials") }
                        }
                    }
                } else {
                    key(id) { TrialReview(id, model, onDeleted = { selectedId = null }, openRoute = openRoute) }
                }
            }
        }
    }
}

@Composable
private fun TrialReview(id: String, model: ExperimentViewModel, onDeleted: () -> Unit, openRoute: () -> Unit) {
    var comparing by rememberSaveable { mutableStateOf(false) }
    if (comparing) {
        TrialComparisonScreen(id, model) { comparing = false }
        return
    }
    var source by rememberSaveable { mutableStateOf<String?>(null) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var focused by rememberSaveable { mutableStateOf<String?>(null) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    var mapFocus by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val trial by remember(id) { model.closedTrial(id) }.collectAsStateWithLifecycle(initialValue = null)
    val counts by remember(id) { model.historyCounts(id) }.collectAsStateWithLifecycle(initialValue = null)
    val fences by remember(id) { model.historyFences(id) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val stride = ((counts?.fixes ?: 0) + TRAIL_POINT_TARGET - 1).div(TRAIL_POINT_TARGET).coerceAtLeast(1)
    val trail by remember(id, stride) { model.historyTrail(id, stride) }.collectAsStateWithLifecycle(initialValue = emptyList())
    val events by remember(id, page, source) { model.historyTimeline(id, TIMELINE_PAGE_SIZE, page * TIMELINE_PAGE_SIZE, source) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val error by model.error.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val current = trial
    val labels = remember(fences) { fences.associate { it.requestId to it.label } }
    val total = counts?.let {
        when (source) {
            "fence" -> it.enter + it.exit + it.dwell + it.errors + it.unknown
            "fix" -> it.fixes
            "notification" -> it.notifications
            else -> it.total
        }
    } ?: 0
    val maxPage = (total - 1).coerceAtLeast(0) / TIMELINE_PAGE_SIZE

    LaunchedEffect(maxPage) {
        if (counts != null && page > maxPage) {
            page = maxPage
            focused = null
        }
    }
    LaunchedEffect(page, source) { listState.scrollToItem(0) }
    LaunchedEffect(mapFocus, events) {
        val index = events.indexOfFirst { it.key == mapFocus }
        if (index >= 0) {
            listState.animateScrollToItem(index + 1)
            mapFocus = null
        }
    }

    if (current == null) {
        Text("Trial details are loading or the trial is no longer available.")
        return
    }

    // Keep the map visible while the paged event list scrolls.
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(formatTime(current.startedAtMillis), style = MaterialTheme.typography.titleLarge)
        Text("Stopped ${current.stoppedAtMillis?.let(::formatTime).orEmpty()}")
        current.sweepLabel?.let { Text(it) }
        if (current.sweepId != null) current.recordingIssue?.let { Text(it) }
        OutlinedButton(onClick = { comparing = true }) { Text("Compare fences") }
        counts?.let {
            Text("Callback batches · Enter ${it.enter} · Exit ${it.exit} · Dwell ${it.dwell}")
            Text("${it.errors} errors · ${it.unknown} unknown · ${it.fixes} fixes · ${it.notifications} notifications")
        }
        Text("Offline map · Tap a marker or an event")
        TrialHistoryMap(fences, trail, events, focused) { event ->
            focused = event.key
            mapFocus = event.key
        }
        LazyColumn(state = listState, modifier = Modifier.weight(1f)) {
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(null to "All", "fence" to "Fences", "fix" to "Fixes", "notification" to "Notifications").forEach { (value, label) ->
                        FilterChip(selected = source == value, onClick = {
                            source = value
                            page = 0
                            focused = null
                        }, label = { Text(label) })
                    }
                }
                Text("Events ${if (events.isEmpty()) 0 else page * TIMELINE_PAGE_SIZE + 1}–${page * TIMELINE_PAGE_SIZE + events.size}")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { page--; focused = null }, enabled = page > 0) { Text("Newer") }
                    OutlinedButton(onClick = { page++; focused = null }, enabled = page < maxPage) { Text("Older") }
                }
                if (events.isEmpty()) Text("No events on this page.")
            }
            items(events, key = { it.key }) { event ->
                val active = focused == event.key
                Column(
                    Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (active) "Hide event details" else "Show event details") {
                        focused = if (active) null else event.key
                    }
                        .padding(vertical = 8.dp),
                ) {
                    LogEventRow(
                        eventTitle(event, labels),
                        logTime(event.wallMillis, event.elapsedMillis, current.startedElapsedMillis),
                        listOf("Observed wall time" to event.wallMillis, "Elapsed since boot" to event.elapsedMillis) +
                            listOfNotNull(event.fixWallMillis?.let { "Source wall time" to it }),
                        emphasized = active,
                    )
                    if (active) EventDetails(event, labels)
                }
                HorizontalDivider()
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if ((counts?.fixes ?: 0) >= 2) {
            OutlinedButton(onClick = { model.prepareRecordedRoute(id, openRoute) }, enabled = !busy) {
                Text("Use trail as route")
            }
        }
        OutlinedButton(onClick = { confirming = true }, enabled = !busy) { Text("Delete trial") }
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Delete this trial?") },
            text = { Text("This removes its saved fixes, fence callbacks and notification metadata.") },
            confirmButton = {
                Button(onClick = {
                    confirming = false
                    model.deleteHistory(id, onDeleted)
                }) { Text("Delete trial") }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
        )
    }
}

internal fun eventFenceIds(event: TimelineEvent): List<String> {
    val ids = event.requestIds?.let(::JSONArray) ?: return emptyList()
    return List(ids.length()) { ids.getString(it) }
}

private fun eventTitle(event: TimelineEvent, labels: Map<String, String>): String = when (event.source) {
    "fix" -> if (event.mock == true) "Location fix · Mock" else "Location fix"
    "notification" -> "${event.kind} #${event.notificationId} · ${event.packageName}"
    else -> {
        val name = event.errorCode?.let { "Fence error ${GeofenceStatusCodes.getStatusCodeString(it)}" }
            ?: when (event.transition) {
                1 -> "Fence enter"
                2 -> "Fence exit"
                4 -> "Fence dwell"
                else -> "Unknown fence transition"
            }
        val fences = eventFenceIds(event).map { labels[it] ?: it }
        if (fences.isEmpty()) name else "$name · ${fences.joinToString()}"
    }
}

@Composable
private fun EventDetails(event: TimelineEvent, labels: Map<String, String>) {

    val fixTime = event.fixWallMillis?.let(::formatTime)
    if (event.source == "notification") {
        fixTime?.let { Text("Notification posted $it") }
        Text("No location is associated with this notification.")
    } else {
        fixTime?.let { Text("Fix time $it") }
        if (event.latitude != null && event.longitude != null) {
            Text("${event.latitude}, ${event.longitude}")
        } else {
            Text("No triggering location")
        }
        event.accuracy?.let { Text("Horizontal accuracy $it m") }
        event.errorCode?.let { Text("Play services error $it") }
        if (event.source == "fence") {
            val fences = eventFenceIds(event)
            if (fences.isNotEmpty()) Text("Fence IDs · ${fences.joinToString { labels[it]?.let { label -> "$label ($it)" } ?: it }}")
        }
    }
}
