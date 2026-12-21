package com.akeed.speed.domain

enum class SpeedStatus {
    NORMAL,
    APPROACHING,
    EXCEEDING
}

object SpeedStatusResolver {
    const val MIN_APPROACH_MARGIN_KMH = 10

    fun resolve(
        speedKmh: Float?,
        limitKmh: Int?,
        toleranceKmh: Int,
        visualAlertActive: Boolean
    ): SpeedStatus {
        if (speedKmh == null || !speedKmh.isFinite() || limitKmh == null || limitKmh <= 0) {
            return SpeedStatus.NORMAL
        }
        if (visualAlertActive) return SpeedStatus.EXCEEDING
        val margin = maxOf(toleranceKmh, MIN_APPROACH_MARGIN_KMH)
        val approachFrom = limitKmh - margin
        return if (speedKmh > approachFrom) SpeedStatus.APPROACHING else SpeedStatus.NORMAL
    }
}
