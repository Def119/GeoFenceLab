package com.geofencelab.probe

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MockCleanupTest {
    @Test fun retriesTransientFailuresAndStopsAfterSuccess() = runBlocking {
        var calls = 0
        retryMockCleanup { if (++calls < 3) error("transient") }
        assertEquals(3, calls)
    }

    @Test fun failureIsBoundedAndCancellationIsNotRetried() {
        var failures = 0
        assertThrows(IllegalStateException::class.java) {
            runBlocking { retryMockCleanup { failures++; error("unavailable") } }
        }
        assertEquals(3, failures)
        var cancelled = 0
        assertThrows(CancellationException::class.java) {
            runBlocking { retryMockCleanup { cancelled++; throw CancellationException() } }
        }
        assertEquals(1, cancelled)
    }
}
