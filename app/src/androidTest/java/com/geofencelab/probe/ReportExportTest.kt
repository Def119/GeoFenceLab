package com.geofencelab.probe

import com.geofencelab.analysis.CallbackDisposition
import com.geofencelab.analysis.CallbackMatch
import com.geofencelab.analysis.Crossing
import com.geofencelab.analysis.CrossingComparison
import com.geofencelab.analysis.FenceComparison
import com.geofencelab.analysis.ReferenceEvent
import com.geofencelab.analysis.ReportFormat
import com.geofencelab.analysis.ReportRun
import com.geofencelab.analysis.Transition
import com.geofencelab.analysis.TrialComparison
import com.geofencelab.analysis.csvCell
import com.geofencelab.analysis.encodePreciseRoute
import com.geofencelab.analysis.encodeRedactedReport
import com.geofencelab.experiment.RecordedFix
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportExportTest {
    @Test fun exportsVersionedCountsAndTimingWithoutIdentifyingData() {
        val crossing = Crossing(1, Transition.ENTER, 10_000, 16_000)
        val event = ReferenceEvent("secret-trial", "secret-request", Transition.ENTER, 25_000)
        val match = CallbackMatch(event, CallbackDisposition.MATCHED, crossing, 9_000L..15_000L)
        val row = CrossingComparison(crossing, 10_000L..16_000L, match, "Android matched",
            "Possible alert · secret.package")
        val fence = FenceComparison("=secret-label", "Registered", listOf(row), listOf(match), 0, 0)
        val run = ReportRun(TrialComparison(42, listOf(fence), "secret details"), true)
        val json = encodeRedactedReport(listOf(run, run.copy(mock = false)), ReportFormat.JSON)
        val csv = encodeRedactedReport(listOf(run), ReportFormat.CSV)
        val report = JSONObject(json)
        assertEquals(1, report.getInt("schema_version"))
        assertEquals(8, report.getJSONArray("rows").length())
        assertEquals(9_000, report.getJSONArray("rows").getJSONObject(3).getInt("delay_min_ms"))
        assertEquals(1, report.getJSONArray("rows").getJSONObject(0).getInt("matched"))
        assertEquals(2, report.getJSONArray("rows").getJSONObject(4).getInt("run"))
        assertFalse(json.contains("secret"))
        assertFalse(csv.contains("secret"))
        assertTrue(csv.startsWith("schema_version,row_type,run,source"))
        assertEquals("\"' =1+1\"", csvCell(" =1+1"))
        assertEquals("\"'\t@SUM(1)\"", csvCell("\t@SUM(1)"))
        assertEquals("\"name\"\" quoted\"", csvCell("name\" quoted"))
    }

    @Test fun exactExportRoundTripsFullPrecisionThroughTheRouteImporter() {
        fun fix(latitude: Double, longitude: Double) = RecordedFix(
            trialId = "private", fixElapsedNanos = 1, fixAtMillis = 2, receivedElapsedMillis = 3,
            receivedAtMillis = 4, latitude = latitude, longitude = longitude, accuracyMeters = 5f, mock = true,
        )
        val samples = listOf(fix(0.0123456789012, -0.0456789012345), fix(0.0567890123456, -0.0789012345678))
        val gpx = encodePreciseRoute(samples)
        assertTrue(gpx.contains("version=\"1.1\""))
        assertFalse(gpx.contains("private"))
        assertEquals(samples.map { MockCoordinates(it.latitude, it.longitude) },
            importRoute(gpx.byteInputStream()).map { it.point })
    }
}
