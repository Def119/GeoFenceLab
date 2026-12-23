package com.geofencelab

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.geofencelab.experiment.hasBackgroundLocation
import com.geofencelab.experiment.hasFineLocation
import com.geofencelab.probe.NotificationProbe

class MainActivity : ComponentActivity() {
    private val model: ExperimentViewModel by viewModels()
    private var precise by mutableStateOf(false)
    private var background by mutableStateOf(false)

    private val requestForeground = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { refreshPermissions() }

    private val requestBackground = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { refreshPermissions() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val trial by model.trial.collectAsStateWithLifecycle()
            val busy by model.busy.collectAsStateWithLifecycle()
            val error by model.error.collectAsStateWithLifecycle()
            val mockStatus by model.mockProbe.status.collectAsStateWithLifecycle()
            val notificationStatus by NotificationProbe.status.collectAsStateWithLifecycle()
            val observations by model.notificationObservations.collectAsStateWithLifecycle()
            ExperimentScreen(
                mockStatus = mockStatus,
                mockProbe = model.mockProbe,
                notificationStatus = notificationStatus,
                observations = observations,
                openDeveloperOptions = { startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)) },
                openNotificationAccess = { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
                trial = trial,
                busy = busy,
                error = error,
                precise = precise,
                background = background,
                onGrantLocation = ::grantLocation,
                onStart = model::start,
                onStop = model::stop,
            )
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) model.mockProbe.stop()
    }

    private fun refreshPermissions() {
        precise = hasFineLocation(this)
        background = hasBackgroundLocation(this)
    }

    private fun grantLocation() {
        when {
            !precise -> requestForeground.launch(arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION,
            ))
            Build.VERSION.SDK_INT == Build.VERSION_CODES.Q ->
                requestBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
    }
}
