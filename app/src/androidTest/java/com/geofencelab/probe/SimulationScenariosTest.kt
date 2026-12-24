package com.geofencelab.probe

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.UUID

class SimulationScenariosTest {
    @Test fun savesLoadsReplacesAndDeletesWithAllSettings() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storageName = "test_scenarios_${UUID.randomUUID()}"
        val store = SimulationScenarios(context, storageName)
        val scenario = SimulationScenario(
            "test-${UUID.randomUUID()}",
            listOf(
                RouteWaypoint(MockCoordinates(0.0, 0.0), 12.5, 4),
                RouteWaypoint(MockCoordinates(1.0, 2.0), 21.0, 0),
            ),
            PlaybackOptions(true, true, 12f, 25.0, Long.MAX_VALUE - 1, 4),
        )
        try {
            store.save(scenario)
            assertEquals(scenario, SimulationScenarios(context, storageName).list().single { it.name == scenario.name })
            val updated = scenario.copy(options = scenario.options.copy(reverse = false))
            store.save(updated)
            assertEquals(updated, store.list().single { it.name == scenario.name })
            store.delete(scenario.name)
            assertEquals(emptyList<SimulationScenario>(), store.list())
        } finally {
            context.deleteSharedPreferences(storageName)
        }
    }
}
