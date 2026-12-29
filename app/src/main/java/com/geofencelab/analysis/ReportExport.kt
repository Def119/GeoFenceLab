package com.geofencelab.analysis

import com.geofencelab.experiment.RecordedFix
import com.geofencelab.probe.MAX_ROUTE_POINTS
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

internal enum class ReportFormat { JSON, CSV }

internal data class ReportRun(val comparison: TrialComparison, val mock: Boolean)

internal data class ComparisonCounts(val matched: Int, val unobserved: Int, val inconclusive: Int) {
    val eligible get() = matched + unobserved
}

internal fun TrialComparison.counts(): ComparisonCounts {
    val rows = fences.flatMap { it.rows }
    val matched = rows.count { it.reference != null }
    val missing = rows.count { it.referenceStatus == "No Android callback observed in window" }
    return ComparisonCounts(matched, missing, rows.size - matched - missing)
}

private val columns = listOf(
    "schema_version", "row_type", "run", "source", "fence", "visit", "transition",
    "sample_count", "matched", "unobserved", "inconclusive", "android_status", "target_status",
    "earliest_ms", "latest_ms", "delay_min_ms", "delay_max_ms", "coverage_breaks", "callback_errors",
    "setup_status", "issue", "callback_disposition", "callback_count",
)

internal fun encodeRedactedReport(runs: List<ReportRun>, format: ReportFormat): String {
    val rows = mutableListOf<Map<String, Any>>()
    runs.forEachIndexed { runIndex, run ->
        val base = mapOf("schema_version" to 1, "run" to runIndex + 1, "source" to if (run.mock) "mock" else "real")
        val report = run.comparison
        val counts = report.counts()
        rows += base + mapOf(
            "row_type" to "run", "sample_count" to report.sampleCount, "matched" to counts.matched,
            "unobserved" to counts.unobserved, "inconclusive" to counts.inconclusive,
            "issue" to if (report.issue == null) "none" else "limited_evidence",
        )
        report.fences.forEachIndexed { fenceIndex, fence ->
            val key = base + ("fence" to fenceIndex + 1)
            rows += key + mapOf(
                "row_type" to "fence", "setup_status" to if (fence.setup == "Registered") "registered" else "unavailable",
                "coverage_breaks" to fence.coverageBreaks, "callback_errors" to fence.errors,
            )
            fence.callbacks.groupingBy { it.disposition }.eachCount().forEach { (disposition, count) ->
                rows += key + mapOf("row_type" to "callback_summary",
                    "callback_disposition" to disposition.name.lowercase(Locale.ROOT), "callback_count" to count)
            }
            fence.rows.forEach { row ->
                val latency = row.reference?.latencyMillis
                val timing = if (latency == null) emptyMap() else mapOf(
                    "delay_min_ms" to latency.first, "delay_max_ms" to latency.last,
                )
                rows += key + mapOf(
                    "row_type" to "crossing", "visit" to row.crossing.visit,
                    "transition" to row.crossing.transition.name.lowercase(Locale.ROOT),
                    "earliest_ms" to row.estimatedWindowMillis.first, "latest_ms" to row.estimatedWindowMillis.last,
                    "android_status" to when (row.referenceStatus) {
                        "Android matched" -> "matched"
                        "Android match inconclusive" -> "inconclusive"
                        "Observation window ended early" -> "window_incomplete"
                        "No Android callback observed in window" -> "unobserved"
                        else -> "unknown"
                    },
                    "target_status" to when {
                        row.targetStatus.startsWith("Possible alert · ") -> "possible_alert"
                        row.targetStatus == "Target alert correlation ambiguous" -> "ambiguous"
                        row.targetStatus == "No target alert observed in window" -> "unobserved"
                        else -> "unknown"
                    },
                ) + timing
            }
        }
    }
    return when (format) {
        ReportFormat.JSON -> JSONObject().put("schema_version", 1).put("report_type", "geofencelab_comparison")
            .put("rows", JSONArray(rows.map { JSONObject(it) })).toString(2)
        ReportFormat.CSV -> buildString {
            append(columns.joinToString(",")).append("\r\n")
            rows.forEach { row ->
                append(columns.joinToString(",") { column -> csvCell(row[column]) }).append("\r\n")
            }
        }
    }
}

internal fun csvCell(value: Any?): String {
    if (value == null) return ""
    if (value is Number) return value.toString()
    val raw = value.toString()
    val safe = if (raw.firstOrNull() in listOf('\t', '\r', '\n') ||
        raw.trimStart().firstOrNull() in listOf('=', '+', '-', '@')
    ) "'$raw" else raw
    return "\"${safe.replace("\"", "\"\"")}\""
}

internal fun encodePreciseRoute(fixes: List<RecordedFix>): String {
    require(fixes.size in 2..MAX_ROUTE_POINTS) { "Exact route export requires 2 to $MAX_ROUTE_POINTS saved points." }
    require(fixes.all { it.latitude in -90.0..90.0 && it.longitude in -180.0..180.0 }) {
        "The saved route contains invalid coordinates."
    }
    return buildString {
        appendLine("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
        appendLine("<gpx version=\"1.1\" creator=\"GeoFenceLab\" xmlns=\"http://www.topografix.com/GPX/1/1\"><trk><trkseg>")
        fixes.forEach { appendLine("<trkpt lat=\"${it.latitude}\" lon=\"${it.longitude}\"/>") }
        appendLine("</trkseg></trk></gpx>")
    }
}
