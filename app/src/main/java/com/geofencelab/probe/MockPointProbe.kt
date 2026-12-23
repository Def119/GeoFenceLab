package com.geofencelab.probe

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.os.SystemClock
import androidx.core.location.LocationCompat
import com.geofencelab.experiment.hasFineLocation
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

internal data class MockPointStatus(
    val active: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
    val fix: String? = null,
)

internal class MockPointProbe(context: Context) {
    private val app = context.applicationContext
    private val client = LocationServices.getFusedLocationProviderClient(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val operation = Mutex()
    private val state = MutableStateFlow(MockPointStatus())
    private var expiry: Job? = null

    val status = state.asStateFlow()

    fun inject(latitude: String, longitude: String) {
        scope.launch {
            operation.withLock {
                if (state.value.active) return@withLock
                val lat = latitude.trim().toDoubleOrNull()
                val lon = longitude.trim().toDoubleOrNull()
                if (lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) {
                    state.value = MockPointStatus(message = "Enter a valid latitude and longitude.")
                    return@withLock
                }
                state.value = MockPointStatus(busy = true)
                try {
                    client.setMockMode(true).await()
                } catch (error: Exception) {
                    state.value = MockPointStatus(message = "Could not enable mock mode (${describe(error)}).")
                    return@withLock
                }
                state.value = MockPointStatus(active = true, busy = true)
                try {
                    val point = Location("fused").apply {
                        this.latitude = lat
                        this.longitude = lon
                        accuracy = 5f
                        time = System.currentTimeMillis()
                        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                    }
                    client.setMockLocation(point).await()
                    state.value = MockPointStatus(active = true, message = "Play services accepted the mock point.")
                    expiry = scope.launch {
                        delay(MOCK_WINDOW_MILLIS)
                        stop()
                    }
                } catch (error: Exception) {
                    disable("Injection failed (${describe(error)}).")
                }
            }
        }
    }

    fun stop() {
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
        expiry?.cancel()
        expiry = null
        state.value = MockPointStatus(active = true, busy = true)
        val result = try {
            client.setMockMode(false).await()
            MockPointStatus(message = "Mock mode stopped.")
        } catch (error: Exception) {
            MockPointStatus(active = true, message = "Could not stop mock mode (${describe(error)}). Retry Stop.")
        }
        state.value = result.copy(message = listOfNotNull(prefix, result.message).joinToString(" "))
    }

    private fun describe(error: Exception): String = when (error) {
        is SecurityException -> "select GeoFenceLab as the mock location app in Developer options"
        is ApiException -> "Play services status ${error.statusCode}"
        else -> error.javaClass.simpleName
    }
}
