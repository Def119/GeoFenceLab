package com.geofencelab.probe

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay

internal suspend fun retryMockCleanup(disable: suspend () -> Unit) {
    repeat(3) { attempt ->
        try {
            disable()
            return
        } catch (error: Exception) {
            if (error is CancellationException && error !is TimeoutCancellationException) throw error
            if (attempt == 2) throw error
            delay(300L * (attempt + 1))
        }
    }
}
