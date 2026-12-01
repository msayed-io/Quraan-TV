package com.example

import com.example.time.AccurateTimeManager
import com.example.time.AccurateTimeState
import com.example.time.TimeSyncSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AccurateTimeTest {

    @Test
    fun `monotonic clock advances strictly via elapsedRealtime independent of system clock`() {
        val anchorUtc = 1_764_576_000_000L // 2025-12-01T08:00:00Z
        val anchorElapsed = 100_000L

        val state = AccurateTimeState(
            anchorUtcMs = anchorUtc,
            anchorElapsedMs = anchorElapsed,
            timeZoneId = "Africa/Cairo",
            syncSource = TimeSyncSource.NTP,
            isSynced = true
        )

        // Advance 65.5 seconds monotonically
        val elapsedLater = anchorElapsed + 65_500L
        val computed = state.currentTrueUtcMillis(elapsedLater)
        assertEquals(anchorUtc + 65_500L, computed)

        // Ensure resolved timezone uses Africa/Cairo regardless of JVM default
        assertEquals("Africa/Cairo", state.resolvedTimeZone().id)
    }

    @Test
    fun `ntp timestamp encode and decode roundtrip within 1ms precision`() {
        val buffer = ByteArray(48)
        val originalMs = 1_764_576_123_456L
        AccurateTimeManager.encodeNtpTimestamp(buffer, 40, originalMs)
        val decodedMs = AccurateTimeManager.decodeNtpTimestamp(buffer, 40)

        assertTrue(
            "Expected decoded NTP time within 1ms of $originalMs, got $decodedMs",
            abs(decodedMs - originalMs) <= 1L
        )
    }
}
