package com.geofencelab.experiment

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FencePresetTest {
    @Test
    fun importedSettingsRoundTripThroughRoom() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, ExperimentStore::class.java).build()
        try {
            val json = """
                {"version":1,"fences":[{"label":"Test","latitude":0.01,"longitude":-0.02,
                 "radiusMeters":220,"transitions":5,"initialTriggers":1,"dwellSeconds":20,
                 "expiryMinutes":15,"responsivenessSeconds":10}]}
            """.trimIndent()
            val fences = json.byteInputStream().use(FencePresetJson::read)
            assertEquals(FenceDefinition("Test", 0.01, -0.02, 220, 5, 1, 20, 15, 10), fences.single())
            val dao = db.experiment()
            dao.saveFencePreset(SavedFencePreset("Fixture", FencePresetJson.encode(fences)))
            val stored = dao.fencePresets().first().single()
            assertEquals(fences, FencePresetJson.decode(stored.json))
            dao.deleteFencePreset(stored.name)
            assertTrue(dao.fencePresets().first().isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun rejectsFractionalSettingsAndUnsupportedTriggers() {
        val invalid = """
            {"version":1,"fences":[{"label":"A","latitude":0,"longitude":0,"radiusMeters":2.5}]}
        """.trimIndent()
        assertTrue(runCatching { FencePresetJson.decode(invalid) }.isFailure)
        assertTrue(runCatching {
            validateFences(listOf(FenceDefinition("A", 0.0, 0.0, transitions = 1, initialTriggers = 2)))
        }.isFailure)
        assertTrue(runCatching { FencePresetJson.read(ByteArray(65_537).inputStream()) }.isFailure)
    }
}
