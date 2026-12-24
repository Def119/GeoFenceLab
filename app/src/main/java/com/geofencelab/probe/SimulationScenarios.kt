package com.geofencelab.probe

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

internal data class SimulationScenario(
    val name: String,
    val points: List<RouteWaypoint>,
    val options: PlaybackOptions,
)

internal class SimulationScenarios(context: Context, storageName: String = "simulation_scenarios") {
    private val preferences = context.getSharedPreferences(storageName, Context.MODE_PRIVATE)

    fun list(): List<SimulationScenario> = JSONArray(preferences.getString("scenarios", "[]")).let { entries ->
        List(entries.length()) { index ->
            val entry = entries.getJSONObject(index)
            val route = entry.getJSONArray("route")
            SimulationScenario(
                entry.getString("name"),
                List(route.length()) { pointIndex ->
                    val point = route.getJSONArray(pointIndex)
                    val coordinates = requireNotNull(MockCoordinates.parse(point.getString(0), point.getString(1)))
                    RouteWaypoint(coordinates, point.getDouble(2), point.getInt(3))
                },
                PlaybackOptions(
                    entry.getBoolean("repeat"), entry.getBoolean("reverse"), entry.getDouble("accuracy").toFloat(),
                    entry.getDouble("drift"), entry.getLong("seed"), entry.getInt("gap"),
                ),
            )
        }
    }

    fun save(scenario: SimulationScenario) {
        val saved = list().filterNot { it.name == scenario.name } + scenario
        require(saved.size <= 30) { "Keep at most 30 saved scenarios." }
        write(saved)
    }

    fun delete(name: String) = write(list().filterNot { it.name == name })

    private fun write(scenarios: List<SimulationScenario>) {
        val entries = JSONArray()
        scenarios.forEach { (name, points, options) ->
            val route = JSONArray()
            points.forEach { (point, speed, wait) ->
                route.put(JSONArray().put(point.latitude).put(point.longitude).put(speed).put(wait))
            }
            entries.put(JSONObject().put("name", name).put("route", route)
                .put("repeat", options.repeat).put("reverse", options.reverse)
                .put("accuracy", options.accuracyMeters.toDouble()).put("drift", options.driftMeters)
                .put("seed", options.seed).put("gap", options.skipEvery))
        }
        check(preferences.edit().putString("scenarios", entries.toString()).commit()) { "Could not save scenarios." }
    }
}
