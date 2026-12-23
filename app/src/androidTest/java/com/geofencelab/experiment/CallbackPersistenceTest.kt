package com.geofencelab.experiment

import android.content.Context
import android.content.Intent
import android.os.Parcelable
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CallbackPersistenceTest {
    @Test
    fun batchedTransitionWithoutLocationSurvivesDatabaseReopen() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = "test-${UUID.randomUUID()}.db"
        val trial = Trial("synthetic-trial", 1000, 500)
        val attempts = fenceAttempts(trial.id, 0.0, 0.0)
        val ids = listOf(attempts[0].requestId, attempts[2].requestId)
        val intent = Intent(FenceReceiver.ACTION)
            .putExtra("com.google.android.location.intent.extra.transition", Geofence.GEOFENCE_TRANSITION_ENTER)
            .putExtra("com.google.android.location.intent.extra.geofence_list", ArrayList(ids.map(::parcelFence)))
        val batch = requireNotNull(decodeCallback(intent, trial.id, 2000, 1500))

        try {
            withDatabase(context, database) { db ->
                val dao = db.experiment()
                dao.begin(trial, attempts)
                dao.updateAttempt(attempts[0].copy(result = "Registered", completedAtMillis = 1100, completedElapsedMillis = 600))
                dao.insertCallback(batch)
            }
            withDatabase(context, database) { db ->
                val dao = db.experiment()
                val saved = dao.callbacks(trial.id).first().single()
                assertEquals(saved, batch.copy(id = saved.id))
                val savedIds = JSONArray(saved.requestIdsJson)
                assertEquals(ids, List(savedIds.length()) { savedIds.getString(it) })
                assertEquals(Geofence.GEOFENCE_TRANSITION_ENTER, saved.transition)
                assertNull(saved.fixElapsedNanos)
                assertNull(saved.fixAtMillis)
                assertNull(saved.fixLatitude)
                assertNull(saved.fixLongitude)
                assertNull(saved.fixAccuracyMeters)
                assertEquals("Registered", dao.attempts(trial.id).first()[0].result)
                assertNull(dao.attempts(trial.id).first()[1].result)
            }
        } finally {
            context.deleteDatabase(database)
        }
        Unit
    }

    @Test
    fun playServicesErrorDoesNotBecomeATransition() {
        val intent = Intent(FenceReceiver.ACTION)
            .putExtra("gms_error_code", GeofenceStatusCodes.GEOFENCE_NOT_AVAILABLE)
        val batch = requireNotNull(decodeCallback(intent, "synthetic-trial", 2000, 1500))
        assertEquals(GeofenceStatusCodes.GEOFENCE_NOT_AVAILABLE, batch.errorCode)
        assertNull(batch.transition)
        assertEquals(0, JSONArray(batch.requestIdsJson).length())
        assertNull(batch.fixAtMillis)
    }

    private suspend fun withDatabase(
        context: Context,
        name: String,
        block: suspend (ExperimentStore) -> Unit,
    ) {
        val db = Room.databaseBuilder(context, ExperimentStore::class.java, name).build()
        try {
            block(db)
        } finally {
            db.close()
        }
    }


    // Fabricated fixture for the pinned Play services intent decoder. Production uses fromIntent.
    private fun parcelFence(id: String): ByteArray {
        val fence = Geofence.Builder()
            .setRequestId(id)
            .setCircularRegion(0.0, 0.0, 150f)
            .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER)
            .setExpirationDuration(1_000)
            .build()
        val parcel = android.os.Parcel.obtain()
        return try {
            (fence as Parcelable).writeToParcel(parcel, 0)
            parcel.marshall()
        } finally {
            parcel.recycle()
        }
    }
}
