package com.geofencelab.experiment

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import com.geofencelab.probe.NotificationProbe
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import java.util.UUID
import kotlin.math.cos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

private const val EARTH_RADIUS_METERS = 6_371_000.0
private const val SPACING_METERS = 600.0

internal fun fenceAttempts(trialId: String, latitude: Double, longitude: Double): List<FenceAttempt> {
    require(latitude in -80.0..80.0 && longitude in -180.0..180.0) {
        "Enter a latitude from −80 to 80 and a longitude from −180 to 180."
    }
    val longitudeStep = Math.toDegrees(
        SPACING_METERS / (EARTH_RADIUS_METERS * cos(Math.toRadians(latitude))),
    )
    return listOf("A", "B", "C").mapIndexed { index, label ->
        val center = (longitude + index * longitudeStep + 540.0) % 360.0 - 180.0
        FenceAttempt("$trialId-$label", trialId, label, latitude, center)
    }
}

internal fun hasFineLocation(context: Context): Boolean =
    context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

internal fun hasBackgroundLocation(context: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
        context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

internal class ThreeFenceExperiment(
    private val context: Context,
    private val dao: ExperimentDao,
    private val clock: RecorderClock = AndroidRecorderClock,
) {
    suspend fun maintain() = operation.withLock {
        dao.maintain(processId, clock.now().wallMillis - RETENTION_MILLIS)
    }

    private val client = LocationServices.getGeofencingClient(context)

    @SuppressLint("MissingPermission")
    suspend fun start(latitude: Double, longitude: Double) = start(
        fenceAttempts("fixture", latitude, longitude).map {
            FenceDefinition(it.label, it.latitude, it.longitude, responsivenessSeconds = 0)
        },
    )

    @SuppressLint("MissingPermission")
    suspend fun start(
        fences: List<FenceDefinition>,
        trialId: String = UUID.randomUUID().toString(),
        sweepId: String? = null,
        sweepLabel: String? = null,
    ) = withContext(NonCancellable + Dispatchers.IO) {
        operation.withLock {
            check(RecorderCapabilities.read(context).ready) {
                "Resolve the location and Play services requirements before registering fences."
            }
            val now = clock.now()
            dao.maintain(processId, now.wallMillis - RETENTION_MILLIS)
            val trial = Trial(trialId, now.wallMillis, now.elapsedMillis, processId = processId,
                sweepId = sweepId, sweepLabel = sweepLabel)
            validateFences(fences)
            val attempts = fences.mapIndexed { index, fence ->
                FenceAttempt(
                    requestId = "${trial.id}-$index", trialId = trial.id, label = fence.label,
                    latitude = fence.latitude, longitude = fence.longitude, radiusMeters = fence.radiusMeters,
                    transitions = fence.transitions, initialTriggers = fence.initialTriggers,
                    dwellSeconds = fence.dwellSeconds, expiryMinutes = fence.expiryMinutes,
                    responsivenessSeconds = fence.responsivenessSeconds,
                )
            }
            dao.begin(trial, attempts)
            val callback = callbackIntent(trial.id)
            var registered = 0
            for (attempt in attempts) {
                val fence = Geofence.Builder()
                    .setRequestId(attempt.requestId)
                    .setCircularRegion(attempt.latitude, attempt.longitude, attempt.radiusMeters.toFloat())
                    .setTransitionTypes(attempt.transitions)
                    .setLoiteringDelay(attempt.dwellSeconds * 1_000)
                    .setExpirationDuration(attempt.expiryMinutes * 60_000L)
                    .setNotificationResponsiveness(attempt.responsivenessSeconds * 1_000)
                    .build()
                val request = GeofencingRequest.Builder()
                    .setInitialTrigger(attempt.initialTriggers)
                    .addGeofence(fence)
                    .build()
                val result = try {
                    client.addGeofences(request, callback).await()
                    registered++
                    "Registered"
                } catch (error: Exception) {
                    describe(error)
                }
                val completed = clock.now()
                dao.updateAttempt(attempt.copy(
                    result = result,
                    completedAtMillis = completed.wallMillis,
                    completedElapsedMillis = completed.elapsedMillis,
                ))
            }
            val next = if (registered > 0) SessionState.ACTIVE else SessionState.INTERRUPTED
            dao.updateTrial(trial.copy(state = trial.state.moveTo(next)))
        }
    }

    suspend fun stop() = withContext(NonCancellable + Dispatchers.IO) {
        operation.withLock {
            val trial = dao.activeTrial() ?: return@withLock
            withContext(Dispatchers.Main.immediate) { NotificationProbe.stopTrial(trial.id) }
            val stopping = if (trial.state == SessionState.STOPPING) trial else trial.copy(
                state = trial.state.moveTo(SessionState.STOPPING), cleanupError = null,
            )
            dao.updateTrial(stopping)
            val callback = callbackIntent(trial.id)
            try {
                client.removeGeofences(callback).await()
            } catch (error: Exception) {
                dao.updateTrial(stopping.copy(state = stopping.state.moveTo(SessionState.INTERRUPTED), cleanupError = describe(error)))
                return@withLock
            }
            val now = clock.now()
            dao.updateTrial(stopping.copy(
                state = stopping.state.moveTo(SessionState.STOPPED),
                stoppedAtMillis = now.wallMillis,
                stoppedElapsedMillis = now.elapsedMillis.takeIf { trial.processId == processId },
            ))
            callback.cancel()
        }
    }

    private fun callbackIntent(trialId: String): PendingIntent {
        val intent = Intent(context, FenceReceiver::class.java)
            .setAction(FenceReceiver.ACTION)
            .setData(Uri.fromParts("geofencelab", trialId, null))
        val mutability = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, 0, intent, mutability or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun describe(error: Exception): String = when (error) {
        is ApiException -> "${GeofenceStatusCodes.getStatusCodeString(error.statusCode)} (${error.statusCode})"
        is SecurityException -> "Location permission denied"
        else -> error.javaClass.simpleName
    }

    internal companion object {
        private val operation = Mutex()
        val processId: String = UUID.randomUUID().toString()
    }
}
