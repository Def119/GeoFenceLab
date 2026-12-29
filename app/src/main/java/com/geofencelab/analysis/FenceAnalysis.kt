package com.geofencelab.analysis

import com.geofencelab.probe.MockCoordinates
import com.geofencelab.probe.distanceTo

internal enum class FencePosition { INSIDE, OUTSIDE, UNCERTAIN }
internal enum class Transition { ENTER, EXIT, DWELL }
internal enum class CallbackDisposition { MATCHED, DUPLICATE, INITIAL, LATE, AMBIGUOUS, UNMATCHED }

internal data class AnalysisFix(val elapsedMillis: Long, val point: MockCoordinates, val accuracyMeters: Double?)
internal data class Crossing(val visit: Int, val transition: Transition, val earliest: Long, val latest: Long)
internal data class ReferenceEvent(
    val trialId: String,
    val requestId: String,
    val transition: Transition,
    val receivedMillis: Long,
    val initial: Boolean = false,
)
internal data class CallbackMatch(
    val event: ReferenceEvent,
    val disposition: CallbackDisposition,
    val crossing: Crossing? = null,
    val latencyMillis: LongRange? = null,
)
internal data class VisitAnalysis(val crossings: List<Crossing>, val coverageBreaks: Int)
internal data class ReferenceAnalysis(
    val callbacks: List<CallbackMatch>,
    val unobserved: List<Crossing>,
    val pending: List<Crossing>,
    val inconclusive: List<Crossing>,
)

internal fun classifyFix(distance: Double, radius: Double, accuracy: Double?): FencePosition {
    require(radius.isFinite() && radius > 0)
    if (!distance.isFinite() || distance < 0 || accuracy == null || !accuracy.isFinite() || accuracy < 0) {
        return FencePosition.UNCERTAIN
    }
    return when {
        distance + accuracy <= radius -> FencePosition.INSIDE
        distance - accuracy > radius -> FencePosition.OUTSIDE
        else -> FencePosition.UNCERTAIN
    }
}

/** Analyze observations from one boot and source. Predicted route points belong in a separate run. */
internal fun reconstructVisits(
    center: MockCoordinates,
    radiusMeters: Double,
    fixes: List<AnalysisFix>,
    maxGapMillis: Long,
    dwellMillis: Long,
): VisitAnalysis {
    require(maxGapMillis > 0 && dwellMillis >= 0)
    require(fixes.all { it.elapsedMillis >= 0 })
    val crossings = mutableListOf<Crossing>()
    var previous: AnalysisFix? = null
    var previousSide = FencePosition.UNCERTAIN
    var seen: Long? = null
    var visit = 0
    var entry: Crossing? = null
    var dwellSupported = false
    var breaks = 0
    for (fix in fixes) {
        val time = fix.elapsedMillis
        val side = classifyFix(center.distanceTo(fix.point), radiusMeters, fix.accuracyMeters)
        val last = previous
        val priorTime = seen
        val conflict = priorTime != null && time <= priorTime
        if (conflict || (last != null && time - last.elapsedMillis > maxGapMillis)) {
            breaks++
            previous = null
            previousSide = FencePosition.UNCERTAIN
            entry = null
        }
        // Keep the high-water mark so a run of conflicting timestamps cannot create new crossings.
        if (conflict) continue
        seen = time
        if (side == FencePosition.UNCERTAIN) {
            if (previousSide == FencePosition.INSIDE && entry != null) {
                // A pause near the boundary breaks evidence of continuous inside time.
                dwellSupported = false
            }
            continue
        }
        val prior = previous
        if (prior == null && side == FencePosition.INSIDE) visit++
        if (prior != null && side != previousSide) {
            if (side == FencePosition.INSIDE) {
                val enter = Crossing(++visit, Transition.ENTER, prior.elapsedMillis, time)
                crossings += enter
                entry = enter
                dwellSupported = true
            } else {
                crossings += Crossing(visit, Transition.EXIT, prior.elapsedMillis, time)
                entry = null
            }
        }
        val open = entry
        if (side == FencePosition.INSIDE && open != null && dwellSupported &&
            time - open.latest >= dwellMillis
        ) {
            crossings += Crossing(open.visit, Transition.DWELL, open.earliest + dwellMillis, open.latest + dwellMillis)
            dwellSupported = false
        }
        previous = fix
        previousSide = side
    }
    return VisitAnalysis(crossings, breaks)
}

/** The observation window starts at the latest plausible crossing time. */
internal fun matchReferenceCallbacks(
    trialId: String,
    requestId: String,
    crossings: List<Crossing>,
    callbacks: List<ReferenceEvent>,
    windowMillis: Long,
    cutoffMillis: Long,
): ReferenceAnalysis {
    require(windowMillis >= 0 && cutoffMillis >= 0)
    val matched = mutableSetOf<Crossing>()
    val ambiguous = mutableSetOf<Crossing>()
    val ordered = crossings.sortedWith(compareBy(Crossing::visit, Crossing::earliest))
    val outcomes = callbacks.asSequence()
        .filter { it.trialId == trialId && it.requestId == requestId }
        .sortedBy { it.receivedMillis }
        .map { event ->
            val time = event.receivedMillis
            val possible = ordered.filter { it.transition == event.transition && time >= it.earliest }
            val inWindow = possible.filter { time - it.latest <= windowMillis }
            val eligible = inWindow.filter { it !in matched }
            val candidate = eligible.singleOrNull()
            when {
                event.initial -> CallbackMatch(event, CallbackDisposition.INITIAL)
                time > cutoffMillis -> CallbackMatch(event, CallbackDisposition.LATE)
                eligible.size > 1 || (candidate != null && (time < candidate.latest || inWindow.any { it in matched })) -> {
                    ambiguous += eligible
                    CallbackMatch(event, CallbackDisposition.AMBIGUOUS)
                }
                candidate != null -> {
                    matched += candidate
                    val latency = (time - candidate.latest)..(time - candidate.earliest)
                    CallbackMatch(event, CallbackDisposition.MATCHED, candidate, latency)
                }
                inWindow.isNotEmpty() -> CallbackMatch(event, CallbackDisposition.DUPLICATE, inWindow.last())
                possible.isNotEmpty() -> CallbackMatch(event, CallbackDisposition.LATE)
                else -> CallbackMatch(event, CallbackDisposition.UNMATCHED)
            }
        }.toList()
    val remaining = ordered.filterNot { it in matched }
    val (inconclusive, evaluable) = remaining.partition { it in ambiguous }
    val (unobserved, pending) = evaluable.partition { cutoffMillis - it.latest >= windowMillis }
    return ReferenceAnalysis(outcomes, unobserved, pending, inconclusive)
}
