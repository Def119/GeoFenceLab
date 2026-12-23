package com.geofencelab.experiment

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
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
private const val RADIUS_METERS = 150f
private const val DWELL_MILLIS = 60_000
private const val EXPIRATION_MILLIS = 30 * 60_000L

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

internal class ThreeFenceExperiment(private val context: Context, private val dao: ExperimentDao) {
    private val client = LocationServices.getGeofencingClient(context)

    @SuppressLint("MissingPermission")
    suspend fun start(latitude: Double, longitude: Double) = withContext(NonCancellable + Dispatchers.IO) {
        operation.withLock {
            check(hasFineLocation(context) && hasBackgroundLocation(context)) {
                "Grant precise and background location before registering fences."
            }
            val trial = Trial(UUID.randomUUID().toString(), System.currentTimeMillis(), SystemClock.elapsedRealtime())
            val attempts = fenceAttempts(trial.id, latitude, longitude)
            dao.begin(trial, attempts)
            val callback = callbackIntent(trial.id)
            for (attempt in attempts) {
                val fence = Geofence.Builder()
                    .setRequestId(attempt.requestId)
                    .setCircularRegion(attempt.latitude, attempt.longitude, RADIUS_METERS)
                    .setTransitionTypes(
                        Geofence.GEOFENCE_TRANSITION_ENTER or
                            Geofence.GEOFENCE_TRANSITION_DWELL or Geofence.GEOFENCE_TRANSITION_EXIT,
                    )
                    .setLoiteringDelay(DWELL_MILLIS)
                    .setExpirationDuration(EXPIRATION_MILLIS)
                    .build()
                val request = GeofencingRequest.Builder()
                    .setInitialTrigger(0)
                    .addGeofence(fence)
                    .build()
                val result = try {
                    client.addGeofences(request, callback).await()
                    "Registered"
                } catch (error: Exception) {
                    describe(error)
                }
                dao.updateAttempt(attempt.copy(
                    result = result,
                    completedAtMillis = System.currentTimeMillis(),
                    completedElapsedMillis = SystemClock.elapsedRealtime(),
                ))
            }
        }
    }

    suspend fun stop() = withContext(NonCancellable + Dispatchers.IO) {
        operation.withLock {
            val trial = dao.activeTrial() ?: return@withLock
            val callback = callbackIntent(trial.id)
            try {
                client.removeGeofences(callback).await()
            } catch (error: Exception) {
                dao.updateTrial(trial.copy(cleanupError = describe(error)))
                return@withLock
            }
            dao.updateTrial(trial.copy(stoppedAtMillis = System.currentTimeMillis(), cleanupError = null))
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

    private companion object {
        val operation = Mutex()
    }
}
