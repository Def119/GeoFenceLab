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
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TrialNotificationCoverageTest {
    @Test
    fun trialMetadataIsSeparatedFromStandaloneAndCoverageEndsOnProcessLoss() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, ExperimentStore::class.java).build()
        try {
            val dao = db.experiment()
            val old = Trial("old", 10, 2, state = SessionState.ACTIVE, processId = "previous")
            dao.insertTrial(old)
            dao.beginCoverage(NotificationCoverage("attached", old.id, "test.target", "previous", 12, 4))
            val observation = NotificationObservation(
                sessionId = "attached", packageName = "test.target", notificationId = 1, kind = "Posted",
                postTimeMillis = 13, observedAtMillis = 14, observedElapsedMillis = 6,
            )
            dao.insertObservation(observation.copy(sessionId = "standalone"))
            dao.insertObservation(observation)
            assertEquals("attached", dao.trialNotifications(old.id).first().single().sessionId)
            assertEquals("standalone", dao.notificationObservations(null).first().single().sessionId)
            assertEquals(0, dao.callbacks(old.id).first().size)

            dao.maintain("current", 0)
            val coverage = dao.notificationCoverage(old.id).first().single()
            assertEquals("App process ended; end time unknown", coverage.endReason)
            assertNull(coverage.endedAtMillis)
            dao.endCoverage(coverage.id, 30, 22, "Trial stopped.")
            assertEquals("App process ended; end time unknown", dao.notificationCoverage(old.id).first().single().endReason)
        } finally {
            db.close()
        }
    }
}
