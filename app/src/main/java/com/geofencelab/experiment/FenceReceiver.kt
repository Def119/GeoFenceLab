package com.geofencelab.experiment

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.google.android.gms.location.GeofencingEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.json.JSONArray

internal fun decodeCallback(
    intent: Intent,
    trialId: String,
    receivedAtMillis: Long,
    receivedElapsedMillis: Long,
): CallbackBatch? {
    val event = GeofencingEvent.fromIntent(intent) ?: return null
    val fix = event.triggeringLocation
    return CallbackBatch(
        trialId = trialId,
        receivedAtMillis = receivedAtMillis,
        receivedElapsedMillis = receivedElapsedMillis,
        transition = event.geofenceTransition.takeUnless { event.hasError() || it == -1 },
        errorCode = event.errorCode.takeIf { event.hasError() },
        requestIdsJson = JSONArray(event.triggeringGeofences.orEmpty().map { it.requestId }).toString(),
        fixElapsedNanos = fix?.elapsedRealtimeNanos,
        fixAtMillis = fix?.time,
        fixLatitude = fix?.latitude,
        fixLongitude = fix?.longitude,
        fixAccuracyMeters = fix?.takeIf { it.hasAccuracy() }?.accuracy,
    )
}

class FenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val wallMillis = System.currentTimeMillis()
        val elapsedMillis = SystemClock.elapsedRealtime()
        if (intent.action != ACTION || intent.data?.scheme != "geofencelab") return
        val trialId = intent.data?.schemeSpecificPart ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeout(5_000) {
                    val batch = decodeCallback(intent, trialId, wallMillis, elapsedMillis)
                    if (batch == null) {
                        Log.w(TAG, "Received a geofence intent without an event")
                    } else {
                        ExperimentStore.open(context).experiment().insertCallback(batch)
                    }
                }
            } catch (error: Exception) {
                Log.e(TAG, "Geofence callback could not be saved: ${error.javaClass.simpleName}")
            } finally {
                pendingResult.finish()
            }
        }
    }

    internal companion object {
        const val ACTION = "com.geofencelab.GEOFENCE_CALLBACK"
        private const val TAG = "FenceReceiver"
    }
}
