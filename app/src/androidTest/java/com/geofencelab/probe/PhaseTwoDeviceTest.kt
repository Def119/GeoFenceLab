package com.geofencelab.probe

import android.app.KeyguardManager
import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import android.view.WindowManager
import androidx.core.location.LocationCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.geofencelab.MainActivity
import com.geofencelab.experiment.ExperimentStore
import com.geofencelab.experiment.FenceDefinition
import com.geofencelab.experiment.ThreeFenceExperiment
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Opt-in device checks. Run the observer in a second application package. */
class PhaseTwoDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val center = MockCoordinates(0.045, 0.045)
    private val ready = InstrumentationRegistry.getArguments().getString("phaseTwoLive") == "true"

    @Test fun screenOnReferenceRun() = referenceRun(locked = false)

    @Test fun lockedReferenceRun() = referenceRun(locked = true)

    private fun referenceRun(locked: Boolean) = runBlocking {
        assumeTrue(ready)
        val power = context.getSystemService(PowerManager::class.java)
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        check(power.isInteractive && !keyguard.isKeyguardLocked) { "Unlock the device before the test." }
        val dao = ExperimentStore.open(context).experiment()
        check(dao.activeTrial() == null) { "Stop the existing trial before starting this synthetic test." }
        val experiment = ThreeFenceExperiment(context, dao)
        lateinit var probe: MockPointProbe
        ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { activity ->
            activity.onActivity {
                if (!locked) it.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                probe = MockPointProbe.get(it)
            }
            val trialId: String
            try {
                experiment.start(listOf(FenceDefinition("Phase 2 synthetic reference", center.latitude,
                    center.longitude, radiusMeters = 150, transitions = Geofence.GEOFENCE_TRANSITION_ENTER,
                    expiryMinutes = 3, responsivenessSeconds = 0)))
                val trial = checkNotNull(dao.activeTrial())
                trialId = trial.id
                check(dao.attempts(trial.id).first().single().result == "Registered")
                val route = listOf(
                    RouteWaypoint(center.offset(-500.0, 0.0), 180.0, 12),
                    RouteWaypoint(center, 180.0, 44),
                    RouteWaypoint(center.offset(500.0, 0.0), 180.0, 10),
                )
                activity.onActivity { probe.playRoute(route, PlaybackOptions(skipEvery = 5), trial.id) }
                withTimeout(15_000) { probe.playback.first { it.accepted >= 2 } }
                if (locked) {
                    shell("input keyevent KEYCODE_SLEEP")
                    withTimeout(6_000) {
                        while (power.isInteractive) delay(200)
                    }
                }
                val batch = withTimeoutOrNull(65_000) {
                    dao.callbacks(trial.id).first { events ->
                        events.any { it.transition == Geofence.GEOFENCE_TRANSITION_ENTER }
                    }
                }
                val result = probe.playback.value
                val gap = result.events.any { it.outcome == "Planned gap" && it.submittedMillis == null && it.acceptedMillis == null }
                val accepted = result.events.any { it.outcome == "Accepted" && it.submittedMillis != null && it.acceptedMillis != null }
                println("Reference run locked=${keyguard.isKeyguardLocked}, interactive=${power.isInteractive}, accepted=${result.accepted}, ENTER=${batch != null}, gap=${gap}")
                check(accepted && gap) { "Expected separate accepted and planned-gap records." }
                check(locked != power.isInteractive) { "Screen state changed unexpectedly." }
                if (locked) check(keyguard.isKeyguardLocked) { "Screen turned off without locking." }
                check(batch != null) { "No live reference ENTER within 65 seconds." }
            } finally {
                instrumentation.runOnMainSync { probe.stop() }
                withTimeoutOrNull(15_000) { probe.status.first { !it.active && !it.busy } }
                if (locked) shell("input keyevent KEYCODE_WAKEUP")
                experiment.stop()
            }
            check(dao.recordedRoute(trialId, 120).count { it.mock } >= 2) { "Accepted route fixes were not saved." }
        }
    }

    @Test fun independentClientReceivesSyntheticMockFixes() = runBlocking {
        assumeTrue(ready)
        check(context.packageName == "com.geofencelab.phase2observer") { "Use the test-only observer application ID." }
        val client = LocationServices.getFusedLocationProviderClient(context)
        val start = SystemClock.elapsedRealtimeNanos()
        val fixes = linkedSetOf<Long>()
        withTimeoutOrNull(75_000) {
            while (fixes.size < 4) {
                val fix = client.lastLocation.await()
                if (fix != null && fix.elapsedRealtimeNanos >= start && LocationCompat.isMock(fix) &&
                    center.distanceTo(MockCoordinates(fix.latitude, fix.longitude)) <= 550) {
                    fixes += fix.elapsedRealtimeNanos
                }
                // In the locked trial, only count distinct fixes observed once the phone is non-interactive.
                if (InstrumentationRegistry.getArguments().getString("observeLocked") == "true" &&
                    context.getSystemService(PowerManager::class.java).isInteractive) fixes.clear()
                delay(350)
            }
        }
        println("Independent application observed ${fixes.size} new synthetic mock fixes.")
        check(fixes.size >= 4) { "Independent client did not receive four new mock fixes." }
    }

    @Test fun revokedMockAuthorizationExposesFailureAndAllowsRecovery() = runBlocking {
        assumeTrue(ready)
        check(context.packageName == "com.geofencelab")
        lateinit var probe: MockPointProbe
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            activity.onActivity {
                probe = MockPointProbe.get(it)
                probe.checkReadiness()
            }
            check(probe.status.value.readiness == MockReadiness.READY)
            try {
                activity.onActivity {
                    probe.playRoute(listOf(RouteWaypoint(center, waitSeconds = 60), RouteWaypoint(center)), PlaybackOptions())
                }
                withTimeout(15_000) { probe.playback.first { it.accepted >= 2 } }
                shell("appops set com.geofencelab android:mock_location ignore")
                val failed = withTimeoutOrNull(25_000) { probe.playback.first { it.phase == PlaybackPhase.FAILED } }
                activity.onActivity { probe.checkReadiness() }
                check(probe.status.value.readiness == MockReadiness.MOCK_APP_NOT_SELECTED)
                val rejected = failed?.events?.any { it.submittedMillis != null && it.acceptedMillis == null } == true
                val accepted = probe.playback.value.events.count { it.acceptedMillis != null }
                println("Revoked mock selection: readiness blocked, accepted=$accepted, rejected=$rejected, cleanup=${probe.status.value.message}")
                check(rejected) { "Expected a submitted fix without an acceptance stamp after revocation." }
            } finally {
                shell("appops set com.geofencelab android:mock_location allow")
                instrumentation.runOnMainSync { probe.stop() }
                withTimeout(15_000) { probe.status.first { !it.active && !it.busy } }
            }
        }
    }

    private fun shell(command: String) {
        instrumentation.uiAutomation.executeShellCommand(command).use { file ->
            java.io.FileInputStream(file.fileDescriptor).readBytes()
        }
    }
}
