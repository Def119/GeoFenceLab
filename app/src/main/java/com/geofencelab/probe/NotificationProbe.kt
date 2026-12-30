package com.geofencelab.probe

import android.content.Context

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.geofencelab.experiment.AndroidRecorderClock
import com.geofencelab.experiment.ExperimentDao
import com.geofencelab.experiment.ExperimentStore
import com.geofencelab.experiment.ThreeFenceExperiment
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val WINDOW_MILLIS = 10 * 60_000L
private val packagePattern = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")

internal data class NotificationProbeStatus(
    val connected: Boolean = false,
    val target: String? = null,
    val sessionId: String? = null,
    val trialId: String? = null,
    val starting: Boolean = false,
    val message: String? = null,
)

// Callbacks and UI controls enter on the main thread. Only filtered metadata crosses to the writer.
internal object NotificationProbe {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val state = MutableStateFlow(NotificationProbeStatus())
    private val pending = Channel<Pair<NotificationObservation, Boolean>>(MAX_NOTIFICATION_EVENTS)
    private var session: NotificationSession? = null
    private var timer: Job? = null
    private var writer: Job? = null
    private var dao: ExperimentDao? = null
    private var opening: NotificationCoverage? = null

    val status = state.asStateFlow()

    fun connect(context: Context) {
        val store = ExperimentStore.open(context).experiment()
        dao = store
        if (writer == null) {
            writer = scope.launch {
                for ((observation, trialScoped) in pending) {
                    try {
                        store.appendObservation(observation, trialScoped)
                    } catch (error: Exception) {
                        Log.e("NotificationProbe", "Could not save metadata: ${error.javaClass.simpleName}")
                        if (state.value.sessionId == observation.sessionId) {
                            stop("Notification observation stopped because metadata could not be saved.")
                        }
                    }
                }
            }
        }
        state.value = state.value.copy(connected = true)
    }

    fun disconnect() {
        if (state.value.target != null || state.value.starting) {
            stop("Notification access disconnected. Observation stopped.")
        }
        state.value = state.value.copy(connected = false)
    }

    fun start(rawPackage: String, trialId: String? = null) {
        val target = rawPackage.trim()
        val previous = state.value
        if (previous.target != null || previous.starting) return
        if (!previous.connected || !packagePattern.matches(target)) {
            state.value = previous.copy(message = if (!previous.connected) {
                "Grant notification access and wait for the listener to connect."
            } else {
                "Enter the exact Android package name, such as com.example.app."
            })
            return
        }
        val sessionId = UUID.randomUUID().toString()
        if (trialId == null) {
            activate(sessionId, target, null)
            timer = scope.launch {
                delay(WINDOW_MILLIS)
                stop("Notification observation ended after 10 minutes.")
            }
            return
        }

        val store = dao ?: return
        val now = AndroidRecorderClock.now()
        val coverage = NotificationCoverage(
            sessionId, trialId, target, ThreeFenceExperiment.processId, now.wallMillis, now.elapsedMillis,
        )
        opening = coverage
        state.value = state.value.copy(starting = true, message = null)
        scope.launch {
            try {
                store.beginCoverage(coverage)
                if (opening == coverage && state.value.connected) {
                    opening = null
                    activate(sessionId, target, trialId)
                } else {
                    closeCoverage(coverage.id, "Observation cancelled before capture")
                }
            } catch (_: Exception) {
                if (opening == coverage) {
                    opening = null
                    state.value = state.value.copy(starting = false, message = "Could not start trial notification coverage.")
                }
            }
        }
    }

    private fun activate(id: String, target: String, trialId: String?) {
        session = NotificationSession(id, target, if (trialId == null) MAX_NOTIFICATION_EVENTS else 10_000)
        state.value = state.value.copy(target = target, sessionId = id, trialId = trialId, starting = false, message = null)
    }

    fun stopTrial(trialId: String) {
        if (state.value.trialId == trialId || opening?.trialId == trialId) stop("Trial stopped.")
    }

    fun stop(message: String = "Notification observation stopped.") {
        timer?.cancel()
        timer = null
        opening = null
        session = null
        val active = state.value
        state.value = active.copy(target = null, starting = false, message = message)
        if (active.trialId != null && active.target != null && active.sessionId != null) {
            scope.launch { closeCoverage(active.sessionId, message) }
        }
    }

    private suspend fun closeCoverage(id: String, reason: String) {
        val now = AndroidRecorderClock.now()
        try {
            dao?.endCoverage(id, now.wallMillis, now.elapsedMillis, reason)
        } catch (_: Exception) {
            state.value = state.value.copy(message = "Notification capture ended. Its coverage end could not be saved.")
        }
    }

    fun record(notification: StatusBarNotification, removed: Boolean) {
        val active = session ?: return
        val now = AndroidRecorderClock.now()
        val observation = active.observe(
            source = notification.packageName,
            key = { notification.key },
            removed = removed,
            postTimeMillis = notification.postTime,
            observedAtMillis = now.wallMillis,
            observedElapsedMillis = now.elapsedMillis,
        ) ?: return
        if (!pending.trySend(observation to (state.value.trialId != null)).isSuccess) {
            stop("Notification observation stopped because the save queue filled.")
        } else if (active.isFull) {
            stop("Notification observation reached its event limit.")
        }
    }
}

class NotificationMetadataListener : NotificationListenerService() {
    override fun onListenerConnected() = NotificationProbe.connect(applicationContext)
    override fun onListenerDisconnected() = NotificationProbe.disconnect()
    override fun onNotificationPosted(sbn: StatusBarNotification) = NotificationProbe.record(sbn, removed = false)
    override fun onNotificationRemoved(sbn: StatusBarNotification) = NotificationProbe.record(sbn, removed = true)
    override fun onDestroy() {
        NotificationProbe.disconnect()
        super.onDestroy()
    }
}
