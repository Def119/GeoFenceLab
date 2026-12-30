package com.geofencelab.analysis

import com.geofencelab.probe.MockCoordinates
import org.junit.Assert.assertEquals
import org.junit.Test

class FenceAnalysisTest {
    private val center = MockCoordinates(0.0, 0.0)
    private fun fix(seconds: Long, meters: Double, accuracy: Double? = 5.0) =
        AnalysisFix(seconds * 1_000, center.offset(meters, 0.0), accuracy)

    @Test fun accuracyAtTheBoundaryAndMissingAccuracy() {
        assertEquals(FencePosition.INSIDE, classifyFix(145.0, 150.0, 5.0))
        assertEquals(FencePosition.UNCERTAIN, classifyFix(155.0, 150.0, 5.0))
        assertEquals(FencePosition.OUTSIDE, classifyFix(155.1, 150.0, 5.0))
        assertEquals(FencePosition.UNCERTAIN, classifyFix(0.0, 150.0, null))
    }

    @Test fun bracketsCrossingsAndRequiresContinuousInsideEvidenceForDwell() {
        val fixes = listOf(fix(10, 200.0), fix(13, 150.0), fix(16, 0.0), fix(21, 0.0), fix(26, 0.0), fix(30, 200.0))
        val result = reconstructVisits(center, 150.0, fixes, 7_000, 10_000)
        assertEquals(listOf(
            Crossing(1, Transition.ENTER, 10_000, 16_000),
            Crossing(1, Transition.DWELL, 20_000, 26_000),
            Crossing(1, Transition.EXIT, 26_000, 30_000),
        ), result.crossings)
        val uncertain = fixes.toMutableList().apply { this[3] = fix(21, 0.0, null) }
        assertEquals(listOf(Transition.ENTER, Transition.EXIT),
            reconstructVisits(center, 150.0, uncertain, 12_000, 10_000).crossings.map { it.transition })
    }

    @Test fun gapsConflictingTimestampsAndJumpsCannotCreateAnEntry() {
        val fixes = listOf(fix(1, -250.0), fix(2, 250.0), fix(40, 0.0), fix(39, 250.0), fix(42, 0.0))
        val result = reconstructVisits(center, 150.0, fixes, 5_000, 2_000)
        assertEquals(emptyList<Crossing>(), result.crossings)
        assertEquals(2, result.coverageBreaks)
    }

    @Test fun preservesDuplicateInitialLateAndConflictingCallbacks() {
        val enter = Crossing(1, Transition.ENTER, 10_000, 16_000)
        val exit = Crossing(1, Transition.EXIT, 30_000, 32_000)
        fun event(time: Long, initial: Boolean = false) = ReferenceEvent("trial", "A", Transition.ENTER, time, initial)
        val result = matchReferenceCallbacks("trial", "A", listOf(enter, exit), listOf(
            event(4_000, initial = true), event(15_000), event(25_000), event(26_000), event(40_000),
            event(25_000).copy(trialId = "other"), event(25_000).copy(requestId = "B"),
        ), 12_000, 45_000)
        assertEquals(listOf(CallbackDisposition.INITIAL, CallbackDisposition.AMBIGUOUS, CallbackDisposition.MATCHED,
            CallbackDisposition.DUPLICATE, CallbackDisposition.LATE), result.callbacks.map { it.disposition })
        assertEquals(9_000L..15_000L, result.callbacks[2].latencyMillis)
        assertEquals(listOf(exit), result.unobserved)
    }

    @Test fun overlappingVisitsDoNotAssignAnAmbiguousCallback() {
        val first = Crossing(1, Transition.ENTER, 10_000, 11_000)
        val second = Crossing(2, Transition.ENTER, 15_000, 16_000)
        val event = ReferenceEvent("trial", "A", Transition.ENTER, 18_000)
        val result = matchReferenceCallbacks("trial", "A", listOf(first, second), listOf(event), 10_000, 22_000)
        assertEquals(CallbackDisposition.AMBIGUOUS, result.callbacks.single().disposition)
        assertEquals(emptyList<Crossing>(), result.unobserved)
        assertEquals(emptyList<Crossing>(), result.pending)
        assertEquals(listOf(first, second), result.inconclusive)
    }
}
