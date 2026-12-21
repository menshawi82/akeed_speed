package com.akeed.speed.domain

data class AlertConfig(
    val toleranceKmh: Int = DEFAULT_TOLERANCE_KMH,
    val overspeedDurationMs: Long = DEFAULT_OVERSPEED_DURATION_MS,
    val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    val clearHysteresisKmh: Int = DEFAULT_CLEAR_HYSTERESIS_KMH,
    val visualMarginKmh: Int = DEFAULT_VISUAL_MARGIN_KMH,
    val visualDurationMs: Long = DEFAULT_VISUAL_DURATION_MS,
    val visualClearHysteresisKmh: Int = DEFAULT_VISUAL_CLEAR_HYSTERESIS_KMH
) {
    init {
        require(toleranceKmh >= 0) { "toleranceKmh must be non-negative" }
        require(overspeedDurationMs >= 0) { "overspeedDurationMs must be non-negative" }
        require(cooldownMs >= 0) { "cooldownMs must be non-negative" }
        require(clearHysteresisKmh >= 0) { "clearHysteresisKmh must be non-negative" }
        require(visualMarginKmh >= 0) { "visualMarginKmh must be non-negative" }
        require(visualDurationMs >= 0) { "visualDurationMs must be non-negative" }
        require(visualClearHysteresisKmh >= 0) { "visualClearHysteresisKmh must be non-negative" }
    }

    companion object {
        const val DEFAULT_TOLERANCE_KMH = 10
        const val DEFAULT_OVERSPEED_DURATION_MS = 3_000L
        const val DEFAULT_COOLDOWN_MS = 30_000L
        const val DEFAULT_CLEAR_HYSTERESIS_KMH = 2
        const val DEFAULT_VISUAL_MARGIN_KMH = 0
        const val DEFAULT_VISUAL_DURATION_MS = 500L
        const val DEFAULT_VISUAL_CLEAR_HYSTERESIS_KMH = 1
    }
}
