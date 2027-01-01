package com.horizon.browser.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ByteBudgeterTest {

    @Test
    fun `recordSample initializes and applies asymmetric EWMA for bandwidth and RTT`() {
        val budgeter = ByteBudgeter()

        // First sample: 100 KB/s (100_000 B in 1000 ms), RTT 100 ms
        budgeter.recordSample(bytes = 100_000L, elapsedMs = 1_000L, rttMs = 100L, nowMs = 1_000L)
        assertEquals(100_000.0, budgeter.bwBytesPerSec, 0.01)
        assertEquals(100.0, budgeter.srttMs, 0.01)

        // Upward spike: BW alpha = 0.25, RTT alpha = 0.35
        budgeter.recordSample(bytes = 200_000L, elapsedMs = 1_000L, rttMs = 300L, nowMs = 2_000L)
        assertEquals(125_000.0, budgeter.bwBytesPerSec, 0.01)
        assertEquals(170.0, budgeter.srttMs, 0.01)

        // Downward drop in BW (alpha = 0.45) and improvement in RTT (alpha = 0.125)
        budgeter.recordSample(bytes = 25_000L, elapsedMs = 1_000L, rttMs = 70L, nowMs = 3_000L)
        assertEquals(80_000.0, budgeter.bwBytesPerSec, 0.01)
        assertEquals(157.5, budgeter.srttMs, 0.01)

        // Invalid non-positive byte/time samples are ignored
        budgeter.recordSample(bytes = 0L, elapsedMs = 1_000L, rttMs = 500L, nowMs = 4_000L)
        budgeter.recordSample(bytes = 50_000L, elapsedMs = 0L, rttMs = 500L, nowMs = 4_000L)
        assertEquals(80_000.0, budgeter.bwBytesPerSec, 0.01)
        assertEquals(157.5, budgeter.srttMs, 0.01)
    }

    @Test
    fun `recommendMode maps bandwidth and RTT thresholds across all four modes`() {
        // < 36 kbps -> ULTRA_CONSERVATIVE
        val ultra = ByteBudgeter()
        assertEquals(
            BandwidthMode.ULTRA_CONSERVATIVE,
            ultra.recommendMode(PolicySelection.AUTO, isMetered = false, downstreamKbpsHint = 20, nowMs = 0L),
        )

        // 36..80 kbps -> DEFERRED
        val deferred = ByteBudgeter()
        assertEquals(
            BandwidthMode.DEFERRED,
            deferred.recommendMode(PolicySelection.AUTO, isMetered = false, downstreamKbpsHint = 64, nowMs = 0L),
        )

        // High bandwidth unmetered -> FULL
        val full = ByteBudgeter()
        assertEquals(
            BandwidthMode.FULL,
            full.recommendMode(PolicySelection.AUTO, isMetered = false, downstreamKbpsHint = 5_000, nowMs = 0L),
        )

        // High bandwidth metered -> capped at BALANCED
        val metered = ByteBudgeter()
        assertEquals(
            BandwidthMode.BALANCED,
            metered.recommendMode(PolicySelection.AUTO, isMetered = true, downstreamKbpsHint = 5_000, nowMs = 0L),
        )

        // High SRTT > 1200ms forces ULTRA_CONSERVATIVE even with fast hint
        val highRttUltra = ByteBudgeter()
        highRttUltra.recordSample(bytes = 500_000L, elapsedMs = 1_000L, rttMs = 1_500L, nowMs = 0L)
        assertEquals(
            BandwidthMode.ULTRA_CONSERVATIVE,
            highRttUltra.recommendMode(PolicySelection.AUTO, isMetered = false, downstreamKbpsHint = 5_000, nowMs = 0L),
        )

        // SRTT > 500ms (<= 1200ms) forces DEFERRED
        val highRttDeferred = ByteBudgeter()
        highRttDeferred.recordSample(bytes = 500_000L, elapsedMs = 1_000L, rttMs = 700L, nowMs = 0L)
        assertEquals(
            BandwidthMode.DEFERRED,
            highRttDeferred.recommendMode(PolicySelection.AUTO, isMetered = false, downstreamKbpsHint = 5_000, nowMs = 0L),
        )
    }

    @Test
    fun `hysteresis downgrades immediately but blocks upgrades during cooldown`() {
        val budgeter = ByteBudgeter(upgradeCooldownMs = 2_000L)

        // Start in FULL on fast unmetered link
        budgeter.recordSample(bytes = 400_000L, elapsedMs = 1_000L, rttMs = 50L, nowMs = 0L)
        assertEquals(
            BandwidthMode.FULL,
            budgeter.recommendMode(PolicySelection.AUTO, isMetered = false, downstreamKbpsHint = 3_200, nowMs = 0L),
        )

        // Sudden drop to high latency -> immediate downgrade to ULTRA_CONSERVATIVE
        budgeter.recordSample(bytes = 1_000L, elapsedMs = 1_000L, rttMs = 4_000L, nowMs = 100L)
        assertEquals(
            BandwidthMode.ULTRA_CONSERVATIVE,
            budgeter.recommendMode(PolicySelection.AUTO, isMetered = false, downstreamKbpsHint = 3_200, nowMs = 100L),
        )

        // Recover with sustained fast low-latency samples
        repeat(12) { idx ->
            budgeter.recordSample(bytes = 500_000L, elapsedMs = 1_000L, rttMs = 40L, nowMs = 200L + idx * 50L)
        }
        // Still within 2000 ms cooldown since t=100 -> must NOT flap upward
        assertEquals(
            BandwidthMode.ULTRA_CONSERVATIVE,
            budgeter.recommendMode(PolicySelection.AUTO, isMetered = false, downstreamKbpsHint = 5_000, nowMs = 1_500L),
        )

        // Once cooldown expires at t=2100 -> upgrade is allowed
        assertEquals(
            BandwidthMode.FULL,
            budgeter.recommendMode(PolicySelection.AUTO, isMetered = false, downstreamKbpsHint = 5_000, nowMs = 2_100L),
        )
    }

    @Test
    fun `manual PolicySelection overrides auto logic and cooldown`() {
        val budgeter = ByteBudgeter(upgradeCooldownMs = 10_000L)
        budgeter.recordSample(bytes = 1_000L, elapsedMs = 1_000L, rttMs = 2_000L, nowMs = 0L)

        assertEquals(
            BandwidthMode.ULTRA_CONSERVATIVE,
            budgeter.recommendMode(PolicySelection.ULTRA_CONSERVATIVE, isMetered = false, downstreamKbpsHint = 10_000, nowMs = 0L),
        )
        assertEquals(
            BandwidthMode.FULL,
            budgeter.recommendMode(PolicySelection.FULL, isMetered = true, downstreamKbpsHint = 10, nowMs = 100L),
        )
        assertEquals(
            BandwidthMode.DEFERRED,
            budgeter.recommendMode(PolicySelection.DEFERRED, isMetered = false, downstreamKbpsHint = 10_000, nowMs = 200L),
        )
        assertEquals(
            BandwidthMode.BALANCED,
            budgeter.recommendMode(PolicySelection.BALANCED, isMetered = false, downstreamKbpsHint = 10, nowMs = 300L),
        )
    }

    @Test
    fun `token bucket enforces BDP burst bounds and refills over time`() {
        val budgeter = ByteBudgeter()
        assertEquals(64L * 1024L, budgeter.maxBurstBytes)

        // Zero or negative requests allocate nothing
        assertEquals(0L, budgeter.allocateTokens(nowMs = 0L, requestedBytes = 0L))
        assertEquals(0L, budgeter.allocateTokens(nowMs = 0L, requestedBytes = -100L))

        // Exhaust initial default bucket (64 KiB)
        assertEquals(64L * 1024L, budgeter.allocateTokens(nowMs = 0L, requestedBytes = 100L * 1024L))
        assertEquals(0L, budgeter.allocateTokens(nowMs = 0L, requestedBytes = 1_024L))

        // Very slow sample clamps maxBurstBytes to MIN_BURST_BYTES (16 KiB)
        val slow = ByteBudgeter()
        slow.recordSample(bytes = 1_000L, elapsedMs = 1_000L, rttMs = 100L, nowMs = 0L)
        assertEquals(16L * 1024L, slow.maxBurstBytes)
        assertEquals(16L * 1024L, slow.availableTokens)

        // Very fast sample clamps maxBurstBytes to MAX_BURST_BYTES (512 KiB)
        val fast = ByteBudgeter()
        fast.recordSample(bytes = 10_000_000L, elapsedMs = 1_000L, rttMs = 200L, nowMs = 0L)
        assertEquals(512L * 1024L, fast.maxBurstBytes)

        // Drain fast bucket and verify refill caps at maxBurstBytes
        assertEquals(64L * 1024L, fast.allocateTokens(nowMs = 0L, requestedBytes = 512L * 1024L))
        assertTrue(fast.allocateTokens(nowMs = 10_000L, requestedBytes = 1_000_000L) <= 512L * 1024L)
    }
}
