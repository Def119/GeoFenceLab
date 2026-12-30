package com.geofencelab.probe

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

internal data class PlaybackOptions(
    val repeat: Boolean = false,
    val reverse: Boolean = false,
    val accuracyMeters: Float = 5f,
    val driftMeters: Double = 0.0,
    val seed: Long = 1,
    val skipEvery: Int = 0,
) {
    init {
        require(accuracyMeters in 1f..1_000f) { "Enter accuracy from 1 to 1,000 m." }
        require(driftMeters in 0.0..1_000.0) { "Enter drift from 0 to 1,000 m." }
        require(skipEvery == 0 || skipEvery in 2..3_600) { "Skip interval must be 0 or 2–3,600 fixes." }
    }

    fun skip(index: Long): Boolean = skipEvery > 0 && (index + 1) % skipEvery == 0L

    fun drift(point: MockCoordinates, index: Long): MockCoordinates {
        if (driftMeters == 0.0) return point
        val random = Random(seed xor index)
        val radius = sqrt(random.nextDouble()) * driftMeters
        val angle = random.nextDouble() * Math.PI * 2
        return point.offset(radius * sin(angle), radius * cos(angle))
    }
}

internal fun reverseRoute(points: List<RouteWaypoint>): List<RouteWaypoint> =
    points.indices.reversed().map { index ->
        points[index].copy(speedKmh = points.getOrNull(index - 1)?.speedKmh ?: points[index].speedKmh)
    }

internal class PlaybackTime(private val nowMillis: () -> Long) {
    private var started = nowMillis()
    private var accumulated = 0L
    var paused = false
        private set

    fun elapsed(): Long = accumulated + if (paused) 0 else (nowMillis() - started).coerceAtLeast(0)

    fun togglePause() {
        if (paused) {
            started = nowMillis()
        } else {
            accumulated = elapsed()
        }
        paused = !paused
    }
}

internal class RouteTimeline(private val points: List<RouteWaypoint>) {
    private data class Span(val start: Double, val end: Double, val from: MockCoordinates, val to: MockMapOffset?)
    private val spans: List<Span>
    val durationMillis: Long

    init {
        require(points.size >= 2) { "Add at least two waypoints." }
        var elapsed = 0.0
        val entries = mutableListOf<Span>()
        points.forEachIndexed { index, point ->
            val wait = point.waitSeconds * 1_000.0
            if (wait > 0) {
                entries += Span(elapsed, elapsed + wait, point.point, null)
                elapsed += wait
            }
            val next = points.getOrNull(index + 1) ?: return@forEachIndexed
            val offset = point.point.offsetTo(next.point)
            val transit = kotlin.math.hypot(offset.east, offset.north) * 3_600 / point.speedKmh
            if (transit > 0) {
                entries += Span(elapsed, elapsed + transit, point.point, offset)
                elapsed += transit
            }
        }
        spans = entries
        durationMillis = kotlin.math.ceil(elapsed).toLong()
    }

    fun pointAt(elapsedMillis: Long): MockCoordinates {
        val time = elapsedMillis.coerceAtLeast(0).toDouble()
        var start = 0
        var end = spans.size
        while (start < end) {
            val middle = (start + end) / 2
            if (spans[middle].end <= time) start = middle + 1 else end = middle
        }
        val span = spans.getOrNull(start) ?: return points.last().point
        val offset = span.to ?: return span.from
        val ratio = (time - span.start) / (span.end - span.start)
        return span.from.offset(offset.east * ratio, offset.north * ratio)
    }
}

internal data class PlaybackSample(val index: Long, val plannedMillis: Long, val routeMillis: Long, val cycle: Long)

internal class PlaybackSchedule(private val duration: Long, private val repeat: Boolean) {
    private val last = (duration + 999) / 1_000
    private val samplesPerPass = last + 1
    // Leave the destination visible for one normal sample interval before restarting.
    private val passMillis = duration + 1_000

    fun isTerminal(index: Long): Boolean = !repeat && index >= last

    fun at(index: Long): PlaybackSample {
        val pass = if (repeat) index / samplesPerPass else 0L
        val local = if (repeat) index % samplesPerPass else index
        val routeMillis = minOf(duration, local * 1_000)
        return PlaybackSample(index, pass * passMillis + routeMillis, routeMillis, pass + 1)
    }

    fun latest(elapsed: Long): PlaybackSample {
        val pass = if (repeat) elapsed / passMillis else 0L
        val local = if (repeat) elapsed % passMillis else elapsed
        val localIndex = if (local >= duration) last else local / 1_000
        return at(pass * samplesPerPass + localIndex)
    }
}

internal enum class PlaybackPhase { IDLE, STARTING, PLAYING, PAUSED, STOPPING, COMPLETE, STOPPED, FAILED }

internal data class InjectionEvent(
    val index: Long,
    val plannedMillis: Long,
    val submittedMillis: Long?,
    val acceptedMillis: Long?,
    val outcome: String,
)

internal data class RoutePlaybackStatus(
    val phase: PlaybackPhase = PlaybackPhase.IDLE,
    val elapsedMillis: Long = 0,
    val durationMillis: Long = 0,
    val accepted: Int = 0,
    val missed: Long = 0,
    val cycle: Long = 1,
    val message: String? = null,
    val events: List<InjectionEvent> = emptyList(),
    val point: MockCoordinates? = null,
    val startedElapsedMillis: Long? = null,
    val referenceTrialId: String? = null,
) {
    val inProgress: Boolean
        get() = phase in setOf(PlaybackPhase.STARTING, PlaybackPhase.PLAYING, PlaybackPhase.PAUSED, PlaybackPhase.STOPPING)
}
