package com.geofencelab.probe

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.geofencelab.analysis.compareTrial
import com.geofencelab.experiment.CallbackBatch
import com.geofencelab.experiment.ExperimentStore
import com.geofencelab.experiment.FenceAttempt
import com.geofencelab.experiment.RecordedFix
import com.geofencelab.experiment.SessionState
import com.geofencelab.experiment.Trial
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FenceComparisonTest {
    @Test fun stoppedTrialUsesSavedMockSamplesAndObservedTargetPosts() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, ExperimentStore::class.java).build()
        try {
            val dao = database.experiment()
            val trial = Trial("fixture", 0, 0, state = SessionState.ACTIVE)
            val fence = FenceAttempt("a", trial.id, "Fixture", 0.0, 0.0, "Registered", 1, 1)
            dao.insertTrial(trial)
            dao.insertAttempts(listOf(fence))
            fun sample(time: Long, longitude: Double) = RecordedFix(
                trialId = trial.id, fixElapsedNanos = time * 1_000_000,
                fixAtMillis = time, receivedElapsedMillis = time, receivedAtMillis = time,
                latitude = 0.0, longitude = longitude, accuracyMeters = 5f, mock = true,
            )
            dao.appendSimulationFix(sample(10_000, 0.004))
            dao.appendSimulationFix(sample(16_000, 0.0))
            dao.insertCallback(CallbackBatch(
                trialId = trial.id, receivedAtMillis = 25_000, receivedElapsedMillis = 25_000,
                transition = 1, errorCode = null, requestIdsJson = "[\"a\"]",
                fixElapsedNanos = null, fixAtMillis = null, fixLatitude = null,
                fixLongitude = null, fixAccuracyMeters = null,
            ))
            dao.insertCoverage(NotificationCoverage("coverage", trial.id, "example.target", "fixture", 0, 0,
                endedAtMillis = 400_000, endedElapsedMillis = 400_000))
            dao.insertObservation(NotificationObservation(
                sessionId = "coverage", packageName = "example.target", notificationId = 1, kind = "Posted",
                postTimeMillis = 27_000, observedAtMillis = 27_000, observedElapsedMillis = 27_000,
            ))
            val closed = trial.copy(state = SessionState.STOPPED, stoppedAtMillis = 400_000, stoppedElapsedMillis = 400_000)
            dao.updateTrial(closed)
            dao.appendSimulationFix(sample(29_000, 0.004))

            val fixes = dao.recordedRoute(trial.id, 10)
            val callbacks = dao.callbacks(trial.id).first()
            val coverage = dao.notificationCoverage(trial.id).first()
            val notifications = dao.trialNotifications(trial.id).first()
            assertEquals(2, fixes.size)
            val result = compareTrial(closed, listOf(fence), fixes, callbacks, coverage, notifications, mock = true)
            val enter = result.fences.single().rows.single()
            assertEquals(10_000L..16_000L, enter.estimatedWindowMillis)
            assertEquals(9_000L..15_000L, enter.reference?.latencyMillis)
            assertEquals("Possible alert · example.target", enter.targetStatus)
            val overlapping = compareTrial(closed, listOf(fence, fence.copy(requestId = "b")), fixes,
                callbacks, coverage, notifications, mock = true)
            assertTrue(overlapping.fences.all { it.rows.single().targetStatus == "Target alert correlation ambiguous" })
            val real = compareTrial(closed, listOf(fence), fixes, callbacks, coverage, notifications, mock = false)
            assertEquals(0, real.sampleCount)
            assertTrue(real.fences.single().rows.isEmpty())
        } finally {
            database.close()
        }
    }
}
