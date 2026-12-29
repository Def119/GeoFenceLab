package com.geofencelab.probe

import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.geofencelab.ExperimentViewModel
import com.geofencelab.MainActivity
import com.geofencelab.experiment.ExperimentStore
import com.geofencelab.experiment.FenceDefinition
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.junit.Assume.assumeTrue
import org.junit.Test

class SweepDeviceTest {
    @Test fun startsEachCombinationWithFreshFenceIdsAndSavesTheSamples() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("phaseThreeSweep") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dao = ExperimentStore.open(context).experiment()
        check(dao.activeTrial() == null)
        val before = dao.trialHistory(30).first().map { it.id }.toSet()
        lateinit var model: ExperimentViewModel
        val center = MockCoordinates(0.045, 0.045)
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            activity.onActivity {
                it.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                model = ViewModelProvider(it)[ExperimentViewModel::class.java]
                model.editFence(null, FenceDefinition("Sweep fixture", center.latitude, center.longitude,
                    initialTriggers = 1, responsivenessSeconds = 0))
                model.loadScenario(listOf(
                    RouteWaypoint(center.offset(-210.0, 0.0), waitSeconds = 1),
                    RouteWaypoint(center.offset(210.0, 0.0)),
                ))
                model.startSweep("160, 180", "100, 150", "1", "1")
            }
            try {
                withTimeout(120_000) { model.busy.first { !it } }
                val status = model.sweep.value?.message ?: model.error.value
                check(status == "Saved 4 trials in History.") { status ?: "No sweep result" }
                val trials = dao.trialHistory(30).first().filter { it.id !in before }
                check(trials.size == 4 && trials.mapNotNull { it.sweepId }.distinct().size == 1)
                check(trials.map { it.sweepLabel }.toSet().size == 4)
                val ids = mutableSetOf<String>()
                val radii = mutableSetOf<Int>()
                for (trial in trials) {
                    val fence = dao.attempts(trial.id).first().single()
                    check(ids.add(fence.requestId) && fence.initialTriggers == 1)
                    radii += fence.radiusMeters
                    check(dao.recordedRoute(trial.id, 100).count { it.mock } >= 2)
                    check(dao.callbacks(trial.id).first().all { batch ->
                        val links = JSONArray(batch.requestIdsJson)
                        (0 until links.length()).all { links.getString(it) == fence.requestId }
                    })
                }
                check(radii == setOf(100, 150))
                check(dao.activeTrial() == null)
                println("Sweep saved four trials across two speeds and radii with isolated reference IDs.")
            } finally {
                activity.onActivity { if (model.sweep.value?.running == true) model.mockProbe.stop() }
            }
        }
    }
}
