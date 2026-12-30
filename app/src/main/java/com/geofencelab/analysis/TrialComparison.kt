package com.geofencelab.analysis

import com.geofencelab.experiment.CallbackBatch
import com.geofencelab.experiment.FenceAttempt
import com.geofencelab.experiment.RecordedFix
import com.geofencelab.experiment.Trial
import com.geofencelab.probe.MockCoordinates
import com.geofencelab.probe.NotificationCoverage
import com.geofencelab.probe.NotificationObservation
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import kotlin.coroutines.coroutineContext

internal const val REFERENCE_WINDOW_MILLIS = 360_000L
internal const val MAX_SAMPLE_GAP_MILLIS = 15_000L
private const val TARGET_WINDOW_MILLIS = 30_000L

internal data class TrialComparison(val sampleCount: Int, val fences: List<FenceComparison>, val issue: String?)
internal data class FenceComparison(
    val label: String,
    val setup: String,
    val rows: List<CrossingComparison>,
    val callbacks: List<CallbackMatch>,
    val errors: Int,
    val coverageBreaks: Int,
)
internal data class CrossingComparison(
    val crossing: Crossing,
    val estimatedWindowMillis: LongRange,
    val reference: CallbackMatch?,
    val referenceStatus: String,
    val targetStatus: String,
)

private data class FenceEvidence(
    val fence: FenceAttempt,
    val analysis: ReferenceAnalysis,
    val crossings: List<Crossing>,
    val coverageBreaks: Int,
    val errors: Int,
)
private data class FenceCrossing(val requestId: String, val crossing: Crossing)

