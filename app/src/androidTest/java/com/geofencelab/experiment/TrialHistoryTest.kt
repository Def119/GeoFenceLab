package com.geofencelab.experiment

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.geofencelab.probe.NotificationCoverage
import com.geofencelab.probe.NotificationObservation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TrialHistoryTest {
    @Test
    fun ordersSourcesCountsBatchesAndDeletesOnlyClosedTrialEvidence() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = Room.inMemoryDatabaseBuilder(context, ExperimentStore::class.java).build()
        try {
            val dao = database.experiment()
            val trial = Trial("closed", 100, 10, state = SessionState.ACTIVE, processId = "test")
            dao.begin(trial, fenceAttempts(trial.id, 0.0, 0.0))
            dao.beginCoverage(NotificationCoverage("attached", trial.id, "test.target", "test", 101, 11))
            val metadata = NotificationObservation(
                sessionId = "attached", packageName = "test.target", notificationId = 1, kind = "Posted",
                postTimeMillis = 107, observedAtMillis = 108, observedElapsedMillis = 18,
            )
            dao.appendObservation(metadata, trialScoped = true)
            dao.appendObservation(metadata.copy(sessionId = "standalone"), trialScoped = false)
            dao.insertFixes(listOf(RecordedFix(
                trialId = trial.id, fixElapsedNanos = 12_000_000, fixAtMillis = 102,
                receivedElapsedMillis = 13, receivedAtMillis = 103,
                latitude = 0.0, longitude = 0.0, accuracyMeters = 10f, mock = false,
            )))
            val batch = CallbackBatch(
                trialId = trial.id, receivedAtMillis = 105, receivedElapsedMillis = 15,
                transition = 1, errorCode = null, requestIdsJson = """["closed-A","closed-B"]""",
                fixElapsedNanos = null, fixAtMillis = null, fixLatitude = null,
                fixLongitude = null, fixAccuracyMeters = null,
            )
            dao.insertCallback(batch)
            dao.insertCallback(batch.copy(receivedElapsedMillis = 16, transition = null, errorCode = 1000))
            assertFalse(dao.deleteClosedTrial(trial.id))

            dao.updateTrial(trial.copy(state = SessionState.STOPPED, stoppedAtMillis = 110))
            assertEquals(listOf(trial.id), dao.trialHistory(10).first().map { it.id })
            assertEquals(TrialCounts(1, 0, 0, 1, 0, 1, 1), dao.historyCounts(trial.id).first())
            val newer = dao.historyTimeline(trial.id, 2, 0).first()
            assertEquals(listOf("notification", "fence"), newer.map { it.source })
            assertNull(newer.last().latitude)
            val older = dao.historyTimeline(trial.id, 2, 2).first()
            assertEquals(listOf("fence", "fix"), older.map { it.source })
            val fencePage = dao.historyTimeline(trial.id, 1, 1, "fence").first()
            assertEquals(1, fencePage.single().transition)
            assertEquals("notification", dao.historyTimeline(trial.id, 2, 0, "notification").first().single().source)
            assertEquals(1, dao.historyTrail(trial.id, 10).first().size)

            assertTrue(dao.deleteClosedTrial(trial.id))
            dao.appendObservation(metadata, trialScoped = true)
            assertTrue(dao.trialHistory(10).first().isEmpty())
            assertEquals(0, dao.historyCounts(trial.id).first().total)
            assertTrue(dao.attempts(trial.id).first().isEmpty())
            assertTrue(dao.notificationCoverage(trial.id).first().isEmpty())
            assertTrue(dao.notificationObservations("attached").first().isEmpty())
            assertEquals("standalone", dao.notificationObservations(null).first().single().sessionId)
        } finally {
            database.close()
        }
    }
}
