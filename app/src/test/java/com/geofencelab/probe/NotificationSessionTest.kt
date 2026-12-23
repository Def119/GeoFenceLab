package com.geofencelab.probe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationSessionTest {
    @Test
    fun unrelatedPackageIsDroppedBeforeItsNotificationKeyIsRead() {
        val session = NotificationSession("trial", "test.selected")
        assertNull(session.observe("test.unrelated", { error("Unrelated key read") }, false, 1, 2, 3))
    }

    @Test
    fun postsUpdatesAndRemovalsShareASessionLocalIdentity() {
        val session = NotificationSession("trial", "test.selected")
        val post = requireNotNull(session.observe("test.selected", { "platform-key" }, false, 1, 2, 3))
        val update = requireNotNull(session.observe("test.selected", { "platform-key" }, false, 4, 5, 6))
        val removed = requireNotNull(session.observe("test.selected", { "platform-key" }, true, 4, 7, 8))

        assertEquals(listOf("Posted", "Updated", "Removed"), listOf(post.kind, update.kind, removed.kind))
        assertEquals(listOf(1, 1, 1), listOf(post.notificationId, update.notificationId, removed.notificationId))
        assertEquals("test.selected", removed.packageName)
        assertEquals(4L, removed.postTimeMillis)
        assertEquals(7L, removed.observedAtMillis)
        assertEquals(8L, removed.observedElapsedMillis)
    }

    @Test
    fun stopsAcceptingMetadataAtTheObservationLimit() {
        val session = NotificationSession("trial", "test.selected")
        repeat(MAX_NOTIFICATION_EVENTS) { index ->
            requireNotNull(session.observe("test.selected", { "key-$index" }, false, 1, 2, 3))
        }
        assertTrue(session.isFull)
        assertNull(session.observe("test.selected", { error("Excess key read") }, false, 1, 2, 3))
    }
}
