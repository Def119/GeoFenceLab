package com.geofencelab.probe

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.geofencelab.experiment.ExperimentStore
import com.geofencelab.experiment.LocationRecorderService
import com.geofencelab.experiment.RecordedFix
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import android.location.Location
import android.os.SystemClock
import androidx.core.location.LocationCompat
import com.geofencelab.experiment.hasFineLocation
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private const val MOCK_WINDOW_MILLIS = 30_000L

internal enum class MockReadiness(val message: String) {
    PLAY_SERVICES_UNAVAILABLE("Google Play services is unavailable."),
    PRECISE_LOCATION_REQUIRED("Grant precise location in the Trial tab."),
    MOCK_APP_NOT_SELECTED("Select GeoFenceLab as the mock location app in Developer options."),
    READY("Ready · GeoFenceLab is selected for mock location."),
}

internal data class MockPointStatus(
    val active: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
    val fix: String? = null,
    val readiness: MockReadiness? = null,
    val point: MockCoordinates? = null,
    val holding: Boolean = false,
    val acceptedFixes: Int = 0,
)

internal data class RouteTrialHooks(
    val begin: suspend () -> Unit,
    val finish: suspend (PlaybackPhase, String?) -> Unit,
)

internal class MockPointProbe private constructor(context: Context) {
    companion object {
        @Volatile private var instance: MockPointProbe? = null

        fun get(context: Context): MockPointProbe = instance ?: synchronized(this) {
            instance ?: MockPointProbe(context).also { instance = it }
        }
    }
    private val app = context.applicationContext
    private val client = LocationServices.getFusedLocationProviderClient(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val operation = Mutex()
    private val state = MutableStateFlow(MockPointStatus())
    private var expiry: Job? = null
    private var hold: Job? = null
    private var revision = 0

    val status = state.asStateFlow()
    private val routeState = MutableStateFlow(RoutePlaybackStatus())
    val playback = routeState.asStateFlow()
    private var routeJob: Job? = null
    private var routeClock: PlaybackTime? = null
    private var foreground = CompletableDeferred<Unit>()
    private val recovery = app.getSharedPreferences("mock_recovery", Context.MODE_PRIVATE)
    private var cleanupFailed = false
    private val warning = MutableStateFlow<String?>(null)
    val interruption = warning.asStateFlow()
    val blocksRecording: Boolean
        get() = state.value.active || state.value.busy || routeState.value.inProgress

    init {
        if (recovery.getBoolean("cleanup_needed", false)) {
            warning.value = "A mock run was interrupted. Cleaning up before another run can start."
            state.value = state.value.copy(active = true, busy = true)
            scope.launch {
                operation.withLock {
                    disable()
                    warning.value = if (state.value.active) "A mock run was interrupted. Retry Stop before continuing."
                        else "A mock run was interrupted. Mock mode was cleared."
                }
            }
        }
    }

    private suspend fun markCleanup(needed: Boolean): Boolean = withContext(Dispatchers.IO) {
        recovery.edit().putBoolean("cleanup_needed", needed).commit()
    }

    fun dismissInterruption() { warning.value = null }

    fun stopManualOnBackground() {
        if (!routeState.value.inProgress && blocksRecording) stop()
    }

    fun foregroundReady(error: RuntimeException? = null): Boolean {
        if (routeState.value.phase != PlaybackPhase.STARTING) return false
        return if (error == null) foreground.complete(Unit) else foreground.completeExceptionally(error)
    }

    fun checkReadiness() {
        val readiness = when {
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(app) != ConnectionResult.SUCCESS ->
                MockReadiness.PLAY_SERVICES_UNAVAILABLE
            !hasFineLocation(app) -> MockReadiness.PRECISE_LOCATION_REQUIRED
            !isMockAppSelected() -> MockReadiness.MOCK_APP_NOT_SELECTED
            else -> MockReadiness.READY
        }
        state.value = state.value.copy(readiness = readiness)
    }

    fun refreshReadinessIfChecked() {
        if (state.value.readiness != null) checkReadiness()
    }

    @Suppress("DEPRECATION")
    private fun isMockAppSelected(): Boolean =
        app.getSystemService(AppOpsManager::class.java).checkOpNoThrow(
            AppOpsManager.OPSTR_MOCK_LOCATION, app.applicationInfo.uid, app.packageName,
        ) == AppOpsManager.MODE_ALLOWED

    fun inject(latitude: String, longitude: String) {
        val coordinates = MockCoordinates.parse(latitude, longitude)
        if (coordinates == null) {
            state.value = state.value.copy(message = "Enter a valid latitude and longitude.")
            return
        }
        inject(coordinates)
    }

    fun inject(coordinates: MockCoordinates) {
        update { coordinates }
    }

    fun move(eastMeters: Double, northMeters: Double) {
        update { it?.offset(eastMeters, northMeters) }
    }

    private fun update(destination: (MockCoordinates?) -> MockCoordinates?) {
        if (routeState.value.inProgress || state.value.busy || cleanupFailed) return
        if (LocationRecorderService.running.value) {
            state.value = state.value.copy(message = "Stop real location recording before injecting mock fixes.")
            return
        }
        val token = revision
        scope.launch {
            operation.withLock {
                if (token != revision || LocationRecorderService.running.value) return@withLock
                val point = destination(state.value.point) ?: return@withLock
                val wasActive = state.value.active
                state.value = state.value.copy(busy = true)
                if (!wasActive) {
                    try {
                        check(markCleanup(true)) { "Could not save mock recovery state." }
                        state.value = state.value.copy(active = true, acceptedFixes = 0)
                        withTimeout(8_000) { client.setMockMode(true).await() }
                    } catch (error: Exception) {
                        if (state.value.active) disable("Could not enable mock mode (${describe(error)}).")
                        else state.value = state.value.copy(busy = false, message = "Could not save mock recovery state.")
                        return@withLock
                    }
                }
                if (token != revision) return@withLock
                try {
                    withTimeout(8_000) { sendPoint(point) }
                    state.value = state.value.copy(
                        busy = false, point = point, fix = null, message = "Mock location accepted.",
                        acceptedFixes = state.value.acceptedFixes + 1,
                    )
                    if (!wasActive) {
                        expiry = scope.launch {
                            delay(MOCK_WINDOW_MILLIS)
                            stop()
                        }
                    }
                } catch (error: Exception) {
                    disable("Injection failed (${describe(error)}).")
                }
            }
        }
    }

    fun toggleHold() {
        if (cleanupFailed || !state.value.active || state.value.busy || state.value.point == null) return
        if (hold != null) {
            hold?.cancel()
            hold = null
            state.value = state.value.copy(holding = false, message = "Hold ended.")
            return
        }
        val token = revision
        state.value = state.value.copy(holding = true, message = "Holding position · one fix per second.")
        hold = scope.launch {
            while (token == revision) {
                delay(1_000)
                operation.withLock {
                    val point = state.value.point
                    if (token != revision || !state.value.active || point == null) return@withLock
                    try {
                        withTimeout(8_000) { sendPoint(point) }
                        state.value = state.value.copy(acceptedFixes = state.value.acceptedFixes + 1)
                    } catch (error: Exception) {
                        if (error is CancellationException && error !is kotlinx.coroutines.TimeoutCancellationException) throw error
                        scope.launch {
                            operation.withLock { if (token == revision) disable("Hold failed (${describe(error)}).") }
                        }
                    }
                }
            }
        }
    }

    private suspend fun sendPoint(coordinates: MockCoordinates, accuracyMeters: Float = 5f): Location {
        val location = Location("fused").apply {
            latitude = coordinates.latitude
            longitude = coordinates.longitude
            accuracy = accuracyMeters
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        }
        client.setMockLocation(location).await()
        return location
    }

    fun playRoute(
        points: List<RouteWaypoint>,
        options: PlaybackOptions,
        referenceTrialId: String? = null,
        trialHooks: RouteTrialHooks? = null,
    ) {
        if (routeState.value.inProgress || state.value.active || state.value.busy) return
        if (points.size < 2) return
        if (LocationRecorderService.running.value) {
            routeState.value = RoutePlaybackStatus(PlaybackPhase.FAILED, message = "Stop real location recording before playback.")
            return
        }
        val timeline = RouteTimeline(if (options.reverse) reverseRoute(points) else points)
        if (options.repeat && timeline.durationMillis == 0L) {
            routeState.value = RoutePlaybackStatus(PlaybackPhase.FAILED, message = "A repeat route needs travel time or a wait.")
            return
        }
        checkReadiness()
        if (state.value.readiness != MockReadiness.READY) {
            routeState.value = RoutePlaybackStatus(PlaybackPhase.FAILED, message = state.value.readiness?.message)
            return
        }
        val token = ++revision
        routeState.value = RoutePlaybackStatus(
            PlaybackPhase.STARTING, durationMillis = timeline.durationMillis,
            startedElapsedMillis = SystemClock.elapsedRealtime(), referenceTrialId = referenceTrialId,
        )
        foreground = CompletableDeferred()
        routeJob = scope.launch {
            var outcome = PlaybackPhase.COMPLETE
            var reason: String? = null
            try {
                ContextCompat.startForegroundService(app, Intent(app, RoutePlaybackService::class.java))
                withTimeout(8_000) { foreground.await() }
                operation.withLock {
                    if (token != revision) return@withLock
                    // Complete or time out the mode request before allowing Stop to acquire the lock.
                    withContext(NonCancellable) {
                        check(markCleanup(true)) { "Could not save mock recovery state." }
                        state.value = state.value.copy(active = true, busy = true, acceptedFixes = 0, fix = null)
                        withTimeout(8_000) { client.setMockMode(true).await() }
                        state.value = state.value.copy(busy = false, message = "Route mock mode active.")
                    }
                }
                if (token == revision && trialHooks != null) {
                    // Prime the provider at the validated outside waypoint before registering fences.
                    val outside = timeline.pointAt(0)
                    withTimeout(8_000) { sendPoint(outside, options.accuracyMeters) }
                    delay(1_000)
                    withTimeout(8_000) { sendPoint(outside, options.accuracyMeters) }
                    trialHooks.begin()
                }
                if (token == revision) runRoute(timeline, options, token, referenceTrialId)
            } catch (cancelled: CancellationException) {
                if (cancelled !is kotlinx.coroutines.TimeoutCancellationException) {
                    outcome = PlaybackPhase.STOPPED
                    throw cancelled
                }
                outcome = PlaybackPhase.FAILED
                reason = "Play services timed out."
            } catch (error: Exception) {
                outcome = PlaybackPhase.FAILED
                reason = if (trialHooks != null && error is IllegalStateException) error.message
                    else "Route stopped: ${describe(error)}."
            } finally {
                withContext(NonCancellable) {
                    if (trialHooks != null) {
                        try {
                            trialHooks.finish(outcome, reason)
                        } catch (_: Exception) {
                            outcome = PlaybackPhase.FAILED
                            reason = "Could not close the sweep trial. Check fence cleanup before retrying."
                        }
                    }
                    operation.withLock {
                        routeClock = null
                        if (token == revision) {
                            if (state.value.active) disable()
                            val failedCleanup = state.value.active
                            routeState.value = routeState.value.copy(
                                phase = if (failedCleanup) PlaybackPhase.FAILED else outcome,
                                message = if (failedCleanup) state.value.message else reason,
                            )
                        }
                    }
                }
            }
        }
    }

    fun toggleRoutePause() {
        val current = routeState.value
        if (current.phase != PlaybackPhase.PLAYING && current.phase != PlaybackPhase.PAUSED) return
        val clock = routeClock ?: return
        clock.togglePause()
        routeState.value = current.copy(phase = if (clock.paused) PlaybackPhase.PAUSED else PlaybackPhase.PLAYING)
    }

    private suspend fun runRoute(timeline: RouteTimeline, options: PlaybackOptions, token: Int, referenceTrialId: String?) {
        val clock = PlaybackTime(SystemClock::elapsedRealtime)
        val wallStart = SystemClock.elapsedRealtime()
        routeClock = clock
        routeState.value = routeState.value.copy(phase = PlaybackPhase.PLAYING)
        var next = 0L
        val schedule = PlaybackSchedule(timeline.durationMillis, options.repeat)
        while (token == revision) {
            if (clock.paused) {
                delay(100)
                continue
            }
            val elapsed = clock.elapsed()
            val due = schedule.at(next).plannedMillis
            if (elapsed < due) {
                delay(minOf(100L, due - elapsed))
                continue
            }
            val sample = schedule.latest(elapsed)
            val tick = sample.index
            val planned = sample.plannedMillis
            val current = routeState.value
            routeState.value = current.copy(
                elapsedMillis = sample.routeMillis, cycle = sample.cycle,
                missed = current.missed + (tick - next).coerceAtLeast(0),
            )
            if (options.skip(tick)) {
                recordInjection(InjectionEvent(tick, planned, null, null, "Planned gap"))
            } else {
                val point = options.drift(timeline.pointAt(sample.routeMillis), tick)
                operation.withLock {
                    if (token != revision) return@withLock
                    val submitted = SystemClock.elapsedRealtime() - wallStart
                    val fix = try {
                        val location = withTimeout(8_000) { sendPoint(point, options.accuracyMeters) }
                        val accepted = SystemClock.elapsedRealtime() - wallStart
                        recordInjection(InjectionEvent(tick, planned, submitted, accepted, "Accepted"))
                        routeState.value = routeState.value.copy(point = point)
                        state.value = state.value.copy(point = point, acceptedFixes = state.value.acceptedFixes + 1)
                        location
                    } catch (error: Exception) {
                        val message = if (error is kotlinx.coroutines.TimeoutCancellationException) "Timed out"
                            else if (error is CancellationException) "Stopped before acceptance confirmed"
                            else "Rejected"
                        recordInjection(InjectionEvent(tick, planned, submitted, null, message))
                        throw error
                    }
                    if (referenceTrialId != null) {
                        saveAcceptedRouteFix(referenceTrialId, fix)
                    }
                }
            }
            if (schedule.isTerminal(tick)) return
            next = tick + 1
        }
    }

    private suspend fun saveAcceptedRouteFix(trialId: String, fix: Location) {
        val sample = RecordedFix(
            trialId = trialId, fixElapsedNanos = fix.elapsedRealtimeNanos, fixAtMillis = fix.time,
            receivedElapsedMillis = SystemClock.elapsedRealtime(), receivedAtMillis = System.currentTimeMillis(),
            latitude = fix.latitude, longitude = fix.longitude, accuracyMeters = fix.accuracy, mock = true,
        )
        withContext(Dispatchers.IO) {
            ExperimentStore.open(app).experiment().appendSimulationFix(sample)
        }
    }

    private fun recordInjection(event: InjectionEvent) {
        val current = routeState.value
        routeState.value = current.copy(
            accepted = current.accepted + if (event.acceptedMillis != null) 1 else 0,
            events = (current.events + event).takeLast(120),
        )
    }

    fun stop() {
        if (routeState.value.phase == PlaybackPhase.STOPPING) return
        revision++
        val stoppingRoute = routeState.value.inProgress
        if (stoppingRoute) routeState.value = routeState.value.copy(phase = PlaybackPhase.STOPPING)
        val finishing = routeJob
        finishing?.cancel()
        routeJob = null
        hold?.cancel()
        hold = null
        scope.launch {
            finishing?.join()
            operation.withLock {
                if (state.value.active) disable()
                if (stoppingRoute) {
                    routeState.value = routeState.value.copy(
                        phase = if (state.value.active) PlaybackPhase.FAILED else PlaybackPhase.STOPPED,
                        message = state.value.message,
                    )
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun checkFix() {
        scope.launch {
            // A fix request can take seconds. Do not hold the lock needed to turn mock mode off.
            if (!hasFineLocation(app)) {
                state.value = state.value.copy(fix = "Grant precise location to check what the fused provider reports.")
                return@launch
            }
            val wasActive = state.value.active
            val request = CurrentLocationRequest.Builder()
                .setPriority(Priority.PRIORITY_HIGH_ACCURACY)
                .setMaxUpdateAgeMillis(if (wasActive) MOCK_WINDOW_MILLIS else 0)
                .setDurationMillis(5_000)
                .build()
            val cancellation = CancellationTokenSource()
            val result = try {
                val fix = client.getCurrentLocation(request, cancellation.token).await()
                when {
                    fix == null -> "No fused fix available."
                    LocationCompat.isMock(fix) -> "Fused provider returned a mock fix."
                    else -> "Fused provider returned a non-mock fix."
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                "Could not read a fused fix (${describe(error)})."
            } finally {
                cancellation.cancel()
            }
            if (wasActive == state.value.active && !state.value.busy) {
                state.value = state.value.copy(fix = result)
            }
        }
    }

    private suspend fun disable(prefix: String? = null) {
        revision++
        hold?.cancel()
        hold = null
        expiry?.cancel()
        expiry = null
        state.value = state.value.copy(busy = true, holding = false)
        val result = try {
            retryMockCleanup {
                withTimeout(3_000) { client.setMockMode(false).await() }
            }
            cleanupFailed = false
            val cleared = markCleanup(false)
            if (cleared && warning.value != null) warning.value = "A mock run was interrupted. Mock mode was cleared."
            state.value.copy(active = false, busy = false, fix = null, message =
                if (cleared) "Mock mode stopped." else "Mock mode stopped. Could not clear the recovery marker.")
        } catch (error: Exception) {
            cleanupFailed = true
            state.value.copy(busy = false, message = "Could not stop mock mode (${describe(error)}). Retry Stop.")
        }
        state.value = result.copy(message = listOfNotNull(prefix, result.message).joinToString(" "))
    }

    private fun describe(error: Exception): String = when (error) {
        is SecurityException -> "select GeoFenceLab as the mock location app in Developer options"
        is ApiException -> "Play services status ${error.statusCode}"
        else -> error.javaClass.simpleName
    }
}
