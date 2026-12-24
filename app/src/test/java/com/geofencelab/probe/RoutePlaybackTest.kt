package com.geofencelab.probe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutePlaybackTest {
    @Test
    fun travels300MetersAt50KmhIn21Point6Seconds() {
        val origin = MockCoordinates(0.0, 0.0)
        val destination = origin.offset(300.0, 0.0)
        val timeline = RouteTimeline(listOf(RouteWaypoint(origin, 50.0), RouteWaypoint(destination)))
        assertEquals(21_600.0, timeline.durationMillis.toDouble(), 1.0)
        assertEquals(150.0, origin.distanceTo(timeline.pointAt(10_800)), 0.01)
        assertEquals(destination, timeline.pointAt(timeline.durationMillis))
    }

    @Test
    fun pauseUsesMonotonicElapsedTimeAndExcludesThePause() {
        var now = 10_000L
        val clock = PlaybackTime { now }
        now += 4_000
        clock.togglePause()
        now += 30_000
        assertEquals(4_000L, clock.elapsed())
        clock.togglePause()
        now += 500
        assertEquals(4_500L, clock.elapsed())
    }

    @Test
    fun samplesHoldTurnAndDuplicateStationsAtTheirActualTimes() {
        val start = MockCoordinates(0.0, 0.0)
        val east = start.offset(300.0, 0.0)
        val north = east.offset(0.0, 100.0)
        val timeline = RouteTimeline(listOf(
            RouteWaypoint(start, 50.0, 2),
            RouteWaypoint(east, 36.0),
            RouteWaypoint(east, 36.0, 1),
            RouteWaypoint(north),
        ))
        assertEquals(start, timeline.pointAt(1_999))
        assertEquals(150.0, start.distanceTo(timeline.pointAt(12_800)), 0.01)
        assertEquals(0.0, east.distanceTo(timeline.pointAt(24_000)), 0.01)
        assertEquals(50.0, east.distanceTo(timeline.pointAt(29_600)), 0.01)
        assertEquals(north, timeline.pointAt(timeline.durationMillis))
    }

    @Test
    fun reversePreservesSegmentSpeedsAndDriftReplaysBySeedAndTick() {
        val start = MockCoordinates(0.0, 0.0)
        val points = listOf(RouteWaypoint(start, 30.0), RouteWaypoint(start.offset(30.0, 0.0), 60.0),
            RouteWaypoint(start.offset(60.0, 0.0), 90.0))
        val reversed = reverseRoute(points)
        assertEquals(listOf(60.0, 30.0), reversed.dropLast(1).map { it.speedKmh })
        assertEquals(previewRoute(points).seconds, previewRoute(reversed).seconds, 0.001)
        val options = PlaybackOptions(seed = 7, driftMeters = 20.0, skipEvery = 3)
        assertEquals(options.drift(start, 17), options.copy().drift(start, 17))
        assertTrue(start.distanceTo(options.drift(start, 17)) <= 20.0)
        assertTrue(options.skip(2))
        assertTrue(!options.skip(1))
    }

    @Test
    fun repeatSamplesTheEndpointBeforeRestartAndSkipsLateTicks() {
        val schedule = PlaybackSchedule(21_600, repeat = true)
        assertEquals(PlaybackSample(22, 21_600, 21_600, 1), schedule.latest(21_900))
        assertEquals(PlaybackSample(23, 22_600, 0, 2), schedule.latest(22_600))
        assertEquals(5L, schedule.latest(5_950).index)
        assertTrue(PlaybackSchedule(21_600, repeat = false).isTerminal(22))
    }
}
