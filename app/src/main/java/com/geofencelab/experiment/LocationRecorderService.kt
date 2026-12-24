package com.geofencelab.experiment

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.location.LocationCompat
import com.geofencelab.MainActivity
import com.geofencelab.R
import com.geofencelab.probe.MockPointProbe
import com.google.android.gms.location.LocationAvailability
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout

class LocationRecorderService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val commands = Mutex()
    private val dao by lazy { ExperimentStore.open(this).experiment() }
    private val client by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private val queue = Channel<List<RecordedFix>>(32)
    private var callback: LocationCallback? = null
    private var trialId: String? = null
    private var stopping = false
    private val writer by lazy {
        scope.launch {
            for (batch in queue) {
                try {
                    dao.appendFixes(batch.first().trialId, batch)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    setIssue("Could not save location fixes.")
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            scope.launch { commands.withLock { stopRecording(startId) } }
            return START_NOT_STICKY
        }
        val id = intent?.getStringExtra(TRIAL)
        val profile = RecordingProfile.entries.find { it.name == intent?.getStringExtra(PROFILE) }
        if (id == null || profile == null || stopping) {
            if (trialId == null || stopping) scope.launch { commands.withLock { stopSelf(startId) } }
            return START_NOT_STICKY
        }
        if (MockPointProbe.get(this).blocksRecording) {
            setIssue("Stop mock location before starting real recording.", id)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(profile),
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
            )
        } catch (_: RuntimeException) {
            setIssue("Android could not start location recording. Check location access.", id)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        runningState.value = true
        scope.launch {
            commands.withLock {
                if (trialId == null && !stopping) {
                    try {
                        startRecording(id, profile, startId)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        stopSelf(startId)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission")
    private suspend fun startRecording(id: String, profile: RecordingProfile, startId: Int) {
        if (dao.beginRecording(id, profile.name) == 0) {
            stopSelf(startId)
            return
        }
        trialId = id
        val passive = profile == RecordingProfile.PASSIVE
        val request = LocationRequest.Builder(
            if (passive) Priority.PRIORITY_PASSIVE else Priority.PRIORITY_HIGH_ACCURACY,
            2_000L,
        ).setMinUpdateIntervalMillis(if (passive) 1_000L else 2_000L)
            .setMaxUpdateAgeMillis(0)
            .build()
        val receiver = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                if (stopping) return
                val now = AndroidRecorderClock.now()
                val fixes = result.locations.mapNotNull { location ->
                    if (location.elapsedRealtimeNanos <= 0 ||
                        location.latitude !in -90.0..90.0 || location.longitude !in -180.0..180.0
                    ) return@mapNotNull null
                    RecordedFix(
                        trialId = id, fixElapsedNanos = location.elapsedRealtimeNanos,
                        fixAtMillis = location.time, receivedElapsedMillis = now.elapsedMillis,
                        receivedAtMillis = now.wallMillis, latitude = location.latitude,
                        longitude = location.longitude, accuracyMeters = location.accuracy.takeIf { location.hasAccuracy() },
                        mock = LocationCompat.isMock(location),
                    )
                }
                if (fixes.isNotEmpty() && queue.trySend(fixes).isFailure) {
                    setIssue("Location buffer filled; some fixes were missed.")
                }
            }

            override fun onLocationAvailability(availability: LocationAvailability) {
                if (!stopping && !availability.isLocationAvailable) setIssue("Fused location became unavailable.")
            }
        }
        callback = receiver
        writer
        try {
            withTimeout(10_000) { client.requestLocationUpdates(request, receiver, Looper.getMainLooper()).await() }
        } catch (cancelled: CancellationException) {
            if (cancelled !is kotlinx.coroutines.TimeoutCancellationException) throw cancelled
            recordingFailed(id, startId)
        } catch (_: Exception) {
            recordingFailed(id, startId)
        }
    }

    private suspend fun recordingFailed(id: String, startId: Int) {
        stopping = true
        callback?.let { client.removeLocationUpdates(it) }
        queue.close()
        writer.join()
        dao.endRecording(id, "Could not subscribe to fused location. Check permissions and Play services.")
        stopSelf(startId)
    }

    private fun setIssue(message: String, id: String? = trialId) {
        if (id != null) scope.launch { runCatching { dao.recordingIssue(id, message) } }
    }

    private suspend fun stopRecording(startId: Int) {
        if (stopping) {
            stopSelf(startId)
            return
        }
        stopping = true
        try {
            val receiver = callback
            val removalFailed = receiver != null && runCatching {
                withTimeout(10_000) { client.removeLocationUpdates(receiver).await() }
            }.isFailure
            callback = null
            queue.close()
            writer.join()
            trialId?.let { dao.endRecording(it, if (removalFailed) "Could not confirm location subscription removal." else null) }
            ThreeFenceExperiment(applicationContext, dao).stop()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            trialId?.let { id -> runCatching { dao.endRecording(id, "Stop did not finish. Retry from the trial screen.") } }
        } finally {
            stopSelf(startId)
        }
    }

    override fun onDestroy() {
        callback?.let { client.removeLocationUpdates(it) }
        scope.cancel()
        val id = trialId
        if (!stopping && id != null) {
            CoroutineScope(Dispatchers.IO).launch {
                runCatching { dao.endRecording(id, "Location recording was interrupted.") }
            }
        }
        runningState.value = false
        super.onDestroy()
    }

    private fun notification(profile: RecordingProfile): android.app.Notification {
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL, "Location recording", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val stop = PendingIntent.getService(this, 1, Intent(this, javaClass).setAction(STOP), flags)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("GeoFenceLab is recording")
            .setContentText(profile.label)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(R.drawable.ic_stop, "Stop trial", stop)
            .build()
    }

    internal companion object {
        private const val CHANNEL = "location_recording"
        private const val NOTIFICATION_ID = 203
        private const val STOP = "com.geofencelab.STOP_RECORDER"
        private const val TRIAL = "trial"
        private const val PROFILE = "profile"
        private val runningState = MutableStateFlow(false)
        val running = runningState.asStateFlow()

        fun start(context: Context, id: String, profile: RecordingProfile) {
            ContextCompat.startForegroundService(context, Intent(context, LocationRecorderService::class.java)
                .putExtra(TRIAL, id).putExtra(PROFILE, profile.name))
        }

        fun stop(context: Context) {
            context.startService(Intent(context, LocationRecorderService::class.java).setAction(STOP))
        }
    }
}
