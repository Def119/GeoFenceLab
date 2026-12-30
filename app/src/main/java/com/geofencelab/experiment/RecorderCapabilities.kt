package com.geofencelab.experiment

import android.content.Context
import android.location.LocationManager
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability

internal data class RecorderCapabilities(
    val precise: Boolean = false,
    val background: Boolean = false,
    val locationEnabled: Boolean = false,
    val playServices: Boolean = false,
) {
    val ready: Boolean get() = precise && background && locationEnabled && playServices

    companion object {
        fun read(context: Context) = RecorderCapabilities(
            precise = hasFineLocation(context),
            background = hasBackgroundLocation(context),
            locationEnabled = LocationManagerCompat.isLocationEnabled(context.getSystemService(LocationManager::class.java)),
            playServices = GoogleApiAvailability.getInstance()
                .isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS,
        )
    }
}
