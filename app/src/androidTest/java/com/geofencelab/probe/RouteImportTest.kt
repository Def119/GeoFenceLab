package com.geofencelab.probe

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.geofencelab.experiment.ExperimentStore
import com.geofencelab.experiment.RecordedFix
import com.geofencelab.experiment.SessionState
import com.geofencelab.experiment.Trial
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RouteImportTest {
    @Test
    fun readsConnectedGpxAndKmlRoutes() {
        val gpx = """<gpx xmlns="http://www.topografix.com/GPX/1/1"><trk><trkseg><trkpt lat="1" lon="2"/><trkpt lat="3" lon="4"/></trkseg></trk></gpx>"""
        val kml = """<kml xmlns="http://www.opengis.net/kml/2.2"><Placemark><LineString><coordinates>2,1,0 4,3,0</coordinates></LineString></Placemark></kml>"""
        val expected = listOf(MockCoordinates(1.0, 2.0), MockCoordinates(3.0, 4.0))
        assertEquals(expected, importRoute(gpx.byteInputStream()).map { it.point })
        assertEquals(expected, importRoute(kml.byteInputStream()).map { it.point })
    }

    @Test
    fun rejectsUnsafeOversizedAndBrokenTracks() {
        val bad = listOf(
            """<!DOCTYPE gpx [<!ENTITY x SYSTEM "file:///unread">]><gpx/>""",
            """<gpx><rte><rtept lat="0" lon="0"/><rtept lat="91" lon="0"/></rte></gpx>""",
            """<gpx><trk><trkseg/><trkseg/></trk></gpx>""",
            """<gpx><rte><rtept lat="0" lon="0"/><rtept lat="1" lon="1"/><rtept lat="2" lon="2"/></rte></broken>""",
            """<kml><LineString><coordinates>1,2,0 broken</coordinates></LineString></kml>""",
        )
        bad.forEach { xml -> assertTrue(runCatching { importRoute(xml.byteInputStream()) }.isFailure) }
        assertTrue(runCatching { importRoute(ByteArray(1_048_577).inputStream()) }.isFailure)
    }

    @Test
    fun recordedRouteUsesClosedTrialAndChronologicalFixes() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, ExperimentStore::class.java).build()
        try {
            val dao = db.experiment()
            val trial = Trial("route", 1, 1, state = SessionState.ACTIVE)
            dao.insertTrial(trial)
            val point = RecordedFix(
                trialId = trial.id, fixElapsedNanos = 2, fixAtMillis = 2,
                receivedElapsedMillis = 3, receivedAtMillis = 3,
                latitude = 0.0, longitude = 0.0, accuracyMeters = null, mock = false,
            )
            dao.insertFixes(listOf(point.copy(fixElapsedNanos = 3, longitude = 0.01), point))
            assertTrue(dao.recordedRoute(trial.id, 10).isEmpty())
            dao.updateTrial(trial.copy(state = SessionState.STOPPED, stoppedAtMillis = 5))
            assertEquals(listOf(0.0, 0.01), dao.recordedRoute(trial.id, 10).map { it.longitude })
            assertEquals(listOf(0.0), dao.recordedRoute(trial.id, 1).map { it.longitude })
        } finally {
            db.close()
        }
    }
}
