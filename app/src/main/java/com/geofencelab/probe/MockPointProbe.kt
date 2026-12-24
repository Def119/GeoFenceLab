package com.geofencelab.probe

import android.annotation.SuppressLint
import android.app.AppOpsManager
import android.content.Context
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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await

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

internal class MockPointProbe(context: Context) {
    private val app = context.applicationContext
    private val client = LocationServices.getFusedLocationProviderClient(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val operation = Mutex()
    private val state = MutableStateFlow(MockPointStatus())
    private var expiry: Job? = null
    private var hold: Job? = null
    private var revision = 0

    val status = state.asStateFlow()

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
        val token = revision
        scope.launch {
            operation.withLock {
                if (token != revision) return@withLock
                val point = destination(state.value.point) ?: return@withLock
                val wasActive = state.value.active
                state.value = state.value.copy(busy = true)
                if (!wasActive) {
                    try {
                        client.setMockMode(true).await()
                        state.value = state.value.copy(active = true, acceptedFixes = 0)
                    } catch (error: Exception) {
                        state.value = state.value.copy(busy = false, message = "Could not enable mock mode (${describe(error)}).")
                        return@withLock
                    }
                }
                if (token != revision) return@withLock
                try {
                    sendPoint(point)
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
        if (!state.value.active || state.value.busy || state.value.point == null) return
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
                        sendPoint(point)
                        state.value = state.value.copy(acceptedFixes = state.value.acceptedFixes + 1)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        scope.launch {
                            operation.withLock { if (token == revision) disable("Hold failed (${describe(error)}).") }
                        }
                    }
                }
            }
        }
    }

    private suspend fun sendPoint(coordinates: MockCoordinates) {
        val location = Location("fused").apply {
            latitude = coordinates.latitude
            longitude = coordinates.longitude
            accuracy = 5f
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        }
        client.setMockLocation(location).await()
    }

    fun stop() {
        revision++
        hold?.cancel()
        hold = null
        scope.launch {
            operation.withLock {
                if (state.value.active) disable()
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
            client.setMockMode(false).await()
            state.value.copy(active = false, busy = false, fix = null, message = "Mock mode stopped.")
        } catch (error: Exception) {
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
