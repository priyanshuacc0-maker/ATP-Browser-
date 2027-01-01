package com.horizon.browser.net

import kotlin.math.max
import kotlin.math.min

/**
 * Pure-Kotlin Byte Token Bucket + EWMA throughput/RTT scheduler with hysteresis.
 *
 * - Reacts immediately when network conditions degrade to a more conservative [BandwidthMode].
 * - Requires [upgradeCooldownMs] of sustained better conditions before upgrading modes.
 * - Contains zero Android framework dependencies so it is 100% JVM unit-testable.
 */
class ByteBudgeter(
    private val upgradeCooldownMs: Long = 2_000L,
) {
    private var ewmaBwBytesPerSec: Double = 0.0
    private var ewmaSrttMs: Double = 0.0
    private var sampleCount: Int = 0

    private var activeMode: BandwidthMode = BandwidthMode.BALANCED
    private var lastModeChangeMs: Long = 0L
    private var hasModeBeenInitialized: Boolean = false

    private var tokens: Double = DEFAULT_BURST_BYTES.toDouble()
    private var lastRefillMs: Long = -1L

    val bwBytesPerSec: Double
        @Synchronized get() = ewmaBwBytesPerSec

    val srttMs: Double
        @Synchronized get() = ewmaSrttMs

    val currentMode: BandwidthMode
        @Synchronized get() = activeMode

    val maxBurstBytes: Long
        @Synchronized get() = computeMaxBurstBytes()

    val availableTokens: Long
        @Synchronized get() = tokens.toLong().coerceAtLeast(0L)

    /**
     * Records a completed transfer sample and updates EWMA bandwidth and smoothed RTT.
     */
    @Synchronized
    fun recordSample(bytes: Long, elapsedMs: Long, rttMs: Long, nowMs: Long) {
        if (bytes <= 0L || elapsedMs <= 0L) return

        val sampleBw = (bytes.toDouble() * 1_000.0) / elapsedMs.toDouble()
        if (sampleCount == 0) {
            ewmaBwBytesPerSec = sampleBw
        } else {
            // React faster to throughput drops than to transient spikes.
            val bwAlpha = if (sampleBw < ewmaBwBytesPerSec) BW_ALPHA_DOWN else BW_ALPHA_UP
            ewmaBwBytesPerSec = bwAlpha * sampleBw + (1.0 - bwAlpha) * ewmaBwBytesPerSec
        }

        if (rttMs >= 0L) {
            val sampleRtt = rttMs.toDouble()
            if (sampleCount == 0 || ewmaSrttMs <= 0.0) {
                ewmaSrttMs = sampleRtt
            } else {
                // React faster when latency spikes upward.
                val rttAlpha = if (sampleRtt > ewmaSrttMs) RTT_ALPHA_UP else RTT_ALPHA_DOWN
                ewmaSrttMs = rttAlpha * sampleRtt + (1.0 - rttAlpha) * ewmaSrttMs
            }
        }

        sampleCount++
        refillLocked(nowMs)
    }

    /**
     * Recommends the active [BandwidthMode] using [PolicySelection], metering status,
     * an optional platform [downstreamKbpsHint], and EWMA observations with hysteresis.
     */
    @Synchronized
    fun recommendMode(
        selection: PolicySelection,
        isMetered: Boolean,
        downstreamKbpsHint: Int,
        nowMs: Long,
    ): BandwidthMode {
        val explicitMode = when (selection) {
            PolicySelection.ULTRA_CONSERVATIVE -> BandwidthMode.ULTRA_CONSERVATIVE
            PolicySelection.DEFERRED -> BandwidthMode.DEFERRED
            PolicySelection.BALANCED -> BandwidthMode.BALANCED
            PolicySelection.FULL -> BandwidthMode.FULL
            PolicySelection.AUTO -> null
        }

        if (explicitMode != null) {
            activeMode = explicitMode
            lastModeChangeMs = nowMs
            hasModeBeenInitialized = true
            return activeMode
        }

        val effectiveKbps = if (sampleCount > 0) {
            (ewmaBwBytesPerSec * 8.0) / 1_000.0
        } else {
            downstreamKbpsHint.coerceAtLeast(0).toDouble()
        }

        val rtt = ewmaSrttMs
        val targetMode = when {
            (sampleCount > 0 || downstreamKbpsHint > 0) && effectiveKbps < ULTRA_KBPS_THRESHOLD ->
                BandwidthMode.ULTRA_CONSERVATIVE
            rtt > ULTRA_SRTT_MS_THRESHOLD ->
                BandwidthMode.ULTRA_CONSERVATIVE
            (sampleCount > 0 || downstreamKbpsHint > 0) && effectiveKbps <= DEFERRED_KBPS_THRESHOLD ->
                BandwidthMode.DEFERRED
            rtt > DEFERRED_SRTT_MS_THRESHOLD ->
                BandwidthMode.DEFERRED
            isMetered ->
                BandwidthMode.BALANCED
            effectiveKbps >= FULL_UNMETERED_KBPS_THRESHOLD ->
                BandwidthMode.FULL
            else ->
                BandwidthMode.BALANCED
        }

        if (!hasModeBeenInitialized) {
            activeMode = targetMode
            lastModeChangeMs = nowMs
            hasModeBeenInitialized = true
            return activeMode
        }

        if (targetMode.ordinal < activeMode.ordinal) {
            // Fast downward reaction when network quality drops.
            activeMode = targetMode
            lastModeChangeMs = nowMs
        } else if (targetMode.ordinal > activeMode.ordinal) {
            // Hysteresis cooldown before upgrading to a heavier mode.
            if (nowMs - lastModeChangeMs >= upgradeCooldownMs) {
                activeMode = targetMode
                lastModeChangeMs = nowMs
            }
        }

        return activeMode
    }

    /**
     * Allocates up to [requestedBytes] from the BDP-safe token bucket.
     */
    @Synchronized
    fun allocateTokens(nowMs: Long, requestedBytes: Long): Long {
        if (requestedBytes <= 0L) return 0L
        refillLocked(nowMs)
        val granted = min(requestedBytes.toDouble(), tokens).toLong().coerceAtLeast(0L)
        tokens = (tokens - granted.toDouble()).coerceAtLeast(0.0)
        return granted
    }

    private fun refillLocked(nowMs: Long) {
        val burstCap = computeMaxBurstBytes().toDouble()
        if (lastRefillMs < 0L) {
            lastRefillMs = nowMs
            tokens = min(tokens, burstCap)
            return
        }

        val elapsedMs = (nowMs - lastRefillMs).coerceAtLeast(0L)
        if (elapsedMs > 0L) {
            val refillRate = if (ewmaBwBytesPerSec > 0.0) {
                ewmaBwBytesPerSec
            } else {
                DEFAULT_FILL_RATE_BYTES_PER_SEC
            }
            val added = refillRate * (elapsedMs.toDouble() / 1_000.0)
            tokens = min(burstCap, tokens + added)
            lastRefillMs = nowMs
        } else {
            tokens = min(tokens, burstCap)
        }
    }

    private fun computeMaxBurstBytes(): Long {
        if (ewmaBwBytesPerSec <= 0.0) {
            return DEFAULT_BURST_BYTES
        }
        val rttSeconds = max(ewmaSrttMs / 1_000.0, MIN_BDP_RTT_SECONDS)
        val bdpBytes = (ewmaBwBytesPerSec * rttSeconds).toLong()
        return bdpBytes.coerceIn(MIN_BURST_BYTES, MAX_BURST_BYTES)
    }

    companion object {
        private const val BW_ALPHA_UP = 0.25
        private const val BW_ALPHA_DOWN = 0.45
        private const val RTT_ALPHA_DOWN = 0.125
        private const val RTT_ALPHA_UP = 0.35

        private const val ULTRA_KBPS_THRESHOLD = 36.0
        private const val DEFERRED_KBPS_THRESHOLD = 80.0
        private const val FULL_UNMETERED_KBPS_THRESHOLD = 1_500.0

        private const val ULTRA_SRTT_MS_THRESHOLD = 1_200.0
        private const val DEFERRED_SRTT_MS_THRESHOLD = 500.0

        private const val MIN_BDP_RTT_SECONDS = 0.2
        private const val MIN_BURST_BYTES = 16L * 1024L
        private const val DEFAULT_BURST_BYTES = 64L * 1024L
        private const val MAX_BURST_BYTES = 512L * 1024L
        private const val DEFAULT_FILL_RATE_BYTES_PER_SEC = 64.0 * 1024.0
    }
}
