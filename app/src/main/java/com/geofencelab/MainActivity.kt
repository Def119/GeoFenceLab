package com.geofencelab

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.geofencelab.experiment.RecorderCapabilities
import com.geofencelab.probe.NotificationProbe
import com.geofencelab.probe.RoutePlaybackService

// Uses ComponentActivity's result registry directly and has no Fragment dependency.
@SuppressLint("InvalidFragmentVersionForActivityResult")
class MainActivity : ComponentActivity() {
    private val model: ExperimentViewModel by viewModels()
    private var openRoute by mutableStateOf(false)
    private var capabilities by mutableStateOf(RecorderCapabilities())

    private var canPostNotifications by mutableStateOf(true)
    private val requestNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        refreshPermissions()
    }

    private val importPreset = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(model::importPreset)
    }

    private val requestForeground = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { refreshPermissions() }

    private val requestBackground = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { refreshPermissions() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        openRoute = intent.getBooleanExtra(RoutePlaybackService.OPEN_ROUTE, false)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT))
        setContent {
            val interruption by model.mockProbe.interruption.collectAsStateWithLifecycle()
            interruption?.let { message ->
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = model.mockProbe::dismissInterruption,
                    title = { androidx.compose.material3.Text("Mock location recovery") },
                    text = { androidx.compose.material3.Text(message) },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = model.mockProbe::dismissInterruption) {
                            androidx.compose.material3.Text("OK")
                        }
                    },
                )
            }
            val screenState = rememberSaveableStateHolder()
            var showHistory by rememberSaveable { mutableStateOf(false) }
            var showRoute by rememberSaveable { mutableStateOf(false) }
            var recorderTab by rememberSaveable { mutableStateOf("Trial") }
            val closeRoute = {
                showRoute = false
                openRoute = false
                intent.removeExtra(RoutePlaybackService.OPEN_ROUTE)
                Unit
            }
            if (showRoute || openRoute) {
                RouteEditorScreen(
                    model = model,
                    onBack = closeRoute,
                    onOpenFences = {
                        recorderTab = "Fences"
                        closeRoute()
                    },
                )
                return@setContent
            }
            if (showHistory) {
                TrialHistoryScreen(model, exit = { showHistory = false }) {
                    showHistory = false
                    showRoute = true
                }
                return@setContent
            }
            val trial by model.trial.collectAsStateWithLifecycle()
            val busy by model.busy.collectAsStateWithLifecycle()
            val error by model.error.collectAsStateWithLifecycle()
            val mockStatus by model.mockProbe.status.collectAsStateWithLifecycle()
            val notificationStatus by NotificationProbe.status.collectAsStateWithLifecycle()
            val observations by model.notificationObservations.collectAsStateWithLifecycle()
            val fences by model.fences.collectAsStateWithLifecycle()
            val presets by model.presets.collectAsStateWithLifecycle()
            screenState.SaveableStateProvider("recorder") {
                ExperimentScreen(
                    model = model,
                    tab = recorderTab,
                    onTabSelected = { recorderTab = it },
                    onOpenHistory = {
                        model.mockProbe.stop()
                        showHistory = true
                    },
                    onOpenRoute = {
                        model.mockProbe.stop()
                        showRoute = true
                    },
                    fences = fences,
                    presets = presets,
                    onImport = { importPreset.launch(arrayOf("application/json", "text/plain")) },
                    mockStatus = mockStatus,
                    mockProbe = model.mockProbe,
                    notificationStatus = notificationStatus,
                    observations = observations,
                    openNotificationAccess = { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
                    trial = trial,
                    busy = busy,
                    error = error,
                    capabilities = capabilities,
                    openLocationSettings = { startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
                    onGrantLocation = ::grantLocation,
                    canPostNotifications = canPostNotifications,
                    onGrantNotifications = {
                        if (Build.VERSION.SDK_INT >= 33) requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                    },
                    onStart = model::start,
                    onStop = model::stop,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(RoutePlaybackService.OPEN_ROUTE, false)) openRoute = true
    }

    override fun onResume() {
        super.onResume()
        model.mockProbe.refreshReadinessIfChecked()
        refreshPermissions()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) model.mockProbe.stopManualOnBackground()
    }

    private fun refreshPermissions() {
        capabilities = RecorderCapabilities.read(this)
        canPostNotifications = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    private fun grantLocation() {
        when {
            !capabilities.precise -> requestForeground.launch(arrayOf(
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
