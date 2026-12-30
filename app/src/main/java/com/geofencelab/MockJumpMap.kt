package com.geofencelab

import com.geofencelab.experiment.FenceDefinition
import com.geofencelab.probe.MockCoordinates
import com.geofencelab.probe.MockFenceOverlay

internal data class FenceMapOverlays(val circles: List<MockFenceOverlay>, val label: String)

internal fun fenceMapOverlays(trial: TrialDisplay?, draft: List<FenceDefinition>): FenceMapOverlays {
    val open = trial?.trial?.let { it.stoppedAtMillis == null } == true
    if (!open && draft.isNotEmpty()) {
        return FenceMapOverlays(draft.map {
            MockFenceOverlay(it.label, MockCoordinates(it.latitude, it.longitude), it.radiusMeters)
        }, "Draft fences")
    }
    val registered = trial?.attempts.orEmpty().filter { it.result == "Registered" }.map {
        MockFenceOverlay(it.label, MockCoordinates(it.latitude, it.longitude), it.radiusMeters)
    }
    return FenceMapOverlays(registered, if (open) "Trial fences" else "Last trial fences")
}
