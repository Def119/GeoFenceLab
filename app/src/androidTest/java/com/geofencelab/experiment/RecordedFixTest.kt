package com.geofencelab.experiment

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RecordedFixTest {
    @Test
    fun recordsOnlyDuringActiveSubscriptionAndDeduplicatesFixTime() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, ExperimentStore::class.java).build()
        try {
            val dao = db.experiment()
            dao.insertTrial(Trial("synthetic", 10, 1, state = SessionState.ACTIVE))
            val fix = RecordedFix(
                trialId = "synthetic", fixElapsedNanos = 2_000_000,
                fixAtMillis = 11, receivedElapsedMillis = 3, receivedAtMillis = 12,
                latitude = 0.0, longitude = 0.0, accuracyMeters = 5f, mock = true,
            )
            dao.appendFixes(fix.trialId, listOf(fix))
            assertEquals(0, dao.fixCount(fix.trialId).first())
            assertEquals(1, dao.beginRecording(fix.trialId, RecordingProfile.PASSIVE.name))
            dao.appendFixes(fix.trialId, listOf(fix, fix))
            assertEquals(1, dao.fixCount(fix.trialId).first())
            assertEquals(5f, dao.latestFixes(fix.trialId).first().single().accuracyMeters)
            dao.endRecording(fix.trialId, null)
            dao.appendFixes(fix.trialId, listOf(fix.copy(fixElapsedNanos = 4_000_000)))
            assertEquals(1, dao.fixCount(fix.trialId).first())
        } finally {
            db.close()
        }
    }
}
