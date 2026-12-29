package com.geofencelab.probe

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.geofencelab.analysis.ReportFormat
import com.geofencelab.analysis.ReportRun
import com.geofencelab.analysis.compareTrial
import com.geofencelab.analysis.counts
import com.geofencelab.analysis.encodeRedactedReport
import com.geofencelab.experiment.CallbackBatch
import com.geofencelab.experiment.ExperimentStore
import com.geofencelab.experiment.FenceAttempt
import com.geofencelab.experiment.RecordedFix
import com.geofencelab.experiment.SessionState
import com.geofencelab.experiment.Trial
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class PhaseThreeExitTest {
    private val center = MockCoordinates(0.0, 0.0)
    private val trial = Trial("fixture", 1_000_000, 0, stoppedAtMillis = 1_600_000,
        stoppedElapsedMillis = 600_000, state = SessionState.STOPPED)
    private val fences = listOf(0.0, 600.0, 1_200.0).mapIndexed { index, offset ->
        FenceAttempt("fixture-$index", trial.id, "Fence $index", 0.0, center.offset(offset, 0.0).longitude,
            "Registered", 1_000_001, 1, radiusMeters = 150, dwellSeconds = 60)
    }

    private fun sample(seconds: Int, offset: Double): RecordedFix {
        val relative = seconds * 1_000L
        val adjustedWall = trial.startedAtMillis + relative - if (seconds >= 60) 3_600_000 else 0
        return RecordedFix(trialId = trial.id, fixElapsedNanos = relative * 1_000_000L,
            fixAtMillis = adjustedWall, receivedElapsedMillis = relative, receivedAtMillis = adjustedWall,
            latitude = 0.0, longitude = center.offset(offset, 0.0).longitude, accuracyMeters = 5f, mock = true)
    }
    private fun samples(hold: Int = 0): List<RecordedFix> = (0..144 + hold).map { seconds ->
        val travel = when {
            seconds <= 72 -> seconds
            seconds <= 72 + hold -> 72
            else -> seconds - hold
        }
        sample(seconds, -400.0 + travel * (50.0 / 3.6))
    }
    private fun callback(index: Int, seconds: Int, transition: Int = 1) = CallbackBatch(
        trialId = trial.id, receivedAtMillis = 1_000_000L + seconds * 1_000, receivedElapsedMillis = seconds * 1_000L,
        transition = transition, errorCode = null, requestIdsJson = "[\"fixture-$index\"]",
        fixElapsedNanos = null, fixAtMillis = null, fixLatitude = null, fixLongitude = null, fixAccuracyMeters = null,
    )

    @Test fun threeFenceRouteReconcilesElapsedTimeDespiteWallClockJump() = runBlocking {
        val input = listOf(callback(0, 25), callback(0, 26), callback(1, 70), callback(2, 110))
        val report = compareTrial(trial, fences, samples(), input, emptyList(), emptyList(), mock = true)
        val entries = report.fences.map { it.rows.first() }
        assertEquals(listOf(17_000L..19_000L, 60_000L..62_000L, 104_000L..105_000L),
            entries.map { it.estimatedWindowMillis })
        assertEquals(listOf(6_000L..8_000L, 8_000L..10_000L, 5_000L..6_000L),
            entries.map { it.reference?.latencyMillis })
        assertTrue(report.fences.all { it.rows.size == 2 })
        assertEquals(3, report.counts().matched)
        assertEquals(3, report.counts().unobserved)
        val rows = JSONObject(encodeRedactedReport(listOf(ReportRun(report, true)), ReportFormat.JSON)).getJSONArray("rows")
        assertEquals(4, (0 until rows.length()).sumOf { rows.getJSONObject(it).optInt("callback_count") })
    }

    @Test fun dwellGapRejectedSetupAndInterruptedTimingStayDistinct() = runBlocking {
        val held = compareTrial(trial, fences, samples(hold = 90), emptyList(), emptyList(), emptyList(), mock = true)
        assertEquals(listOf(0, 1, 0), held.fences.map { fence -> fence.rows.count { it.crossing.transition.name == "DWELL" } })
        val gap = samples().filterNot { it.receivedElapsedMillis in 99_000..119_000 }
        val partialFences = fences.mapIndexed { index, fence -> if (index == 1) fence.copy(result = "Rejected") else fence }
        val incomplete = compareTrial(trial, partialFences, gap, listOf(callback(0, 25), callback(2, 120)),
            emptyList(), emptyList(), mock = true)
        assertEquals(1, incomplete.counts().matched)
        assertTrue(incomplete.fences[1].rows.isEmpty())
        assertTrue(incomplete.fences[2].rows.none { it.crossing.transition.name == "ENTER" })
        assertTrue(incomplete.fences[2].coverageBreaks > 0)
        val interrupted = compareTrial(trial.copy(stoppedElapsedMillis = null), fences, samples(), emptyList(),
            emptyList(), emptyList(), mock = true)
        assertTrue(interrupted.fences.isEmpty())
        assertEquals("This trial has no reliable elapsed stop time.", interrupted.issue)
    }

    @Test fun fiveHourRecordedTraceSurvivesDatabaseReopenAndScopedDeletion() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "exit-fixture-${UUID.randomUUID()}.db"
        val longTrial = trial.copy(stoppedElapsedMillis = 18_010_000, stoppedAtMillis = 19_010_000)
        try {
            Room.databaseBuilder(context, ExperimentStore::class.java, name).build().let { db ->
                try {
                    val dao = db.experiment()
                    dao.insertTrial(longTrial)
                    dao.insertAttempts(fences)
                    (1..18_000).chunked(500).forEach { seconds ->
                        dao.insertFixes(seconds.map { sample(it, -400.0) })
                    }
                } finally {
                    db.close()
                }
            }
            Room.databaseBuilder(context, ExperimentStore::class.java, name).build().let { db ->
                try {
                    val dao = db.experiment()
                    val trail = dao.recordedRoute(longTrial.id, 20_001)
                    assertEquals(18_000, trail.size)
                    assertEquals(18_000_000_000_000L, trail.last().fixElapsedNanos)
                    val result = compareTrial(longTrial, fences, trail, emptyList(), emptyList(), emptyList(), mock = true)
                    assertEquals(18_000, result.sampleCount)
                    assertTrue(result.fences.all { it.rows.isEmpty() })
                    assertTrue(dao.deleteClosedTrial(longTrial.id))
                    assertTrue(dao.recordedRoute(longTrial.id, 20_001).isEmpty())
                    assertTrue(dao.attempts(longTrial.id).first().isEmpty())
                } finally {
                    db.close()
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }
}
