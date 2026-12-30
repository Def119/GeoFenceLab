package com.geofencelab.experiment

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SessionMaintenanceTest {
    @Test
    fun maintenanceRetainsOpenSessionAndPrunesExpiredSessionWithItsChildren() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, ExperimentStore::class.java).build()
        try {
            val dao = db.experiment()
            val old = Trial("old", 10, 1, stoppedAtMillis = 20, state = SessionState.STOPPED)
            dao.insertTrial(old)
            dao.insertAttempts(fenceAttempts(old.id, 0.0, 0.0))
            dao.insertCallback(CallbackBatch(
                trialId = old.id, receivedAtMillis = 15, receivedElapsedMillis = 2,
                transition = 1, errorCode = null, requestIdsJson = "[]",
                fixElapsedNanos = null, fixAtMillis = null, fixLatitude = null,
                fixLongitude = null, fixAccuracyMeters = null,
            ))
            val active = Trial("active", 30, 3, state = SessionState.ACTIVE, processId = "previous")
            dao.begin(active, fenceAttempts(active.id, 0.0, 0.0))

            dao.maintain("current", 25)
            assertEquals(SessionState.INTERRUPTED, dao.activeTrial()?.state)
            assertEquals(3, dao.attempts(active.id).first().size)
            assertEquals(0, dao.attempts(old.id).first().size)
            assertEquals(0, dao.callbacks(old.id).first().size)

            val recovered = requireNotNull(dao.activeTrial())
            dao.updateTrial(recovered.copy(state = recovered.state.moveTo(SessionState.STOPPING)))
            val stopping = requireNotNull(dao.activeTrial())
            dao.updateTrial(stopping.copy(state = stopping.state.moveTo(SessionState.STOPPED), stoppedAtMillis = 40))
            assertNull(dao.activeTrial())
        } finally {
            db.close()
        }
    }
}
