package com.geofencelab

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.geofencelab.experiment.CallbackBatch
import com.geofencelab.experiment.ExperimentStore
import com.geofencelab.experiment.FenceAttempt
import com.geofencelab.experiment.ThreeFenceExperiment
import com.geofencelab.experiment.Trial
import com.geofencelab.probe.MockPointProbe
import com.geofencelab.probe.NotificationProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal data class TrialDisplay(
    val trial: Trial?,
    val attempts: List<FenceAttempt> = emptyList(),
    val callbacks: List<CallbackBatch> = emptyList(),
)

class ExperimentViewModel(application: Application) : AndroidViewModel(application) {
    private val dao = ExperimentStore.open(application).experiment()
    private val experiment = ThreeFenceExperiment(application, dao)
    internal val mockProbe = MockPointProbe(application)
    private val busyState = MutableStateFlow(false)
    private val errorState = MutableStateFlow<String?>(null)

    internal val busy = busyState.asStateFlow()
    internal val error = errorState.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    internal val trial = dao.latestTrial()
        .flatMapLatest { trial ->
            if (trial == null) {
                flowOf(TrialDisplay(null))
            } else {
                combine(dao.attempts(trial.id), dao.callbacks(trial.id)) { attempts, callbacks ->
                    TrialDisplay(trial, attempts, callbacks)
                }
            }
        }
        .catch { errorState.value = "Could not read the saved trial (${it.javaClass.simpleName})." }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    @OptIn(ExperimentalCoroutinesApi::class)
    internal val notificationObservations = NotificationProbe.status
        .map { it.sessionId }
        .distinctUntilChanged()
        .flatMapLatest(dao::notificationObservations)
        .catch { errorState.value = "Could not read saved notification metadata." }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    internal fun start(latitude: String, longitude: String) {
        val lat = latitude.trim().toDoubleOrNull()
        val lon = longitude.trim().toDoubleOrNull()
        if (lat == null || lon == null || lat !in -80.0..80.0 || lon !in -180.0..180.0) {
            errorState.value = "Enter a latitude from −80 to 80 and a longitude from −180 to 180."
            return
        }
        act("register fences") { experiment.start(lat, lon) }
    }

    internal fun stop() = act("remove fences") { experiment.stop() }

    private fun act(action: String, operation: suspend () -> Unit) {
        if (busyState.value) return
        busyState.value = true
        errorState.value = null
        viewModelScope.launch {
            try {
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                errorState.value = "Could not $action (${error.javaClass.simpleName})."
            } finally {
                busyState.value = false
            }
        }
    }
}
