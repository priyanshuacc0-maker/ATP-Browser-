package com.horizon.browser.net

/**
 * Discrete bandwidth adaptation modes used by Horizon Browser to govern
 * image downscaling, quality ceilings, and remote font loading.
 */
enum class BandwidthMode(
    val wireName: String,
    val label: String,
    val maxImageWidth: Int,
    val imageQuality: Int,
    val zeroByteFonts: Boolean,
    val description: String,
) {
    ULTRA_CONSERVATIVE(
        wireName = "ultra_conservative",
        label = "Ultra-Conservative",
        maxImageWidth = 360,
        imageQuality = 45,
        zeroByteFonts = true,
        description = "Extreme savings: 360px images at q45, web fonts disabled.",
    ),
    DEFERRED(
        wireName = "deferred",
        label = "Deferred",
        maxImageWidth = 480,
        imageQuality = 55,
        zeroByteFonts = true,
        description = "Low-bandwidth mode: 480px images at q55, web fonts disabled.",
    ),
    BALANCED(
        wireName = "balanced",
        label = "Balanced",
        maxImageWidth = 720,
        imageQuality = 65,
        zeroByteFonts = false,
        description = "Everyday savings: 720px images at q65, web fonts enabled.",
    ),
    FULL(
        wireName = "full",
        label = "Full",
        maxImageWidth = 0,
        imageQuality = 85,
        zeroByteFonts = false,
        description = "Unrestricted media: full-resolution images at q85, web fonts enabled.",
    );

    companion object {
        fun fromWireName(value: String?): BandwidthMode {
            return entries.firstOrNull { it.wireName.equals(value, ignoreCase = true) } ?: BALANCED
        }
    }
}

/**
 * User-selectable data-saver policy. [AUTO] delegates mode selection to [ByteBudgeter].
 */
enum class PolicySelection {
    AUTO,
    ULTRA_CONSERVATIVE,
    DEFERRED,
    BALANCED,
    FULL,
}

/**
 * Persisted configuration flags controlling Horizon Browser's bandwidth optimizations.
 */
data class DataSaverConfig(
    val selection: PolicySelection = PolicySelection.AUTO,
    val cdnDownscale: Boolean = true,
    val zeroByteFonts: Boolean = true,
    val blockTelemetry: Boolean = true,
    val audioFirst: Boolean = true,
    val forceLazyMedia: Boolean = true,
    val predictivePrefetch: Boolean = true,
    val nearbyMesh: Boolean = true,
)
