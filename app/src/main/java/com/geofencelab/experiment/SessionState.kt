package com.geofencelab.experiment

enum class SessionState {
    STARTING, ACTIVE, STOPPING, INTERRUPTED, STOPPED;

    internal fun moveTo(next: SessionState): SessionState {
        val allowed = when (this) {
            STARTING -> next == ACTIVE || next == INTERRUPTED || next == STOPPING
            ACTIVE -> next == STOPPING || next == INTERRUPTED
            STOPPING -> next == STOPPED || next == INTERRUPTED
            INTERRUPTED -> next == STOPPING
            STOPPED -> false
        }
        check(allowed) { "Session cannot move from $this to $next." }
        return next
    }
}