internal suspend fun compareTrial(
    trial: Trial,
    fences: List<FenceAttempt>,
    samples: List<RecordedFix>,
    batches: List<CallbackBatch>,
    coverage: List<NotificationCoverage>,
    notifications: List<NotificationObservation>,
    mock: Boolean,
): TrialComparison {
    val start = trial.startedElapsedMillis
    val end = trial.stoppedElapsedMillis?.takeIf { it >= start }
    val fixes = samples.asSequence().filter { it.mock == mock }.map {
        AnalysisFix(it.fixElapsedNanos / 1_000_000, MockCoordinates(it.latitude, it.longitude), it.accuracyMeters?.toDouble())
    }.filter { end != null && it.elapsedMillis in start..end }.distinctBy { it.elapsedMillis }.toList()

    if (end == null) return TrialComparison(fixes.size, emptyList(), "This trial has no reliable elapsed stop time.")
    if (fences.isEmpty()) return TrialComparison(fixes.size, emptyList(), "No fence registrations were saved.")
    val events = mutableMapOf<String, MutableList<ReferenceEvent>>()
    val errors = mutableMapOf<String, Int>()
    for (batch in batches) {
        val ids = JSONArray(batch.requestIdsJson)
        val transition = when (batch.transition) {
            1 -> Transition.ENTER
            2 -> Transition.EXIT
            4 -> Transition.DWELL
            else -> null
        }
        for (index in 0 until ids.length()) {
            val id = ids.getString(index)
            if (batch.errorCode != null) errors[id] = (errors[id] ?: 0) + 1
            else if (transition != null && batch.receivedElapsedMillis >= start) {
                events.getOrPut(id) { mutableListOf() } += ReferenceEvent(trial.id, id, transition, batch.receivedElapsedMillis)
            }
        }
    }
    val evidence = fences.map { fence ->
        coroutineContext.ensureActive()
        val registered = fence.completedElapsedMillis?.takeIf { it in start..end && fence.result == "Registered" }
        val expiry = registered?.plus(fence.expiryMinutes * 60_000L)
        val monitored = if (expiry == null) end else minOf(end, expiry)
        val visits = if (registered == null) VisitAnalysis(emptyList(), 0) else reconstructVisits(
            MockCoordinates(fence.latitude, fence.longitude), fence.radiusMeters.toDouble(),
            fixes.filter { it.elapsedMillis in registered..monitored }, MAX_SAMPLE_GAP_MILLIS, fence.dwellSeconds * 1_000L,
        )
        val crossings = visits.crossings.filter { crossing -> fence.transitions and crossing.transition.mask() != 0 }
        val callbacks = events[fence.requestId].orEmpty().map { event ->
            val mayBeInitial = registered != null && event.receivedMillis >= registered - 1_000 &&
                fence.initialTriggers and event.transition.mask() != 0 &&
                crossings.none { it.transition == event.transition && it.earliest <= event.receivedMillis }
            event.copy(initial = mayBeInitial)
        }
        FenceEvidence(fence, matchReferenceCallbacks(trial.id, fence.requestId, crossings, callbacks,
            REFERENCE_WINDOW_MILLIS, monitored), crossings, visits.coverageBreaks, errors[fence.requestId] ?: 0)
    }
    val referenceTimes = evidence.flatMap { item ->
        item.analysis.callbacks.filter { it.disposition == CallbackDisposition.MATCHED }.map {
            FenceCrossing(item.fence.requestId, checkNotNull(it.crossing)) to it.event.receivedMillis
        }
    }.toMap()
    val candidates = evidence.flatMap { item -> item.crossings.map { FenceCrossing(item.fence.requestId, it) } }
    val possiblePosts = mutableMapOf<FenceCrossing, MutableList<NotificationObservation>>()
    val ambiguousPosts = mutableSetOf<FenceCrossing>()
    val coverageById = coverage.associateBy { it.id }
    notifications.asSequence().filter { it.kind == "Posted" && it.observedElapsedMillis in start..end }.forEach { post ->
        coroutineContext.ensureActive()
        val observation = coverageById[post.sessionId] ?: return@forEach
        val time = post.observedElapsedMillis
        if (observation.packageName != post.packageName || time < observation.startedElapsedMillis ||
            time > (observation.endedElapsedMillis ?: end)
        ) return@forEach
        val options = candidates.filter {
            val anchor = referenceTimes[it] ?: it.crossing.latest
            time >= it.crossing.earliest && time - anchor <= TARGET_WINDOW_MILLIS
        }
        if (options.size == 1) possiblePosts.getOrPut(options.single()) { mutableListOf() } += post
        if (options.size > 1) ambiguousPosts += options
    }
    return TrialComparison(fixes.size, evidence.map { item ->
        val matched = item.analysis.callbacks.filter { it.disposition == CallbackDisposition.MATCHED }.associateBy { it.crossing }
        FenceComparison(item.fence.label, item.fence.result ?: "Registration result unavailable", item.crossings.map { crossing ->
            val key = FenceCrossing(item.fence.requestId, crossing)
            val post = possiblePosts[key].orEmpty()
            val reference = matched[crossing]
            val referenceStatus = when {
                reference != null -> "Android matched"
                crossing in item.analysis.inconclusive -> "Android match inconclusive"
                crossing in item.analysis.pending -> "Observation window ended early"
                else -> "No Android callback observed in window"
            }
            val targetStatus = when {
                key in ambiguousPosts || post.size > 1 -> "Target alert correlation ambiguous"
                post.isNotEmpty() -> "Possible alert · ${post.single().packageName}"
                coverage.none { it.startedElapsedMillis <= crossing.earliest && it.endedElapsedMillis != null &&
                    it.endedElapsedMillis - (referenceTimes[key] ?: crossing.latest) >= TARGET_WINDOW_MILLIS } ->
                    "Target alert unknown · incomplete observation"
                else -> "No target alert observed in window"
            }
            CrossingComparison(crossing, (crossing.earliest - start)..(crossing.latest - start), reference, referenceStatus, targetStatus)
        }, item.analysis.callbacks, item.errors, item.coverageBreaks)
    }, if (fixes.size < 2) "Too few saved location samples to estimate crossings." else null)
}

private fun Transition.mask(): Int = when (this) {
    Transition.ENTER -> 1
    Transition.EXIT -> 2
    Transition.DWELL -> 4
}
