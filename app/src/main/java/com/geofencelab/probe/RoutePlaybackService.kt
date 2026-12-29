package com.geofencelab.probe

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.geofencelab.MainActivity
import com.geofencelab.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

class RoutePlaybackService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val probe by lazy { MockPointProbe.get(this) }
    private var endingNormally = false
    private val manager by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            PAUSE -> probe.toggleRoutePause()
            STOP -> probe.stop()
            else -> {
                if (Build.VERSION.SDK_INT >= 26) {
                    manager.createNotificationChannel(NotificationChannel(CHANNEL, "Route playback", NotificationManager.IMPORTANCE_LOW))
                }
                try {
                    ServiceCompat.startForeground(this, ID, notification(PlaybackPhase.STARTING),
                        if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
                } catch (error: RuntimeException) {
                    probe.foregroundReady(error)
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                if (!probe.foregroundReady()) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                endingNormally = false
                val started = probe.playback.value.startedElapsedMillis
                scope.launch {
                    probe.playback.takeWhile { it.startedElapsedMillis == started && it.inProgress }
                        .map { it.phase }.distinctUntilChanged()
                        .collect { manager.notify(ID, notification(it)) }
                    endingNormally = true
                    stopSelf(startId)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun notification(phase: PlaybackPhase): android.app.Notification {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0,
            Intent(this, MainActivity::class.java).putExtra(OPEN_ROUTE, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), flags)
        val pause = PendingIntent.getService(this, 1, Intent(this, javaClass).setAction(PAUSE), flags)
        val stop = PendingIntent.getService(this, 2, Intent(this, javaClass).setAction(STOP), flags)
        val paused = phase == PlaybackPhase.PAUSED
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("GeoFenceLab route playback")
            .setContentText(if (paused) "Paused" else "Simulated location")
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(open)
        if (paused || phase == PlaybackPhase.PLAYING) {
            builder.addAction(if (paused) R.drawable.ic_play else R.drawable.ic_pause, if (paused) "Resume" else "Pause", pause)
        }
        return builder.addAction(R.drawable.ic_stop, "Stop", stop).build()
    }

    override fun onDestroy() {
        scope.cancel()
        if (!endingNormally && probe.playback.value.inProgress && probe.playback.value.phase != PlaybackPhase.STOPPING) probe.stop()
        super.onDestroy()
    }

    internal companion object {
        const val OPEN_ROUTE = "open_route"
        private const val CHANNEL = "route_playback"
        private const val ID = 204
        private const val PAUSE = "pause_route"
        private const val STOP = "stop_route"
    }
}
