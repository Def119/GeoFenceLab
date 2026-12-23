package com.geofencelab.probe

import android.content.Context
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.geofencelab.experiment.ExperimentStore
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
    val message: String? = null,
)

// Callbacks and UI controls enter on the main thread. Only filtered metadata crosses to the writer.
internal object NotificationProbe {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val state = MutableStateFlow(NotificationProbeStatus())
    private val pending = Channel<NotificationObservation>(MAX_NOTIFICATION_EVENTS)
    private var session: NotificationSession? = null
    private var timer: Job? = null
    private var writer: Job? = null

    val status = state.asStateFlow()

    fun connect(context: Context) {
        val dao = ExperimentStore.open(context).experiment()
        if (writer == null) {
            writer = scope.launch {
                for (observation in pending) {
                    try {
                        dao.insertObservation(observation)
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
        if (state.value.target != null) {
            stop("Notification access disconnected. Observation stopped.")
        }
        state.value = state.value.copy(connected = false)
    }

    fun start(rawPackage: String) {
        val target = rawPackage.trim()
        val previous = state.value
        if (previous.target != null) return
        if (!previous.connected || !packagePattern.matches(target)) {
            state.value = previous.copy(message = if (!previous.connected) {
                "Grant notification access and wait for the listener to connect."
            } else {
                "Enter the exact Android package name, such as com.example.app."
            })
            return
        }
        val sessionId = UUID.randomUUID().toString()
        session = NotificationSession(sessionId, target)
        state.value = previous.copy(target = target, sessionId = sessionId, message = null)
        timer = scope.launch {
            delay(WINDOW_MILLIS)
            stop("Notification observation ended after 10 minutes.")
        }
    }

    fun stop(message: String = "Notification observation stopped.") {
        timer?.cancel()
        timer = null
        session = null
        state.value = state.value.copy(target = null, message = message)
    }

    fun record(notification: StatusBarNotification, removed: Boolean) {
        val active = session ?: return
        val observation = active.observe(
            source = notification.packageName,
            key = { notification.key },
            removed = removed,
            postTimeMillis = notification.postTime,
            observedAtMillis = System.currentTimeMillis(),
            observedElapsedMillis = SystemClock.elapsedRealtime(),
        ) ?: return
        if (!pending.trySend(observation).isSuccess) {
            stop("Notification observation stopped because the save queue filled.")
        } else if (active.isFull) {
            stop("Notification observation reached 100 events.")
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
