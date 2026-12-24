package com.geofencelab

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.geofencelab.experiment.CallbackBatch
import com.geofencelab.experiment.ExperimentStore
import com.geofencelab.experiment.FenceAttempt
import com.geofencelab.experiment.FenceDefinition
import com.geofencelab.experiment.FencePresetJson
import com.geofencelab.experiment.SavedFencePreset
import com.geofencelab.experiment.validateFences
import com.geofencelab.experiment.ThreeFenceExperiment
import com.geofencelab.experiment.Trial
import com.geofencelab.experiment.LocationRecorderService
import com.geofencelab.experiment.RecordedFix
import com.geofencelab.experiment.RecordingProfile
import com.geofencelab.probe.MockPointProbe
import com.geofencelab.probe.NotificationProbe
import com.geofencelab.probe.NotificationObservation
import com.geofencelab.probe.NotificationCoverage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

internal data class TrialDisplay(
    val trial: Trial?,
    val attempts: List<FenceAttempt> = emptyList(),
    val callbacks: List<CallbackBatch> = emptyList(),
    val fixes: List<RecordedFix> = emptyList(),
    val fixCount: Int = 0,
    val notifications: List<NotificationObservation> = emptyList(),
    val coverage: List<NotificationCoverage> = emptyList(),
)

class ExperimentViewModel(application: Application) : AndroidViewModel(application) {
    private val dao = ExperimentStore.open(application).experiment()
    private val experiment = ThreeFenceExperiment(application, dao)
    internal val mockProbe = MockPointProbe(application)
    private val busyState = MutableStateFlow(false)
    private val errorState = MutableStateFlow<String?>(null)

    internal val busy = busyState.asStateFlow()
    internal val error = errorState.asStateFlow()
    private val draft = MutableStateFlow<List<FenceDefinition>>(emptyList())
    internal val fences = draft.asStateFlow()
    internal val presets = dao.fencePresets()
        .catch { errorState.value = "Could not read saved presets." }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    internal fun editFence(index: Int?, fence: FenceDefinition) {
        val updated = draft.value.toMutableList()
        if (index == null) updated.add(fence) else updated[index] = fence
        try {
            validateFences(updated)
            draft.value = updated
            errorState.value = null
        } catch (error: IllegalArgumentException) {
            errorState.value = error.message
        }
    }

    internal fun removeFence(index: Int) {
        draft.value = draft.value.filterIndexed { existing, _ -> existing != index }
    }

    internal fun savePreset(rawName: String) = act("save preset") {
        val name = rawName.trim()
        require(name.length in 1..60) { "Enter a preset name of 1–60 characters." }
        dao.saveFencePreset(SavedFencePreset(name, FencePresetJson.encode(draft.value)))
    }

    internal fun loadPreset(preset: SavedFencePreset) = act("load preset") {
        draft.value = FencePresetJson.decode(preset.json)
    }

    internal fun deletePreset(preset: SavedFencePreset) = act("delete preset") {
        dao.deleteFencePreset(preset.name)
    }

    internal fun importPreset(uri: Uri) = act("import preset") {
        draft.value = withContext(Dispatchers.IO) {
            val resolver = getApplication<Application>().contentResolver
            requireNotNull(resolver.openInputStream(uri)) { "Could not open the selected file." }
                .use(FencePresetJson::read)
        }
    }

    internal fun startEdited() = act("register fences") { experiment.start(draft.value) }

    @OptIn(ExperimentalCoroutinesApi::class)
    internal val trial = dao.latestTrial()
        .onStart { experiment.maintain() }
        .flatMapLatest { trial ->
            if (trial == null) {
                flowOf(TrialDisplay(null))
            } else {
                combine(
                    dao.attempts(trial.id), dao.callbacks(trial.id),
                    dao.latestFixes(trial.id), dao.fixCount(trial.id),
                    combine(dao.trialNotifications(trial.id), dao.notificationCoverage(trial.id), ::Pair),
                ) { attempts, callbacks, fixes, count, metadata ->
                    TrialDisplay(trial, attempts, callbacks, fixes, count, metadata.first, metadata.second)
                }
            }
        }
        .catch { errorState.value = "Could not read the saved trial (${it.javaClass.simpleName})." }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    @OptIn(ExperimentalCoroutinesApi::class)
    internal val notificationObservations = NotificationProbe.status
        .map { status -> status.sessionId.takeIf { status.trialId == null } }
        .distinctUntilChanged()
        .flatMapLatest(dao::notificationObservations)
        .catch { errorState.value = "Could not read saved notification metadata." }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    internal fun history(limit: Int) = dao.trialHistory(limit + 1)
    internal fun closedTrial(id: String) = dao.closedTrial(id)
    internal fun historyCounts(id: String) = dao.historyCounts(id)
    internal fun historyFences(id: String) = dao.attempts(id)
    internal fun historyTimeline(id: String, limit: Int, offset: Int, source: String?) = dao.historyTimeline(id, limit, offset, source)
    internal fun historyTrail(id: String, stride: Int) = dao.historyTrail(id, stride)

    internal fun deleteHistory(id: String, onDeleted: () -> Unit) = act("delete trial") {
        require(dao.deleteClosedTrial(id)) { "Only a stopped trial can be deleted." }
        onDeleted()
    }

    internal fun start(latitude: String, longitude: String) {
        val lat = latitude.trim().toDoubleOrNull()
        val lon = longitude.trim().toDoubleOrNull()
        if (lat == null || lon == null || lat !in -80.0..80.0 || lon !in -180.0..180.0) {
            errorState.value = "Enter a latitude from −80 to 80 and a longitude from −180 to 180."
            return
        }
        act("register fences") { experiment.start(lat, lon) }
    }

    internal fun startRecording(id: String, profile: RecordingProfile) = act("start location recording") {
        LocationRecorderService.start(getApplication<Application>(), id, profile)
    }

    internal fun stop() = act("stop trial") {
        if (LocationRecorderService.running.value) {
            LocationRecorderService.stop(getApplication<Application>())
        } else {
            experiment.stop()
        }
    }

    private fun act(action: String, operation: suspend () -> Unit) {
        if (busyState.value) return
        busyState.value = true
        errorState.value = null
        viewModelScope.launch {
            try {
                operation()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: IllegalArgumentException) {
                errorState.value = error.message ?: "Could not $action."
            } catch (error: Exception) {
                errorState.value = "Could not $action (${error.javaClass.simpleName})."
            } finally {
                busyState.value = false
            }
        }
    }
}
