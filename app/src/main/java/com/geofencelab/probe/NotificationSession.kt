package com.geofencelab.probe

internal const val MAX_NOTIFICATION_EVENTS = 100

internal class NotificationSession(
    private val id: String,
    private val target: String,
    private val eventLimit: Int = MAX_NOTIFICATION_EVENTS,
) {
    private val identities = mutableMapOf<String, Int>()
    private val posted = mutableSetOf<String>()
    private var count = 0

    val isFull: Boolean get() = count >= eventLimit

    fun observe(
        source: String,
        key: () -> String,
        removed: Boolean,
        postTimeMillis: Long,
        observedAtMillis: Long,
        observedElapsedMillis: Long,
    ): NotificationObservation? {
        if (source != target || isFull) return null
        val rawKey = key()
        val identity = identities.getOrPut(rawKey) { identities.size + 1 }
        val kind = when {
            removed -> {
                posted.remove(rawKey)
                "Removed"
            }
            posted.add(rawKey) -> "Posted"
            else -> "Updated"
        }
        count++
        return NotificationObservation(
            sessionId = id,
            packageName = target,
            notificationId = identity,
            kind = kind,
            postTimeMillis = postTimeMillis,
            observedAtMillis = observedAtMillis,
            observedElapsedMillis = observedElapsedMillis,
        )
    }
}
