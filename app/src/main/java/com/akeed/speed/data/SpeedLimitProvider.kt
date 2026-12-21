package com.akeed.speed.data

data class SpeedLimitResult(
    val limitKmh: Int?,
    val roadName: String?,
    val municipality: String?
)

interface SpeedLimitProvider {
    fun lookup(start: GeoPoint, end: GeoPoint): SpeedLimitResult?
}
