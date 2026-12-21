package com.akeed.speed.domain

object SpeedCalibration {
    fun apply(rawKmh: Float, percent: Int): Float {
        if (!rawKmh.isFinite() || rawKmh <= 0f) return 0f
        val adjusted = rawKmh * (1f + percent / 100f)
        return if (adjusted.isFinite() && adjusted > 0f) adjusted else 0f
    }
}
